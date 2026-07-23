# EduMerge 考公/考研应试模式优化方案

> **文档版本**: v1.2  
> **创建日期**: 2026-07-22  
> **最后更新**: 2026-07-23  
> **状态**: Phase 1 已实施 + Tutor Agent 系统对接完成（feat/exam-mode-phase1）  
> **关键集成**: `ChapterGenerateService` + `SectionCoverageService` 已被 Tutor Agent 系统的 `generate_quiz_for_section` / `generate_cards_for_section` / `generate_exam_note` 工具调用，形成"对话编排 → 章节生成"闭环。章节约束检索利用 SectionCoverage 的 startChunk/endChunk 实现 Milvus chunk 范围过滤。会话内 DRILL 模式支持 MCQ/填空即时答题。  
> **关联诊断**: 产品壳子完整，但 AI 内容目标函数偏「文档理解」，与考公/考研「考点覆盖 + 真题风格刷题」错位。

---

## 目录

1. [背景与目标](#1-背景与目标)
2. [现状盘点（改造基线）](#2-现状盘点改造基线)
3. [双模式架构总览](#3-双模式架构总览)
4. [学科 Taxonomy 改造方案](#4-学科-taxonomy-改造方案)
5. [应试模式 Prompt 方案](#5-应试模式-prompt-方案)
6. [章节覆盖生成：数据流设计](#6-章节覆盖生成数据流设计)
7. [API 改造清单](#7-api-改造清单)
8. [数据库改造清单](#8-数据库改造清单)
9. [前端改造清单](#9-前端改造清单)
10. [详细优化方案清单（按模块）](#10-详细优化方案清单按模块)
11. [分阶段落地路线](#11-分阶段落地路线)
12. [验收标准](#12-验收标准)
13. [风险与约束](#13-风险与约束)

---

## 1. 背景与目标

### 1.1 问题摘要

| 现象 | 根因 |
|------|------|
| 内容「看着还行，差点意思」 | 生成哲学是深度理解，不是应试提分 |
| 朋友很少用来学习 | 未嵌入「选章 → 刷题 → 错题 → 再练」闭环 |
| 一次只有约 5 题/卡 | Top-K 语义片段 + 小批量并行生成 |
| 公基/政治等记忆考点被压制 | 闪卡 Prompt 禁止定义题/列举题 |
| 学科分类不贴考试 | 仅有 CS/STEM 向 subject_type |

### 1.2 改造目标

1. **双模式并存**：`UNDERSTAND`（现有理解模式）+ `EXAM`（应试模式），默认可由用户选择，不破坏现有体验。
2. **考试 Taxonomy**：支持考公/考研科目与题型，而不仅是学术学科。
3. **章节覆盖生成**：以大纲章节为单元，保证产量、覆盖率、可进度追踪。
4. **答案可信**：原文回链 + 可选二次校验，降低「错答案毁信任」风险。
5. **习惯闭环**：今日任务 = 背卡 + 刷题 + 复习到期，而非「生成一次看看」。

### 1.3 非目标（本期不做）

- 不做全站真题库爬取与版权内容分发。
- 不做完整国考机考模拟系统。
- 不替换现有 RAG 对话主链路。
- 不一次性重写全部 6 步 UI。

---

## 2. 现状盘点（改造基线）

### 2.1 现有生成链路

```
上传文档 → 向量化 → SubjectClassifier(8 类) → 大纲生成
                  ↓
用户点击生成 → 语义 Top-K 或 startChunk/endChunk
                  ↓
AiFlashcardGenerator / AiQuizGenerator / AiNoteGenerator / AiMindMapGenerator
                  ↓
小批量结果写入 deck + flashcards/quizzes
```

### 2.2 关键代码位置

| 模块 | 路径 |
|------|------|
| 学科分类 | `backend/.../ai/SubjectClassifier.java` |
| 公共规则/学科策略 | `backend/.../ai/AiGeneratorBase.java` (`buildCommonRules`, `buildSubjectRules`) |
| 闪卡生成 | `backend/.../ai/AiFlashcardGenerator.java` |
| 测验生成 | `backend/.../ai/AiQuizGenerator.java` |
| 笔记生成 | `backend/.../ai/AiNoteGenerator.java` |
| 大纲生成 | `backend/.../ai/AiOutlineGenerator.java` |
| 生成请求 DTO | `backend/.../dto/GenerateRequest.java` |
| 大纲 API | `GET/PUT /documents/{docId}/outline` |
| 闪卡/测验 API | `POST /flashcards/generate`, `POST /quizzes/generate` |
| 大纲表 | `document_outlines.outline_json`（含 `startChunk`/`endChunk`/`key_concepts`/`weight`） |
| 文档学科字段 | `documents.subject_type` |

### 2.3 现有能力可复用点

- 大纲已含 **chunk 范围映射**、`key_concepts`、`weight`、`pitfalls` —— 章节覆盖的理想骨架。
- 生成 API 已支持 `sectionContext` + `startChunk` + `endChunk` —— 差的是「按章编排 + 覆盖状态 + 产量」。
- SM-2、错题本、薄弱度统计已存在 —— 应试闭环的后端半成品。

### 2.4 现有能力缺口

| 缺口 | 说明 |
|------|------|
| 无 `studyMode` | 无法切换理解/应试 Prompt |
| 无 `examTrack` | 无法按考公/考研题型出题 |
| 无章节覆盖表 | 无法知道「第 3 章刷了多少」 |
| 产量固定约 5 | 无法支撑章节级刷题 |
| sourceSegment 按 index 绑定 | 溯源不可信 |
| 无答案校验流水线 | 错题风险高 |
| 闪卡禁止定义题 | 与公基/政治冲突 |

---

## 3. 双模式架构总览

```
┌─────────────────────────────────────────────────────────────┐
│                        用户 / 前端                            │
│  选择 studyMode: UNDERSTAND | EXAM                            │
│  若 EXAM → 选择 examTrack + examDate(可选)                    │
└───────────────────────────┬─────────────────────────────────┘
                            │
                            ▼
┌─────────────────────────────────────────────────────────────┐
│  GenerationRouter（新建，Service 层）                         │
│  - 读取 documents.study_mode / exam_track / subject_type      │
│  - 组装 PromptPack = Common + Mode + Track + Subject          │
│  - 选择生成策略: SemanticTopK | ChapterCoverage               │
└───────────────────────────┬─────────────────────────────────┘
                            │
          ┌─────────────────┴─────────────────┐
          ▼                                   ▼
   UNDERSTAND 模式                      EXAM 模式
   - 现有 Prompt 微调                   - 应试 Prompt
   - Top-K 或章节可选                   - 强制章节覆盖
   - 深度理解优先                       - 考点覆盖 + 真题风格
          │                                   │
          └─────────────────┬─────────────────┘
                            ▼
                   内容落库 + 覆盖进度更新
                            │
                            ▼
              今日任务 / 错题本 / SM-2 复习
```

### 3.1 模式对照

| 维度 | UNDERSTAND（现有增强） | EXAM（新增） |
|------|------------------------|--------------|
| 目标 | 读懂文档 | 通过考试 |
| 组织单元 | 文档 / 语义片段 | **大纲章节** |
| 单次产量 | 5 左右可保留 | 章节默认 15–30 题 / 20–40 卡 |
| 记忆题 | 尽量避免 | **允许且鼓励**（按 track） |
| 题型 | 单选 + 填空 | 按 track 扩展 |
| 进度 | 完成步骤勾选 | **章节覆盖率 + 掌握度** |
| 温度 | 闪卡 0.6 / 内容 0.3 | **统一 0.1–0.2** |

---

## 4. 学科 Taxonomy 改造方案

### 4.1 三维分类模型

当前仅有一维 `subject_type`。改造为**三维**：

```
documents
├── subject_type     // 内容学科（学术向，保留兼容）
├── study_mode       // UNDERSTAND | EXAM
└── exam_track       // 考试赛道（仅 EXAM 有效，可空）
```

### 4.2 subject_type（内容学科，扩展保留）

**保留现有 8 类**，用于专业课理解策略：

| 标识 | 含义 | 典型材料 |
|------|------|----------|
| `ALGORITHM` | 算法与数据结构 | 408 算法、竞赛讲义 |
| `MATH` | 数学 | 高数/线代/概率 |
| `PROGRAMMING` | 程序设计 | 语言教材 |
| `SCIENCE` | 自然科学 | 物理化学 |
| `THEORY` | 计算机理论 | OS/网络/组成/数据库 |
| `MEDICAL` | 医学 | 考研西医综合 |
| `HUMANITIES` | 人文社科 | 管理学/法学理论 |
| `GENERAL` | 通用兜底 | 无法归类 |

**新增（可选 Phase 2）**：

| 标识 | 含义 | 典型材料 |
|------|------|----------|
| `LAW` | 法学/法条 | 公基法律、法硕 |
| `POLITICS` | 思想政治 | 马原/毛中特/史纲/思修 |
| `LANGUAGE` | 语言类 | 考研英语、言语理解 |
| `QUANT` | 数量/资料 | 行测数量关系、资料分析 |

> Phase 1 可不拆 LAW/POLITICS：用 `exam_track` 覆盖考试行为，`subject_type` 继续粗分即可。

### 4.3 exam_track（考试赛道，核心新增）

```
exam_track 枚举
├── KAOGONG_XINGCE      // 考公 · 行测
├── KAOGONG_SHENLUN     // 考公 · 申论
├── KAOGONG_GONGJI      // 考公 · 公基/职测常识
├── KAOYAN_ZHENGZHI     // 考研 · 政治
├── KAOYAN_ENGLISH      // 考研 · 英语
├── KAOYAN_MATH         // 考研 · 数学
├── KAOYAN_ZHUANYE      // 考研 · 专业课（配合 subject_type）
└── CUSTOM              // 用户自定义考试（仅章节刷题，通用真题风格）
```

### 4.4 study_mode

| 值 | 说明 |
|----|------|
| `UNDERSTAND` | 默认兼容现有行为 |
| `EXAM` | 启用章节覆盖 + 应试 Prompt；必须带 `exam_track`（或默认 `CUSTOM`） |

### 4.5 SubjectClassifier 改造

**文件**: `SubjectClassifier.java`

#### 4.5.1 分类输出从单标签 → 结构化 JSON

```json
{
  "subjectType": "HUMANITIES",
  "suggestedStudyMode": "EXAM",
  "suggestedExamTrack": "KAOYAN_ZHENGZHI",
  "confidence": 0.86,
  "signals": ["马克思主义基本原理", "唯物辩证法", "选择题风格材料"]
}
```

#### 4.5.2 分类 Prompt 增补规则（摘要）

```
# 额外判断
- 若出现「行测/数量关系/判断推理/资料分析/言语理解」→ examTrack=KAOGONG_XINGCE
- 若出现「申论/归纳概括/提出对策/贯彻执行」→ KAOGONG_SHENLUN
- 若出现「公共基础知识/事业单位/法条识记/时政」→ KAOGONG_GONGJI
- 若出现「马原/毛中特/史纲/思修/肖秀荣」→ KAOYAN_ZHENGZHI
- 若出现「考研英语/阅读理解/完形填空/新题型」→ KAOYAN_ENGLISH
- 若出现「数一/数二/数三/高等数学/线性代数」且备考语境 → KAOYAN_MATH
- 若为指定专业课教材且非公共课 → KAOYAN_ZHUANYE + subjectType 细分
- 若仅为通识阅读/论文 → studyMode=UNDERSTAND, examTrack=null
```

#### 4.5.3 写入策略

1. 上传处理时：自动写入 `subject_type` + `suggested_*`（可先落 `documents` 或仅日志）。
2. 用户可在文档设置中**覆盖** `study_mode` / `exam_track`（最终以用户选择为准）。
3. 未选择时：EXAM 入口强制弹层选择 track。

### 4.6 Taxonomy 与 Prompt 装配矩阵

| exam_track | 允许记忆题 | 主推题型 | 解析结构 | 默认章节产量 |
|------------|------------|----------|----------|--------------|
| KAOGONG_XINGCE | 低 | 单选（题型化） | 方法 + 陷阱 | 20 题 |
| KAOGONG_SHENLUN | 中 | 材料小题结构（要点列表） | 踩点/采分点 | 6–10 小题 |
| KAOGONG_GONGJI | **高** | 单选 + 判断 + 填空 | 原文 + 记忆口诀 | 25 题 + 30 卡 |
| KAOYAN_ZHENGZHI | **高** | 单选 + 多选 | 踩点关键词 | 20 题 + 25 卡 |
| KAOYAN_ENGLISH | 中 | 阅读单选 + 词汇卡 | 定位句 + 干扰分析 | 1 篇阅读 + 15 词卡 |
| KAOYAN_MATH | 低 | 计算 + 单选 | 步骤推导 | 12 题 |
| KAOYAN_ZHUANYE | 中高 | 单选 + 简答要点 + 填空 | 原文依据 | 15–25 题 |
| CUSTOM | 中 | 单选 + 填空 | 原文依据 | 15 题 |

### 4.7 代码改造点（Taxonomy）

| 序号 | 改动项 | 文件/位置 | 说明 |
|------|--------|-----------|------|
| T1 | 扩展 `SubjectClassifier` 输出 | `SubjectClassifier.java` | JSON 结构化分类 |
| T2 | `Document` 实体加字段 | `entity/Document.java` | `studyMode`, `examTrack`, `examDate` |
| T3 | schema + migration | `schema.sql` / `migration_00x.sql` | 新列 |
| T4 | `AiGeneratorBase` 增加装配 | `buildExamTrackRules()`, `buildPromptPack()` | 模式路由 |
| T5 | 文档设置 API | `DocumentController` | PUT 更新 mode/track |
| T6 | 前端文档设置 UI | 侧边栏/文档详情 | 模式切换 |

---

## 5. 应试模式 Prompt 方案

### 5.1 Prompt 装配架构

```
PromptPack =
  [SYSTEM_ROLE]          // 按 mode 切换人格
+ [COMMON_RULES]         // 共有铁律（防幻觉、中文、可追溯）
+ [MODE_RULES]           // UNDERSTAND | EXAM 差异
+ [EXAM_TRACK_RULES]     // 仅 EXAM：按 track
+ [SUBJECT_RULES]        // 内容学科策略（专业课保留）
+ [OUTPUT_SCHEMA]        // JSON schema
+ [QUALITY_GATES]        // 质量红线
```

**原则**：
- 不在每个 Generator 复制大段 Prompt。
- 新建 `PromptPackBuilder`（或 `AiGeneratorBase` 内聚方法）统一装配。
- UNDERSTAND 尽量复用现有文案；EXAM 使用新模板，避免「一套 Prompt 两头不讨好」。

### 5.2 公共规则（两种模式共用，修订版）

```text
# 基本规则
- 严格基于【文档上下文】出题/制卡，严禁编造文档未出现的事实、数据、法条编号、年份。
- 使用简体中文；专有名词首次可保留英文。
- 每道题/每张卡必须能在上下文中找到依据；无法依据则不要生成该项。
- 禁止元数据题（页码、章节号归属、「本文作者认为」类空泛题）。
- 输出必须是合法 JSON，不要 Markdown 围栏外的解释文字。
```

### 5.3 UNDERSTAND 模式（现有逻辑保留，小改）

- 保留「深度理解 / 情境闪卡 / 费曼笔记」方向。
- **删除「全局禁止定义题」的绝对化表述**，改为：
  - UNDERSTAND：定义题权重 ≤ 20%。
  - EXAM：由 track 决定（公基/政治可 ≥ 50%）。

### 5.4 EXAM 模式 · 系统人格

```text
你是中国考公/考研命题与教研专家。你的任务不是写「读后感」，而是产出
「能直接用于刷题与背诵」的标准化训练材料。

核心标准：
1. 像真题：题干、选项、干扰项符合目标考试语感。
2. 可核对：正确答案必须被给定文档片段支持。
3. 可覆盖：优先覆盖本章 keyConcepts 与 weight=high 的考点。
4. 可提分：解析要写清「为什么对/为什么错/如何记住」。
```

### 5.5 EXAM · 测验 Prompt（主模板）

```text
你是{TRACK_LABEL}命题专家。基于【本章文档上下文】生成{TOTAL}道测验题。

{COMMON_RULES}
{EXAM_TRACK_RULES}
{SUBJECT_RULES}

# 本章信息
- 章节标题: {SECTION_TITLE}
- 核心考点清单(必须优先覆盖，能覆盖则覆盖):
{KEY_CONCEPTS}
- 易错点: {PITFALLS}
- 章节权重: {WEIGHT}

# 题型配额
{QUESTION_QUOTA}
# 示例: SINGLE:12, MULTI:4, FILL_BLANK:4, JUDGE:0

# 命题铁律
1. 每题只考一个明确考点；禁止超纲到上下文未出现的知识。
2. 干扰项必须「像对的」：概念混淆、条件偷换、范围扩大/缩小、因果倒置。
3. 禁止「以上都对/以上都错」凑数。
4. 若上下文信息不足以支撑某考点，跳过该考点，不要硬编。
5. difficulty: 1-5（1基础识记 3理解应用 5综合推理），贴合{TRACK_LABEL}真实难度。

# 解析格式（explanation 纯文本）
【考点】...
【依据】引用或改写文档关键句（勿杜撰页码）
【正确原因】...
【干扰项】A... B... C... D...
【记忆提示】一句话口诀或对比（可空）

# 输出 JSON
{
  "deckTitle": "≤16字，含章节名",
  "sectionId": "{SECTION_ID}",
  "coverage": [{"concept":"考点","covered":true}],
  "quizzes": [
    {
      "type": "SINGLE|MULTI|FILL_BLANK|JUDGE",
      "question": "...",
      "options": ["A. ...","B. ...","C. ...","D. ..."],
      "correctAnswer": "A. ... 或 多选 'A,C' 或 填空关键词 或 判断 true/false",
      "explanation": "...",
      "difficulty": 3,
      "examPoint": "对应考点短名",
      "cognitiveLevel": "remember|understand|apply|analyze"
    }
  ]
}
```

### 5.6 EXAM · 各 Track 规则（`buildExamTrackRules`）

#### KAOGONG_XINGCE（行测）

```text
# 行测策略
- 优先识别材料属于：言语/数量/判断/资料 中的哪类，按该类命题。
- 言语：逻辑填空注重搭配与语境；片段阅读注重主旨/意图/细节/推断。
- 判断：图形/定义/类比/逻辑判断，干扰项贴近常见陷阱。
- 数量/资料：给出可计算数据，答案必须可从材料算出；解析写步骤。
- 禁止空泛时政评论题（除非材料本身是时政常识段）。
- 题干风格贴近国考/省考：简洁、客观、少口语。
```

#### KAOGONG_SHENLUN（申论）

```text
# 申论策略
- 不要生成「四选一常识题」为主；以材料阅读任务为主。
- 题型：归纳概括、综合分析、提出对策、应用文要点提纲。
- 每题输出：
  - question: 题干（含作答要求字数）
  - correctAnswer: 标准答案要点列表（分条，带关键词）
  - explanation: 评分采分点 + 材料定位逻辑
- 答案必须是「要点句」，不是长散文。
```

#### KAOGONG_GONGJI（公基）

```text
# 公基策略
- 鼓励识记题：定义、时间、人物、法条要旨、机构职能。
- 干扰项用「相近法条/相近历史事件/相近数据」构造。
- 解析必须给记忆锚点（口诀、对比表一句话）。
- cognitiveLevel 以 remember/understand 为主。
```

#### KAOYAN_ZHENGZHI（考研政治）

```text
# 考研政治策略
- 单选+多选并重；多选干扰项要「部分正确」。
- 解析必须列出踩点关键词（阅卷采分点风格）。
- 马原重原理对应；毛中特/史纲重时间线与表述准确性；思修重规范表述。
- 禁止时政胡编；文档未出现的会议/文件名不得出现。
```

#### KAOYAN_ENGLISH（考研英语）

```text
# 考研英语策略
- 优先：词汇卡（词义+搭配+例句来自材料）、阅读理解题（细节/推理/主旨/态度/词义）。
- 阅读题必须能在材料中定位；解析写「定位句意译 + 干扰项排除」。
- 不生成与材料无关的作文模板题（除非用户显式要求）。
```

#### KAOYAN_MATH（考研数学）

```text
# 考研数学策略
- 题型：计算题（步骤）、选择题（概念/计算）。
- 必须给出关键中间步骤；最终答案唯一可检验。
- 强调适用条件与常见陷阱（漏讨论、符号错误）。
- 禁止无数据硬考「谈谈理解」。
```

#### KAOYAN_ZHUANYE（专业课）

```text
# 专业课策略
- 结合 SUBJECT_RULES（算法/理论/医学等）。
- 名词解释/简答：correctAnswer 用「要点列表」。
- 选择/填空：紧扣定义、定理条件、对比辨析。
- 覆盖 keyConcepts；high weight 章节提高应用/辨析比例。
```

### 5.7 EXAM · 闪卡 Prompt（主模板）

```text
你是{TRACK_LABEL}备考记忆教练。基于本章内容生成{COUNT}张闪卡。

{COMMON_RULES}
{EXAM_TRACK_RULES}

# 卡片政策（应试）
- 允许并鼓励：定义卡、对比卡、口诀卡、条件卡、易错点卡。
- 一张卡一个考点（原子化）。
- 正面(question)：可以是「术语」「填空」「对比提问」「情境判断」。
- 背面(answer)：标准表述 + 可选记忆锚点；公基/政治答案以「可背诵短句」为主。
- 答案建议 ≤ 120 字；列举类可分号分隔 3-5 点。
- 必须标注 examPoint 与 cardType。

# cardType
DEFINITION | COMPARISON | CLOZE | MNEMONIC | PITFALL | APPLICATION

# 输出 JSON
{
  "deckTitle": "...",
  "sectionId": "{SECTION_ID}",
  "coverage": [{"concept":"...","covered":true}],
  "cards": [
    {
      "question": "...",
      "answer": "...",
      "cardType": "DEFINITION",
      "examPoint": "...",
      "memoryHook": "可选口诀"
    }
  ]
}
```

**关键变更**：删除 EXAM 模式下「禁止定义题/禁止列举」；UNDERSTAND 模式可继续限制。

### 5.8 EXAM · 笔记 Prompt（降权但保留）

应试模式下笔记定位为 **「考点速记页」**，不是学术长文：

```text
输出结构（Markdown）：
# {章节名} · 考点速记
## 本章必背清单（条目化，可直接背）
## 高频对比表（Markdown 表格）
## 易错点 3-5 条
## 预测题型（本考点在考试中怎么出）
## 10 分钟自测（3 问，不给答案）
```

禁止：大段费曼散文、过多 Mermaid（可选 0–1 个）。

### 5.9 EXAM · 大纲 Prompt 增强

在 `AiOutlineGenerator` 中，当 `studyMode=EXAM`：

- `weight=high` 定义为「高频考点章」。
- `key_concepts` 必须是**可命题考点名**（不是文学性标题）。
- 新增字段建议：
  - `examFocus`: 本章主考形式（记忆/计算/材料分析…）
  - `suggestedQuestionCount` / `suggestedCardCount`

### 5.10 温度与模型参数

| 任务 | UNDERSTAND | EXAM |
|------|------------|------|
| 闪卡 temperature | 0.6 | **0.15** |
| 测验 temperature | 0.3 | **0.15** |
| 笔记 temperature | 0.3 | **0.2** |
| 大纲 temperature | 0.2 | **0.1** |
| 答案校验 temperature | — | **0.0–0.1** |

实现：EXAM 模式使用独立 Bean 或调用时覆盖参数（若 OpenAI 兼容 API 支持 per-request temperature，优先 per-request）。

### 5.11 Prompt 文件落地建议

| 文件 | 职责 |
|------|------|
| `ai/prompt/PromptPackBuilder.java` | 装配 |
| `ai/prompt/ExamTrackRules.java` | track 规则常量 |
| `ai/prompt/UnderstandPrompts.java` | 理解模式模板 |
| `ai/prompt/ExamPrompts.java` | 应试模式模板 |
| `docs/ai-prompts.md` | 同步更新文档（与代码一致） |

---

## 6. 章节覆盖生成：数据流设计

### 6.1 核心思想

**不再以「整文档语义 Top-K + 一次 5 题」为主路径**；  
改为：**大纲章节 = 生成与学习的原子单元**。

### 6.2 端到端数据流

```
[1] 文档 COMPLETED
        │
        ▼
[2] 大纲就绪 (document_outlines)
        │  sections[].id / title / startChunk / endChunk
        │  key_concepts / weight / pitfalls
        ▼
[3] 初始化章节覆盖行 (section_coverage)
        │  每章一条: quiz_target, card_target, status=PENDING
        ▼
[4] 用户选择章节 s3（或「生成全部 high 权重章」）
        │
        ▼
[5] ChapterCoverageService.generate(sectionId, contentType)
        │
        ├─ 读取 chunk [start, end]（顺序全文，超长则滑窗分批）
        ├─ 组装 PromptPack(EXAM + track + subject)
        ├─ 分批 LLM 调用直到达到 target 或上下文耗尽
        ├─ (可选) AnswerVerifier 二次校验，过滤无依据题
        ├─ 写入 quizzes/flashcards，绑定 section_id + exam_point
        ├─ 回写 source_segment（按题 embedding 检索最近 chunk）
        └─ 更新 section_coverage 计数与 coverage_json
        ▼
[6] 前端展示章节进度
        已生成题数 / 目标题数 / 掌握率 / 薄弱考点
        ▼
[7] 学习闭环
        刷题 → attempts → 错题本
        背卡 → SM-2 review
        覆盖率与正确率共同计算 mastery
```

### 6.3 上下文构建策略（替换纯 Top-K）

| 场景 | 策略 |
|------|------|
| 章节 chunk 数 ≤ 20 | 顺序取全量，15k 字符内截断 |
| 章节 chunk 数 > 20 | **滑窗分批生成**：窗 12 chunk，步长 8，每窗生成一部分，合并去重 |
| 用户点「整本一键」 | 仅处理 `weight=high` 章，异步队列串行/有限并行 |
| 仍需语义补充时 | 在本章范围内二次向量检索（filter: chunk_index in range），禁止跨章串味 |

### 6.4 产量与分批算法

```
targetQuiz = section.suggestedQuestionCount
           ?? trackDefault (见 Taxonomy 表)
           ?? 15

batchSize = 8   // 单次 LLM 稳定输出规模
batches   = ceil(target / batchSize)

for each batch:
  call LLM with existingQuestions hint (防重复)
  verify & save
  if validCount 连续两批为 0: break  // 上下文榨干
```

闪卡同理，`batchSize=10`，`targetCard` 默认 20–40。

### 6.5 覆盖状态机

```
PENDING      → 未生成
GENERATING   → 生成中（防并发）
PARTIAL      → 已生成但 < target * 0.6
READY        → 达到目标产量
FAILED       → 生成失败可重试
```

`mastery`（掌握度，0–100）建议：

```
mastery =
  0.4 * coverageRatio          // 生成覆盖
+ 0.4 * quizAccuracy           // 答题正确率（有 attempts 时）
+ 0.2 * dueReviewCompletion    // 到期卡复习完成率
```

### 6.6 答案校验子流程（可选 Phase 1.5）

```
生成题 → Verifier Prompt:
  "给定原文片段与题目，判断 correctAnswer 是否被原文支持？
   选项是否存在明显错误？输出 {pass, reason, fixedAnswer?}"
     │
     ├─ pass=true  → 入库
     └─ pass=false → 丢弃或标记 status=NEEDS_REVIEW
```

### 6.7 与现有 sourceSegment 修复

**现状问题**：`src = matches.get(i)` 按数组下标绑定，题与片段不对齐。

**改造**：

```
for each quiz/card:
  embed(question + answer)
  search within docUuid AND chunk_index ∈ [start, end]
  take top-1 text as source_segment
  store source_chunk_index
```

### 6.8 异步与超时

章节批量生成可能 > 60s：

- 提供 **同步小批**（单批 ≤ 8 题，适合现在 HTTP）
- 提供 **异步任务**（整章/整书）：
  - `POST /exam/sections/{id}/generate` → 返回 `jobId`
  - `GET /exam/jobs/{jobId}` 查进度
  - 或 SSE 推送 progress

优先实现：同步分批 + 前端循环「继续生成本章」；异步作为 Phase 2。

---

## 7. API 改造清单

### 7.1 扩展现有 API（兼容）

#### `POST /flashcards/generate`

**现有字段保留**，新增：

| 字段 | 类型 | 说明 |
|------|------|------|
| `studyMode` | string | `UNDERSTAND` \| `EXAM`，可空=文档默认 |
| `examTrack` | string | 可空 |
| `sectionId` | string | 大纲节点 id，如 `s1-2` |
| `targetCount` | int | 目标产量，EXAM 默认按 track |
| `coverageMode` | boolean | true=章节覆盖策略（忽略全局 Top-K） |

行为：
- `coverageMode=true` 时 **必须** 有 `sectionId` 或 `startChunk+endChunk`。
- 返回体增加：`deckId`, `sectionId`, `generated`, `coverageSummary`。

#### `POST /quizzes/generate`

字段同闪卡；题型配额可由服务端按 track 决定，也可接受：

```json
{ "quota": { "SINGLE": 12, "MULTI": 4, "FILL_BLANK": 4 } }
```

#### `GenerateRequest.java` 改造

```java
// 扩展字段
private String studyMode;
private String examTrack;
private String sectionId;
private Integer targetCount;
private Boolean coverageMode;
private Map<String, Integer> quota; // 可选
```

### 7.2 新增 Exam / Coverage API

| 方法 | 路径 | 说明 |
|------|------|------|
| `PUT` | `/documents/{id}/study-profile` | 设置 `studyMode` / `examTrack` / `examDate` |
| `GET` | `/documents/{id}/study-profile` | 读取学习档案 + 分类建议 |
| `GET` | `/documents/{docId}/sections` | 从大纲展开章节列表 + 覆盖进度 |
| `GET` | `/documents/{docId}/sections/{sectionId}` | 单章详情（考点、进度、推荐动作） |
| `POST` | `/documents/{docId}/sections/{sectionId}/generate` | **一键章节生成**（quiz/card/both） |
| `POST` | `/documents/{docId}/sections/{sectionId}/generate/more` | 在已有基础上追加生成 |
| `GET` | `/documents/{docId}/coverage` | 全书覆盖看板 |
| `GET` | `/exam/today` | 今日任务（到期卡+薄弱章+建议刷题数） |
| `POST` | `/exam/jobs` | （Phase2）异步整书生成 |
| `GET` | `/exam/jobs/{jobId}` | （Phase2）任务进度 |

### 7.3 `POST .../sections/{sectionId}/generate` 请求/响应

**Request**

```json
{
  "contentTypes": ["QUIZ", "FLASHCARD"],
  "targetQuizCount": 20,
  "targetCardCount": 25,
  "studyMode": "EXAM",
  "examTrack": "KAOYAN_ZHUANYE"
}
```

**Response**

```json
{
  "code": 0,
  "data": {
    "sectionId": "s3",
    "sectionTitle": "唯物辩证法的三大规律",
    "quizDeckId": 101,
    "cardDeckId": 102,
    "quizzesGenerated": 18,
    "cardsGenerated": 24,
    "coverage": {
      "conceptsTotal": 6,
      "conceptsCovered": 5,
      "status": "READY",
      "mastery": 12
    },
    "droppedByVerifier": 2,
    "warnings": ["考点「否定之否定」上下文不足，已跳过"]
  }
}
```

### 7.4 `GET .../sections` 响应

```json
{
  "sections": [
    {
      "sectionId": "s1",
      "title": "马克思主义是关于...",
      "level": 1,
      "weight": "high",
      "startChunk": 0,
      "endChunk": 12,
      "keyConcepts": ["..."],
      "quizCount": 18,
      "quizTarget": 20,
      "cardCount": 22,
      "cardTarget": 25,
      "status": "PARTIAL",
      "mastery": 35,
      "accuracy": 0.72
    }
  ],
  "summary": {
    "totalSections": 8,
    "readySections": 3,
    "overallCoverage": 0.41
  }
}
```

### 7.5 今日任务 API

`GET /exam/today?docId=`（docId 可空=跨文档）

```json
{
  "examDate": "2026-12-20",
  "daysLeft": 151,
  "dueCards": 17,
  "weakSections": [{ "sectionId": "s3", "title": "...", "accuracy": 0.45 }],
  "suggested": {
    "reviewCards": 17,
    "practiceQuizzes": 20,
    "focusSectionId": "s3"
  }
}
```

### 7.6 Controller / Service 分层建议

| 层 | 类 | 职责 |
|----|----|------|
| Controller | `ExamController` 或挂在 `DocumentController` | HTTP |
| Service | `StudyProfileService` | mode/track |
| Service | `SectionCoverageService` | 覆盖状态 CRUD + 进度 |
| Service | `ChapterGenerateService` | 编排章节生成 |
| AI | `PromptPackBuilder` | Prompt |
| AI | 现有 Generators | 增加重载：接受 PromptPack + targetCount + sectionMeta |
| AI | `AnswerVerifier`（新） | 校验 |

**原则**：Controller 不直接拼 Prompt；不把覆盖逻辑塞进 Generator。

### 7.7 安全与鉴权

- 全部走现有 JWT + `documentService.verifyOwnership`。
- 生成接口限流：每用户每分钟章节生成次数（防刷爆 LLM 账单）。
- `targetCount` 上限：测验 ≤ 50，闪卡 ≤ 60（单请求）。

---

## 8. 数据库改造清单

### 8.1 `documents` 表扩展

```sql
ALTER TABLE documents
  ADD COLUMN study_mode VARCHAR(20) DEFAULT 'UNDERSTAND'
    COMMENT 'UNDERSTAND|EXAM',
  ADD COLUMN exam_track VARCHAR(40) DEFAULT NULL
    COMMENT 'KAOGONG_XINGCE|...|CUSTOM',
  ADD COLUMN exam_date DATE DEFAULT NULL
    COMMENT '目标考试日',
  ADD COLUMN suggested_exam_track VARCHAR(40) DEFAULT NULL
    COMMENT '分类器建议赛道';
```

### 8.2 新建 `section_coverage` 表

```sql
CREATE TABLE IF NOT EXISTS section_coverage (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  doc_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  section_id VARCHAR(64) NOT NULL COMMENT '大纲节点 id，如 s1-2',
  section_title VARCHAR(200),
  level INT DEFAULT 1,
  weight VARCHAR(20),
  start_chunk INT,
  end_chunk INT,
  key_concepts_json JSON COMMENT '考点清单',
  quiz_target INT DEFAULT 15,
  card_target INT DEFAULT 20,
  quiz_count INT DEFAULT 0,
  card_count INT DEFAULT 0,
  covered_concepts_json JSON COMMENT '已覆盖考点',
  status VARCHAR(20) DEFAULT 'PENDING'
    COMMENT 'PENDING|GENERATING|PARTIAL|READY|FAILED',
  mastery INT DEFAULT 0 COMMENT '0-100',
  last_generated_at DATETIME,
  deleted TINYINT DEFAULT 0,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_doc_section (doc_id, section_id),
  INDEX idx_sc_user (user_id),
  INDEX idx_sc_status (status),
  FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='章节覆盖进度';
```

### 8.3 `flashcards` / `quizzes` 扩展

```sql
ALTER TABLE flashcards
  ADD COLUMN section_id VARCHAR(64) DEFAULT NULL,
  ADD COLUMN exam_point VARCHAR(200) DEFAULT NULL,
  ADD COLUMN card_type VARCHAR(30) DEFAULT NULL,
  ADD COLUMN source_chunk_index INT DEFAULT NULL;

ALTER TABLE quizzes
  ADD COLUMN section_id VARCHAR(64) DEFAULT NULL,
  ADD COLUMN exam_point VARCHAR(200) DEFAULT NULL,
  ADD COLUMN cognitive_level VARCHAR(20) DEFAULT NULL,
  ADD COLUMN source_chunk_index INT DEFAULT NULL,
  ADD COLUMN verify_status VARCHAR(20) DEFAULT 'UNVERIFIED'
    COMMENT 'UNVERIFIED|PASSED|FAILED|NEEDS_REVIEW';
```

### 8.4 `card_decks` 扩展（可选）

```sql
ALTER TABLE card_decks
  ADD COLUMN section_id VARCHAR(64) DEFAULT NULL,
  ADD COLUMN study_mode VARCHAR(20) DEFAULT NULL;
```

便于「一章一 deck」列表展示。

### 8.5 异步任务表（Phase 2）

```sql
CREATE TABLE IF NOT EXISTS exam_generate_jobs (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  job_id VARCHAR(64) NOT NULL UNIQUE,
  user_id BIGINT NOT NULL,
  doc_id BIGINT NOT NULL,
  payload_json JSON,
  status VARCHAR(20) DEFAULT 'QUEUED',
  progress INT DEFAULT 0,
  result_json JSON,
  error_message VARCHAR(500),
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);
```

### 8.6 大纲 JSON 字段增强（非破坏）

在 outline section 节点建议增加（生成时写入，旧数据兼容缺失）：

```json
{
  "examFocus": "memory|calculation|material|mixed",
  "suggestedQuestionCount": 20,
  "suggestedCardCount": 25
}
```

---

## 9. 前端改造清单

### 9.1 文档级

| 改动 | 说明 |
|------|------|
| 上传完成/文档菜单 | 「学习模式」：理解 / 应试 |
| 应试时 | 必选 examTrack；可选考试日 |
| 侧边栏文档项 | 显示 track 小标签（行测/政治/专业课…） |

### 9.2 大纲 Step（Step 1）强化为「备考地图」

EXAM 模式下大纲页展示：

- 每章：覆盖进度条、题量、掌握度
- 主 CTA：**生成本章训练包** / **开始刷本章**
- 次 CTA：笔记/导图（降权）

### 9.3 闪卡 / 测验

| 改动 | 说明 |
|------|------|
| 生成按钮 | EXAM 默认「按当前章节生成 20 题」 |
| 列表筛选 | 按 section 过滤 |
| 答题结果 | 显示 examPoint；错题归入章节薄弱 |
| 产量 | 显示「本章 18/20」 |

### 9.4 今日任务入口（新）

- 桌面：个人中心看板顶部「今日备考」
- 移动：dashboard 首屏
- 数据：`GET /exam/today`

### 9.5 理解模式兼容

- 不选 EXAM 时 UI 与现网一致，避免老用户被打断。

---

## 10. 详细优化方案清单（按模块）

> 格式：**模块 → 现状问题 → 优化目标 → 怎么做 → 优先级 → 依赖**

---

### 模块 A：产品定位与模式切换

| 项 | 内容 |
|----|------|
| **编号** | A1 |
| **需要优化** | 产品只有「文档理解」一条路径，应试用户无心智入口 |
| **怎么优化** | 增加 `studyMode` 双模式；文档级切换；EXAM 主路径改为「章节训练」 |
| **优先级** | P0 |
| **涉及** | Document 实体、前端文档设置、GenerationRouter |
| **验收** | 用户可把文档标为考研政治，后续生成走应试 Prompt |

| 项 | 内容 |
|----|------|
| **编号** | A2 |
| **需要优化** | 6 步路径把笔记/导图放在刷题前，备考用户流失 |
| **怎么优化** | EXAM 模式下信息架构调整为：大纲地图 → 刷题/背卡 →（可选）速记笔记/导图 |
| **优先级** | P0 |
| **涉及** | `page.tsx`、`learning-path.tsx`、步骤文案 |
| **验收** | EXAM 默认着陆「章节地图」或「今日任务」，而非强制先生成长笔记 |

---

### 模块 B：Taxonomy / 分类

| 项 | 内容 |
|----|------|
| **编号** | B1 |
| **需要优化** | `subject_type` 8 类无法表达考公/考研赛道 |
| **怎么优化** | 新增 `exam_track` 枚举 + 分类器建议；用户可覆盖 |
| **优先级** | P0 |
| **涉及** | `SubjectClassifier`、DB、文档 API |
| **验收** | 上传肖秀荣风格材料可建议 `KAOYAN_ZHENGZHI` |

| 项 | 内容 |
|----|------|
| **编号** | B2 |
| **需要优化** | HUMANITIES 策略偏批判思考，不适配公基识记 |
| **怎么优化** | 出题策略以 `exam_track` 为第一优先级，`subject_type` 为第二 |
| **优先级** | P0 |
| **涉及** | `PromptPackBuilder` |
| **验收** | 同学科学术文档，不同 track 出题形态明显不同 |

| 项 | 内容 |
|----|------|
| **编号** | B3 |
| **需要优化** | 分类只取前 2000 字，易误判 |
| **怎么优化** | 前 2000 + 文件名 + 大纲标题（大纲生成后二次校正 track） |
| **优先级** | P1 |
| **涉及** | DocumentListener、Outline 完成后 hook |
| **验收** | 文件名含「行测」时 track 正确率提升 |

---

### 模块 C：Prompt 体系

| 项 | 内容 |
|----|------|
| **编号** | C1 |
| **需要优化** | 闪卡全局禁止定义/列举，伤害应试记忆 |
| **怎么优化** | 规则按 mode 分支；EXAM 允许 DEFINITION/MNEMONIC/CLOZE |
| **优先级** | P0 |
| **涉及** | `AiFlashcardGenerator`、`ExamPrompts` |
| **验收** | 公基章节可产出定义卡占比 ≥ 40% |

| 项 | 内容 |
|----|------|
| **编号** | C2 |
| **需要优化** | 测验 Prompt 是泛考试人格（CPA/AWS），无中国考公考研语感 |
| **怎么优化** | 按 track 注入命题规范与解析结构（见第 5 章） |
| **优先级** | P0 |
| **涉及** | `AiQuizGenerator`、`ExamTrackRules` |
| **验收** | 盲测：备考用户能分辨「像真题」比例显著高于改造前 |

| 项 | 内容 |
|----|------|
| **编号** | C3 |
| **需要优化** | 笔记 Prompt 过长、学术化，备考 ROI 低 |
| **怎么优化** | EXAM 笔记改为考点速记模板；限制篇幅与图表 |
| **优先级** | P1 |
| **涉及** | `AiNoteGenerator` |
| **验收** | 单章笔记可在 5 分钟内用于背诵 |

| 项 | 内容 |
|----|------|
| **编号** | C4 |
| **需要优化** | Prompt 散落各 Generator，难维护 |
| **怎么优化** | 抽取 `PromptPackBuilder` + 常量类；同步 `docs/ai-prompts.md` |
| **优先级** | P1 |
| **涉及** | `ai/prompt/*` |
| **验收** | 改 track 规则只改一处 |

| 项 | 内容 |
|----|------|
| **编号** | C5 |
| **需要优化** | EXAM 下 temperature 偏高，表述不稳 |
| **怎么优化** | EXAM 全链路 0.1–0.2；校验 0.0–0.1 |
| **优先级** | P0 |
| **涉及** | `MilvusVectorStoreConfig` 或 per-request 参数 |
| **验收** | 同一章节两次生成考点重合度合理、表述波动下降 |

---

### 模块 D：章节覆盖生成引擎

| 项 | 内容 |
|----|------|
| **编号** | D1 |
| **需要优化** | 全局 Top-K 导致覆盖随机、漏考点 |
| **怎么优化** | EXAM 默认 `coverageMode`：按章节 chunk 顺序/滑窗生成 |
| **优先级** | P0 |
| **涉及** | `ChapterGenerateService`、`AiGeneratorBase.buildContextFromRange` |
| **验收** | 指定章节生成内容不出现明显跨章考点 |

| 项 | 内容 |
|----|------|
| **编号** | D2 |
| **需要优化** | 单次约 5 题，无法刷题 |
| **怎么优化** | `targetCount` + 分批循环 + existingQuestions 去重 |
| **优先级** | P0 |
| **涉及** | Generators 重载、并行策略调整 |
| **验收** | 单章稳定产出 ≥ 15 道有效题 |

| 项 | 内容 |
|----|------|
| **编号** | D3 |
| **需要优化** | 无覆盖状态，用户不知道学到哪 |
| **怎么优化** | `section_coverage` 表 + sections API + 前端进度条 |
| **优先级** | P0 |
| **涉及** | DB、Service、Outline 初始化 hook |
| **验收** | 大纲页可见每章 题量/目标/状态 |

| 项 | 内容 |
|----|------|
| **编号** | D4 |
| **需要优化** | 大章节 15k 截断丢内容 |
| **怎么优化** | 滑窗分批（窗 12 / 步 8），合并去重 |
| **优先级** | P1 |
| **涉及** | `ChapterGenerateService` |
| **验收** | 长章节尾部考点仍能入题 |

| 项 | 内容 |
|----|------|
| **编号** | D5 |
| **需要优化** | 整书生成超时 |
| **怎么优化** | Phase1：前端逐章；Phase2：job 队列 + 进度 |
| **优先级** | P2 |
| **涉及** | `exam_generate_jobs`、RabbitMQ 可选 |
| **验收** | 8 章文档可后台跑完并通知 |

| 项 | 内容 |
|----|------|
| **编号** | D6 |
| **需要优化** | 大纲 key_concepts 未参与命题约束 |
| **怎么优化** | 注入 Prompt「考点清单」；输出 `coverage[]` 回写 |
| **优先级** | P0 |
| **涉及** | 章节生成 Prompt、coverage 更新 |
| **验收** | 生成结果 coverage 可对应 key_concepts |

---

### 模块 E：答案质量与溯源

| 项 | 内容 |
|----|------|
| **编号** | E1 |
| **需要优化** | `sourceSegment` 按下标错绑 |
| **怎么优化** | 题级 embedding 回查本章 chunk，存 `source_chunk_index` |
| **优先级** | P0 |
| **涉及** | parseAndSave 路径、Milvus filter |
| **验收** | 抽检 20 题，溯源片段与考点相关 ≥ 85% |

| 项 | 内容 |
|----|------|
| **编号** | E2 |
| **需要优化** | 无校验，幻觉选项破坏信任 |
| **怎么优化** | `AnswerVerifier` 二次 LLM/规则校验；失败丢弃或 NEEDS_REVIEW |
| **优先级** | P1 |
| **涉及** | 新 AI 组件、quiz.verify_status |
| **验收** | 人工抽检错误答案率下降；有 dropped 计数 |

| 项 | 内容 |
|----|------|
| **编号** | E3 |
| **需要优化** | 用户无法快速举报错题 |
| **怎么优化** | 题目反馈「答案有误」→ 降低权重/移出错题推荐 |
| **优先级** | P2 |
| **涉及** | 前端按钮 + feedback API |
| **验收** | 反馈后不再出现在「今日推荐」 |

| 项 | 内容 |
|----|------|
| **编号** | E4 |
| **需要优化** | 多选题/判断题数据模型不足 |
| **怎么优化** | `quiz_type` 扩展 MULTI/JUDGE；前端作答组件适配 |
| **优先级** | P1 |
| **涉及** | Quiz 实体、QuizView |
| **验收** | 政治多选可完整作答判分 |

---

### 模块 F：学习闭环（习惯）

| 项 | 内容 |
|----|------|
| **编号** | F1 |
| **需要优化** | 有 SM-2/错题本，但无「今日必须完成」入口 |
| **怎么优化** | `GET /exam/today` + 看板首屏任务卡 |
| **优先级** | P1 |
| **涉及** | StatsDashboard、新 API |
| **验收** | 登录后 1 次点击进入今日刷题/背卡 |

| 项 | 内容 |
|----|------|
| **编号** | F2 |
| **需要优化** | 错题本未按章节/考点聚合 |
| **怎么优化** | error-book 增加 sectionId/examPoint 聚合视图 |
| **优先级** | P1 |
| **涉及** | QuizService error-book、ErrorBookView |
| **验收** | 可见「第 3 章错 6 次」 |

| 项 | 内容 |
|----|------|
| **编号** | F3 |
| **需要优化** | 掌握度仅靠自觉 |
| **怎么优化** | section mastery 公式（覆盖+正确率+复习） |
| **优先级** | P1 |
| **涉及** | SectionCoverageService |
| **验收** | 刷题后 mastery 数值变化合理 |

| 项 | 内容 |
|----|------|
| **编号** | F4 |
| **需要优化** | 无考试日压力感 |
| **怎么优化** | exam_date → 倒计时 + 每日建议量动态调整 |
| **优先级** | P2 |
| **涉及** | study-profile、today API |
| **验收** | 设置考试日后展示剩余天数 |

---

### 模块 G：API / 后端工程

| 项 | 内容 |
|----|------|
| **编号** | G1 |
| **需要优化** | `GenerateRequest` 字段不足 |
| **怎么优化** | 扩展 mode/track/sectionId/targetCount/coverageMode/quota |
| **优先级** | P0 |
| **涉及** | DTO、Controller、前端 api client |
| **验收** | 旧请求仍兼容；新字段生效 |

| 项 | 内容 |
|----|------|
| **编号** | G2 |
| **需要优化** | 生成逻辑挤在 Generator，难测 |
| **怎么优化** | `ChapterGenerateService` 编排；Generator 变纯「LLM+解析」 |
| **优先级** | P0 |
| **涉及** | service 层新类 |
| **验收** | 单元测试可 mock Generator 测覆盖状态机 |

| 项 | 内容 |
|----|------|
| **编号** | G3 |
| **需要优化** | 并发生成可能重复 deck |
| **怎么优化** | section+type 维度锁（DB 唯一或 Redis/内存锁） |
| **优先级** | P1 |
| **涉及** | SectionCoverageService status=GENERATING |
| **验收** | 双重点击不产生双倍脏数据 |

| 项 | 内容 |
|----|------|
| **编号** | G4 |
| **需要优化** | LLM 成本与滥用 |
| **怎么优化** | 用户级 rate limit + targetCount 上限 + 日配额 |
| **优先级** | P1 |
| **涉及** | 过滤器或 Service 计数 |
| **验收** | 超限返回明确错误码 |

| 项 | 内容 |
|----|------|
| **编号** | G5 |
| **需要优化** | `docs/ai-prompts.md` 与代码漂移 |
| **怎么优化** | 改造时同步更新；关键模板以代码常量为准 |
| **优先级** | P2 |
| **涉及** | docs |
| **验收** | 文档含 EXAM track 专章 |

---

### 模块 H：前端体验

| 项 | 内容 |
|----|------|
| **编号** | H1 |
| **需要优化** | 生成等待价值感低（等很久只有 5 题） |
| **怎么优化** | 进度展示「第 2/3 批 · 已出 12 题」；完成后直接「开始刷」 |
| **优先级** | P0 |
| **涉及** | QuizView/FlashcardView 生成 UX |
| **验收** | 生成结束 CTA 为刷题而非只预览 |

| 项 | 内容 |
|----|------|
| **编号** | H2 |
| **需要优化** | 无章节筛选 |
| **怎么优化** | deck/列表按 section 分组 |
| **优先级** | P1 |
| **涉及** | 前端列表组件 |
| **验收** | 可只练 s3 |

| 项 | 内容 |
|----|------|
| **编号** | H3 |
| **需要优化** | 申论/简答无法用四选一 UI |
| **怎么优化** | 按 quiz_type 切换作答组件（要点对照/自评） |
| **优先级** | P2 |
| **涉及** | QuizView |
| **验收** | 申论小题可对照采分点 |

| 项 | 内容 |
|----|------|
| **编号** | H4 |
| **需要优化** | 设计需符合 DESIGN.md |
| **怎么优化** | 应试新增组件沿用赤陶/米白体系，进度用 tabular-nums |
| **优先级** | P1 |
| **涉及** | 前端样式 |
| **验收** | 设计走查无违和 |

---

### 模块 I：评测与质量运营

| 项 | 内容 |
|----|------|
| **编号** | I1 |
| **需要优化** | 无内容质量量化 |
| **怎么优化** | 建立盲测表：考点对齐/像真题/可核对/可提分/成本；每版本 30 题抽样 |
| **优先级** | P1 |
| **涉及** | 运营文档 + 可选 eval 脚本 |
| **验收** | 版本对比有分数 |

| 项 | 内容 |
|----|------|
| **编号** | I2 |
| **需要优化** | 无黄金集回归 |
| **怎么优化** | 固定 3 份样本文档（公基/政治/专业课）+ 期望考点列表，CI 或手工跑 |
| **优先级** | P2 |
| **涉及** | `scripts/eval_exam_gen.py`（新建） |
| **验收** | 关键 Prompt 改动能看覆盖率变化 |

---

## 11. 分阶段落地路线

### Phase 0 · 准备（0.5–1 天）✅ 已完成

- [x] 确认主打楔子场景：**专业课/公基「按章刷题」**（`KAOYAN_ZHUANYE` + `KAOGONG_GONGJI`）
- [x] 冻结 track 枚举与 JSON schema → `ExamTrack.java`, `StudyMode.java`, `CoverageStatus.java`
- [x] 建 migration 脚本草案 → `migration_003_exam_mode.sql`

### Phase 1 · MVP（1–2 周）✅ 已实施

**目标**：上传讲义 → 选应试模式 → 选一章 → 出 ≥15 题 + ≥20 卡 → 能刷 → 有进度。

**分支**: `feat/exam-mode-phase1` (3 commits: `a2c9189` + `b09f8c1` + `25cc967`)

| 交付 | 对应编号 | 状态 |
|------|----------|------|
| DB：documents 扩展 + section_coverage + quiz/card 扩展字段 | 第 8 章 | ✅ 已实施, MySQL 5.7 兼容 |
| Taxonomy + study-profile API | B1, A1, G1 | ✅ 3 enums + StudyProfileService + 2 endpoints |
| PromptPack + EXAM 闪卡/测验模板（2 个 track 先做精） | C1, C2, C5 | ✅ ExamTrackRules(8 tracks) + ExamPrompts(4 templates) + PromptPackBuilder |
| ChapterGenerateService + 兼容扩展 generate API | D1, D2, D3, D6 | ✅ ChapterGenerateService + SectionCoverageService + generateExam in 2 generators |
| source_segment 修复 | E1 | ✅ embedding回查Milvus绑定source_chunk_index |
| 前端：模式切换 + 大纲进度 + 章节生成 CTA | A2, H1 | ✅ ExamModeToggle(sidebar+header) + api.ts + page.tsx集成 |
| 温度下调 | C5 | ✅ examChatModel bean @ 0.15 |

**审查发现并修复**:
- deckId 在 insert 后创建导致 FK 为空 → 已修复
- GENERATING 锁无超时 → cleanupStaleLocks() 10分钟TTL
- 无输入校验 → controller 层枚举+范围校验

**暂缓**：申论全流程、异步整书、AnswerVerifier、英语阅读长文。

### Phase 2 · 可信与闭环（1–2 周）

- AnswerVerifier（E2）
- 多选/判断（E4）
- 今日任务（F1–F3）
- 滑窗长章（D4）
- 更多 track 规则补齐
- 限流（G4）

### Phase 3 · 扩展（按需）

- 异步 job（D5）
- 申论采分点 UI（H3）
- 考试日计划（F4）
- 黄金集评测（I2）
- 大纲 examFocus 字段增强

---

## 12. 验收标准

### 12.1 功能验收

| ID | 标准 | 通过条件 |
|----|------|----------|
| V1 | 模式切换 | 文档可设 EXAM + track，刷新后保持 |
| V2 | 章节生成 | 任选一章，一次流程 ≥15 有效选择题或约定产量 |
| V3 | 覆盖可见 | 大纲/sections 接口返回 count/target/status |
| V4 | 无跨章串味 | 人工抽 10 题，跨章明显跑题 ≤1 |
| V5 | 溯源可用 | 80%+ 题目 source 与考点相关 |
| V6 | 兼容性 | studyMode=UNDERSTAND 时旧行为基本不变 |
| V7 | 记忆卡 | 公基/政治 EXAM 下定义类卡可生成 |

### 12.2 体验验收（找 3 个备考朋友）

| 问题 | 目标 |
|------|------|
| 是否愿意第二天继续用？ | ≥2/3 愿意 |
| 是否觉得比纯 ChatGPT 更适合刷本章？ | ≥2/3 同意 |
| 是否发现明显错答案？ | 单次体验 < 2 道致命错题 |
| 从打开到开始刷题是否 < 3 分钟？（已有文档） | 是 |

### 12.3 内容质量评分表（内部）

每题 1–5 分，版本均值对比：

1. 考点对齐  
2. 题型像真题  
3. 答案可核  
4. 解析有用  
5. 无幻觉  

**EXAM MVP 出门门槛**：五项均值 ≥ 3.5，且「答案可核」≥ 4.0。

---

## 13. 风险与约束

| 风险 | 影响 | 缓解 |
|------|------|------|
| LLM 成本随产量上升 | 账单 | 分批上限、日配额、仅 high 章一键生成 |
| 生成变慢 | 体验 | 前端分批进度；先同步单章 |
| 大纲 chunk 映射不准 | 章节串味 | 允许用户微调大纲范围；生成后人工反馈 |
| 用户 PDF 质量差 | 垃圾进垃圾出 | 明确提示「基于你的材料」；鼓励上传权威讲义 |
| 版权与真题 | 法律 | 只基于用户自有文档生成，不做真题库分发 |
| 双模式复杂度 | 维护 | Prompt 集中管理；Phase1 只精做 2 个 track |
| Windows 构建/运行 | 工程 | 继续遵循 CLAUDE.md：clean/package 分开、java -jar |

---

## 附录 A：Phase 1 文件改动清单（✅=已实施, ⏳=待跟进）

```
backend/src/main/resources/db/migration_003_exam_mode.sql   # ✅ 新建, MySQL 兼容
backend/src/main/java/com/edumerge/enums/StudyMode.java      # ✅ 新建
backend/src/main/java/com/edumerge/enums/ExamTrack.java      # ✅ 新建 (8 tracks)
backend/src/main/java/com/edumerge/enums/CoverageStatus.java  # ✅ 新建
backend/src/main/java/com/edumerge/entity/Document.java       # ✅ +5字段
backend/src/main/java/com/edumerge/entity/SectionCoverage.java # ✅ 新建
backend/src/main/java/com/edumerge/entity/Flashcard.java      # ✅ +4字段
backend/src/main/java/com/edumerge/entity/Quiz.java           # ✅ +5字段
backend/src/main/java/com/edumerge/entity/CardDeck.java       # ✅ +2字段
backend/src/main/java/com/edumerge/mapper/SectionCoverageMapper.java # ✅ 新建
backend/src/main/java/com/edumerge/dto/GenerateRequest.java   # ✅ +6字段
backend/src/main/java/com/edumerge/dto/StudyProfileRequest.java  # ✅ 新建
backend/src/main/java/com/edumerge/dto/SectionCoverageResponse.java # ✅ 新建
backend/src/main/java/com/edumerge/dto/ChapterGenerateRequest.java  # ✅ 新建
backend/src/main/java/com/edumerge/ai/SubjectClassifier.java   # ⏳ Phase 2
backend/src/main/java/com/edumerge/ai/AiGeneratorBase.java     # ⏳ 无需改 (现有方法复用)
backend/src/main/java/com/edumerge/ai/AiFlashcardGenerator.java # ✅ +generateExam
backend/src/main/java/com/edumerge/ai/AiQuizGenerator.java     # ✅ +generateExam
backend/src/main/java/com/edumerge/ai/AiOutlineGenerator.java  # ⏳ Phase 2
backend/src/main/java/com/edumerge/ai/prompt/PromptPackBuilder.java # ✅ 新建
backend/src/main/java/com/edumerge/ai/prompt/ExamTrackRules.java   # ✅ 新建
backend/src/main/java/com/edumerge/ai/prompt/ExamPrompts.java      # ✅ 新建
backend/src/main/java/com/edumerge/service/SectionCoverageService.java # ✅ 新建
backend/src/main/java/com/edumerge/service/ChapterGenerateService.java # ✅ 新建
backend/src/main/java/com/edumerge/service/StudyProfileService.java    # ✅ 新建
backend/src/main/java/com/edumerge/controller/ExamController.java      # ✅ 新建 (5 endpoints)
backend/src/main/java/com/edumerge/controller/DocumentController.java   # ⏳ 无需改 (ExamController 独立)
backend/src/main/java/com/edumerge/controller/FlashcardController.java  # ⏳ 无需改 (兼容)
backend/src/main/java/com/edumerge/controller/QuizController.java       # ⏳ 无需改 (兼容)
backend/src/main/java/com/edumerge/config/MilvusVectorStoreConfig.java  # ✅ +examChatModel bean

frontend/src/lib/api.ts                                 # ✅ +5 types + 4 functions
frontend/src/components/ExamModeToggle.tsx              # ✅ 新建
frontend/src/components/app-sidebar.tsx                 # ✅ +mode toggle button
frontend/src/app/page.tsx                               # ✅ +exam state + header toggle
docs/ai-prompts.md                                      # ⏳ Phase 2 (代码常量已定)
```

**实际实施**: 32 files changed, 1944+ insertions. 其中 18 个新建文件, 11 个修改文件, 3 个无需修改. 3 个推迟到 Phase 2.

## 附录 B：一章生成时序（Phase 1）

```
Client                API                   ChapterGenerateService           LLM
  |                    |                              |                       |
  | POST /sections/s3/generate                        |                       |
  |------------------->|                              |                       |
  |                    | generate(s3, QUIZ+CARD)      |                       |
  |                    |----------------------------->|                       |
  |                    |                              | lock coverage         |
  |                    |                              | load outline range    |
  |                    |                              | build context         |
  |                    |                              | pack EXAM prompts     |
  |                    |                              |---- batch1 quizzes -->|
  |                    |                              |<----- json -----------|
  |                    |                              | bind source chunks    |
  |                    |                              | save + update counts  |
  |                    |                              |---- batch2 ... ------>|
  |                    |                              | cards same...         |
  |                    |                              | status READY/PARTIAL  |
  |                    |<-----------------------------|                       |
  |  200 + summary     |                              |                       |
  |<-------------------|                              |                       |
  | 导航到刷题          |                              |                       |
```

## 附录 C：与先前诊断的对应关系

| 诊断结论 | 本方案落点 |
|----------|------------|
| 目标函数是理解不是应试 | A1 双模式 + C 章 EXAM Prompt |
| 学科不是考试体系 | B 章 Taxonomy + exam_track |
| Top-K 覆盖不足 | D1 章节顺序/滑窗 |
| 产量太少 | D2 targetCount 分批 |
| 禁止记忆题 | C1 按模式放开 |
| 答案不可信 | E1/E2 溯源与校验 |
| 朋友不形成习惯 | F 今日任务 + H1 生成后直达刷题 |

---

## 文档维护

| 版本 | 日期 | 说明 |
|------|------|------|
| v1.0 | 2026-07-22 | 初版：Prompt + Taxonomy + 章节覆盖数据流/API + 优化清单 |
| v1.1 | 2026-07-22 | Phase 1 实施完成：32 文件/1944+ 行, 3 commits on feat/exam-mode-phase1 |
| v1.2 | 2026-07-23 | Tutor Agent 系统对接：SectionCoverage 被 Tutor 工具链调用，章节约束检索实现，DRILL 内嵌答题。与 CHAT-TUTOR-OPTIMIZATION-PLAN v1.6 同步 |

**下一步**：Phase 2 (AnswerVerifier + 今日任务 + 限流)

---

## GSTACK REVIEW REPORT

| Review | Trigger | Why | Runs | Status | Findings |
|--------|---------|-----|------|--------|----------|
| CEO Review | `/autoplan` | Scope & strategy | 1 | issues_open | 10 findings: 4 CRITICAL (competitive positioning, unvalidated retention, zero competitor analysis, deferred hallucination fix), 4 HIGH, 2 MEDIUM |
| Eng Review | `/autoplan` | Architecture & tests | 1 | issues_open | 7 findings: 3 CRITICAL GAPs (coverage lock TTL, batch partial save, coverage-DB inconsistency), test plan missing |
| Design Review | `/autoplan` | UI/UX gaps | 1 | issues_open | EXAM landing page undefined, empty/error states missing, mobile adaptation sketchy |
| DX Review | `/autoplan` | Developer experience | 1 | clean | API design 7/10, missing Swagger docs, backward compat well-designed |

**CROSS-MODEL:** Codex unavailable — single-model (Claude subagent) only. CEO dual-voice consensus: 2/6 confirmed.

**VERDICT:** Plan APPROVED for Phase 1 implementation with 4 unresolved strategic challenges and 3 engineering critical gaps carried forward. Recommended: address T1-T3 (P1) before shipping, T4-T7 (P2) same branch.

**UNRESOLVED DECISIONS:**
- Strategic positioning: exam authenticity vs personalization wedge (CEO #1)
- Retention root cause unvalidated before building (CEO #2)
- Zero competitive landscape analysis (CEO #3)
- Hallucination risk deferred to optional Phase 1.5 (CEO #4)
+ 3 engineering critical gaps (coverage lock TTL, batch failure partial save, coverage-DB consistency)
