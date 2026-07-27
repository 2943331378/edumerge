# EduMerge AI 提示词规范（双学习模式）

> 单一规范源。记录 **理解模式(UNDERSTAND)** 与 **应试模式(EXAM)** 下各 AI 产物的提示词设计、nodeData schema 差异与调用链路。
> 创建：2026-07-27。状态：思维导图/测验/闪卡/笔记已全链路落地双模式；学习日志待统一。

## 1. 模式定义

| 维度 | 取值 | 位置 |
|------|------|------|
| 学习模式 `StudyMode` | `UNDERSTAND` / `EXAM` | `enums/StudyMode.java` |
| 导师对话模式 `TutorMode` | `EXPLAIN` / `SOCRATIC` / `EXAM`（独立维度） | `enums/TutorMode.java` |
| 应试赛道 `ExamTrack` | `KAOYAN_ZHUANYE` / `KAOGONG_GONGJI` / `KAOGONG_XINGCE` / `KAOGONG_SHENLUN` / `KAOYAN_ZHENGZHI` / `KAOYAN_ENGLISH` / `KAOYAN_MATH` / `CUSTOM` | `enums/ExamTrack.java` |

- 前端按文档维度切换：`ExamModeToggle` → `app/page.tsx` 的 `docModeMap`（`{studyMode, examTrack}`），通过 `updateStudyProfile` 持久化。
- 模式默认值：`UNDERSTAND`（未设置时）。

## 2. 各产物提示词分布

| 产物 | UNDERSTAND 提示词 | EXAM 提示词 | 是否区分模式 |
|------|-------------------|-------------|--------------|
| 思维导图 | `AiMindMapGenerator.UNDERSTAND_MINDMAP_TEMPLATE` | `AiMindMapGenerator.EXAM_MINDMAP_TEMPLATE`（注入 `ExamTrackRules`） | ✅ 已区分（本次） |
| 测验 | `AiQuizGenerator` 内联 systemTemplate（"严苛命题专家"） | `ExamPrompts.EXAM_QUIZ_TEMPLATE`（经 `PromptPackBuilder` 路由） | ✅ 见 [§4](#4-测验-quiz--双模式设计) |
| 闪卡 | `AiFlashcardGenerator` 内联（"认知心理学专家"） | `ExamPrompts.EXAM_FLASHCARD_TEMPLATE` | ✅ 见 [§5](#5-闪卡-flashcard--双模式设计) |
| 笔记(StudyNote) | Generator 内联（费曼式，6 模块 Markdown） | `ExamPrompts.EXAM_NOTE_TEMPLATE`（考点速记页，5 模块） | ✅ 见 [§6](#6-笔记-study-note--双模式设计) |
| 学习日志(FlowNote) | `AiFlowNoteGenerator` 内联（"学习日志整理助手"） | 同 UNDERSTAND | ❌ 待统一（见 §9） |

路由器：`ai/prompt/PromptPackBuilder.java` —— `buildQuizPrompt/buildFlashcardPrompt/buildNotePrompt` 在 `studyMode==EXAM` 时返回 ExamPrompts 模板，否则返回 `null`，由调用方走 Generator 内联逻辑。

## 3. 思维导图双模式设计（本次重点）

### 3.1 调用链路

```
前端 app/page.tsx (activeDocMode.studyMode/examTrack)
  → MindMapView (props: studyMode, examTrack)
    → api.ts generateMindMapStream({studyMode, examTrack, ...})
      → POST /mindmap/stream?studyMode=EXAM&examTrack=KAOGONG_GONGJI
        → MindMapController.stream(studyMode, examTrack)
          → AiMindMapGenerator.generateStream(studyMode, examTrack)
            → buildMindMapMessages(studyMode, examTrack)  // 选模板
```

非流式 `/mindmap/generate` 与 `MindMapService.generate` 同样透传。

### 3.2 UNDERSTAND 模式 — 概念理解导向

**目标**：帮用户看懂知识结构与联系，不是罗列名词、不是出题。

**Markmap 节点规则**：
- 4 级以内：中心主题 → 大概念 → 子概念 → 要点
- 节点写「概念 — 一句话本质」（≤25 字），**禁止只写名词**
- 用 `→ X` / `⇄ X` 标注关联与对比
- 凸显枢纽概念

**nodeData schema（理解模式）**：

| 字段 | 说明 | 必填 |
|------|------|------|
| `heading` | 节点标题（须与 markmap 一致） | ✅ |
| `essence` | 一句话讲清概念是什么（30-60 字） | ✅ |
| `why` | 为什么存在 / 解决什么问题（40-80 字） | ✅ |
| `analogy` | 直观类比或生活例子 | 可空 |
| `connection` | 与哪些概念关联/对比，点清异同（40-80 字） | ✅ |

选取标准：优先枢纽概念、易混淆概念、有推导/因果关系的概念；每父节点 ≤3 个增强节点。

### 3.3 EXAM 模式 — 考点地图导向

**目标**：导图是「考点地图」，看清考什么、怎么考、怎么拿分。

**Markmap 节点规则**：
- 4 级以内：章节主题 → 大考点 → 子考点 → 题型/得分点
- 节点写「考点名（题型/权重）」，如「行政处罚 — 单选高频」
- 按命题权重组织，高频考点放显眼分支
- 标注题型：单选/多选/判断/简答/案例

**nodeData schema（应试模式）**：

| 字段 | 说明 | 必填 |
|------|------|------|
| `heading` | 节点标题 | ✅ |
| `examPoint` | 考点短名 | ✅ |
| `questionType` | 典型题型（多个用顿号分隔） | ✅ |
| `technique` | 解题技巧/答题套路（30-80 字） | ✅ |
| `mistake` | 最常犯的错误/陷阱（20-50 字） | ✅ |
| `examRef` | 真题典型出现方式；无真题写考察方向 | ✅ |
| `weight` | `high` / `mid` / `low` | ✅ |

选取标准：优先高频考点、有真题的、易错点、高分值考点；每父节点 ≤3 个增强节点。

EXAM 模式额外注入 `ExamTrackRules`（按赛道命题策略，如公基「鼓励识记题、解析给记忆锚点」）。

### 3.4 前端渲染

`MindMapViewer` 用 markmap-lib 渲染 markdown；`nodeData` 匹配的节点加橙色圆点指示器，点击弹出 `MindMapNodePanel`。

`MindMapNodePanel` 按**字段存在性**自适应渲染（不依赖显式 mode 传参）：
- 有 `essence/why/analogy/connection` → 显示「本质/为什么/类比/联系与对比」分区 + 「理解」徽标
- 有 `examPoint/questionType/technique/mistake/examRef` → 显示考点元信息 + 「解题技巧/代码模板/易错点/真题考察」分区 + 「应试」徽标
- `weight` 渲染为高频/中频/低频色标
- 旧版本数据（无新字段）→ 提示重新生成

## 4. 测验 (Quiz) — 双模式设计

### 4.1 调用链路

```
前端 page.tsx (activeDocMode.studyMode/examTrack)
  → QuizView → api.ts generateQuizzes(...)  /  ChapterGenerateService（应试批量生成）
    → QuizController.generate(...)           /  QuizService → AiQuizGenerator.generateExam()
      → AiQuizGenerator.generate()           /  generateExam(studyMode, examTrack)
        → callLLM() 内联系统模板（UNDERSTAND） /  PromptPackBuilder.buildQuizPrompt()（EXAM）
```

- **UNDERSTAND 路径**：前端 `step 2` 手动触发 → `POST /quizzes/generate` → `QuizController.generate()` → `AiQuizGenerator.generate()` → 内联 prompt。
- **EXAM 路径**：`ChapterGenerateService` 按章节批量生成 → `AiQuizGenerator.generateExam()` → `PromptPackBuilder.forMode(studyMode).withExamTrack(examTrack).buildQuizPrompt()` → `ExamPrompts.EXAM_QUIZ_TEMPLATE`。当前不经过 REST Controller。

### 4.2 UNDERSTAND 模式 — 高区分度命题

**目标**：产出有区分度、能检验真正理解的测试题，不是刷题机器。

**系统人格**："严苛的标准化考试命题专家（如考研、CPA、AWS认证）"

**题型配额**（单次 6 题）：单选×3 + 多选×1 + 判断×1 + 填空×1。并行两批生成（3+3），合并写入。

**命题策略**：
- 题干设计：多使用"在X条件下，最合适的方案是""导致Y现象的根本原因是"等情境化题干
- "选错误的"题型专项规则：3 个选项必须是文档原文的正确陈述，1 个选项必须是对原文的故意改写（反转结论/替换条件/混淆关系/篡改数据），explanation 必须逐一标注依据
- 干扰项四类构造法：概念混淆、条件缺失、因果倒置、常识陷阱
- 难度分布：基础题（核心概念理解）+ 应用题（场景分析/对比辨析/因果推理/错误诊断）

**JSON 输出 schema**：
```json
{
  "deckTitle": "≤10字主题",
  "quizzes": [{
    "type": "SINGLE|MULTI|JUDGE|FILL_BLANK",
    "question": "...",
    "options": ["A. ...", "B. ...", "C. ...", "D. ..."],
    "correctAnswer": "A. ...",
    "explanation": "【正确原因】...【干扰项分析】B:... C:... D:...",
    "difficulty": "basic|application"
  }]
}
```

| 持久化字段 | 说明 |
|-----------|------|
| `quiz_type` | SINGLE / MULTI / JUDGE / FILL_BLANK |
| `difficulty` | basic→2, application→4 |
| `options` | JSON 数组 |
| `explanation` | 含【正确原因】【干扰项分析】结构化文本 |
| `exam_point` | 仅 EXAM 模式填充 |
| `cognitive_level` | 仅 EXAM 模式填充 |

### 4.3 EXAM 模式 — 赛道适配命题

**目标**：产出"像真题"的标准化训练材料——题干、选项、干扰项符合目标考试语感。

**系统人格**："中国考公/考研命题与教研专家"，核心标准：像真题、可核对、可覆盖、可提分。

**新增字段**（vs UNDERSTAND）：

| 字段 | 说明 | 取值 |
|------|------|------|
| `examPoint` | 对应考点短名 | 自由文本 |
| `cognitiveLevel` | Bloom 认知层级 | `remember` / `understand` / `apply` / `analyze` |
| `difficulty` | 5 级难度 | 1-5（1基础识记 3理解应用 5综合推理） |
| `coverage` | 考点覆盖追踪 | `[{concept, covered}]` |
| `sectionId` | 章节归属 | 用于章节覆盖率统计 |

**解析格式**（四段式，比 UNDERSTAND 更结构化）：
```
【考点】...
【依据】引用或改写文档关键句
【正确原因】...
【干扰项】A... B... C... D...
【记忆提示】一句话口诀或对比（可空）
```

**题型配额**：由 `ExamTrackRules.buildQuestionQuota(trackStr)` 按赛道动态分配（如公基偏重选择+判断，申论偏重简答+案例）。

**命题铁律**：每题只考一个考点；禁止超纲；干扰项四种构造法（概念混淆/条件偷换/范围扩大缩小/因果倒置）；禁止"以上都对/都错"；信息不足时跳过而非硬编。

**调用方**：`ChapterGenerateService` 按章节逐批生成，每批最多 8 题，循环至 `targetCount`。已有题目去重（跨批次传递 `existingQuestions`）。

### 4.4 测验双模式对比

| 维度 | UNDERSTAND | EXAM |
|------|-----------|------|
| 系统人格 | 标准化考试命题专家 | 考公/考研命题与教研专家 |
| 题型 | 单选/多选/判断/填空 | 同上，按赛道配额 |
| 难度标尺 | basic / application（2级） | 1-5（Bloom 认知层级） |
| 解析格式 | 正确原因 + 干扰项分析（2段） | 考点+依据+正确原因+干扰项+记忆提示（5段） |
| 提示词位置 | `AiQuizGenerator.callLLM()` 内联 | `ExamPrompts.EXAM_QUIZ_TEMPLATE` |
| 路由器 | — | `PromptPackBuilder.buildQuizPrompt()` |
| 生成入口 | `POST /quizzes/generate`（前端手动） | `ChapterGenerateService`（按章批量） |
| 赛道注入 | ❌ | ✅ `ExamTrackRules` 注入命题铁律+题型配额 |

## 5. 闪卡 (Flashcard) — 双模式设计

### 5.1 调用链路

```
前端 page.tsx (activeDocMode.studyMode/examTrack)
  → FlashcardView → api.ts generateFlashcards(...)  /  ChapterGenerateService（应试批量）
    → FlashcardController.generate()                 /  FlashcardService → AiFlashcardGenerator.generateExam()
      → AiFlashcardGenerator.generate()              /  generateExam(studyMode, examTrack)
        → callLLM() 内联系统模板（UNDERSTAND）          /  PromptPackBuilder.buildFlashcardPrompt()（EXAM）
```

### 5.2 UNDERSTAND 模式 — 深度理解导向

**目标**：产出促进深度理解的高信息密度闪卡，拒绝死记硬背。

**系统人格**："认知心理学专家和记忆大师"

**设计哲学**：
- **情境触发**：正面不直接问定义，而是给出情境/条件/症状/代码片段，让大脑在"解决问题"中回忆
- **原子化**：一张卡片只考一个核心知识点（Minimum Information Principle）
- **记忆锚点**：背面必须提供辅助记忆的"钩子"（类比、口诀、词根、图像描述）

**卡片类型矩阵**：

| 类型 | 正面 | 背面 |
|------|------|------|
| 概念辨析卡 | 给出易混淆场景 | 区分核心差异 |
| 机制推导卡 | 给出初始状态和条件 | 给出推导过程和最终结果 |
| 填空/代码卡 | 给出缺失关键部分的代码或公式 | 补全并解释原因 |
| 反向应用卡 | 给出结果或现象 | 反推原因或底层机制 |

**质量红线**：
- ❌ 禁止"X的定义是什么？"
- ❌ 禁止"X有哪些特点？"（超过3点必须拆分或改填空）
- ❌ 禁止答案超过 100 字
- ❌ 禁止元数据问题（章节归属、页码等）

**JSON 输出 schema**：
```json
{
  "deckTitle": "≤10字主题",
  "cards": [{
    "question": "【情境/问题/代码片段】",
    "answer": "【核心答案+记忆锚点】"
  }]
}
```

并行两批生成（3+2），合并写入 `flashcards` 表。

### 5.3 EXAM 模式 — 背诵导向

**目标**：产出能直接用于刷题与背诵的标准化闪卡。

**系统人格**："备考记忆教练"

**卡片政策（与 UNDERSTAND 关键差异）**：

| 维度 | UNDERSTAND | EXAM |
|------|-----------|------|
| 正面设计 | 情境触发（不给问题，给场景） | 可以是术语、填空、对比提问、情境判断 |
| 背面风格 | 核心答案 + 记忆锚点 | **可背诵短句**为主（公基/政治）；≤120字 |
| 记忆钩子 | 隐式（背面自然包含） | 显式 `memoryHook` 字段（口诀/对比） |
| 质量观 | 拒绝死记硬背 | **允许并鼓励**定义卡、口诀卡 |

**cardType 枚举**（EXAM 独有）：

| cardType | 说明 | 正面示例 |
|----------|------|---------|
| `DEFINITION` | 定义卡 | "行政处罚" |
| `COMPARISON` | 对比卡 | "行政许可 vs 行政强制 核心差异" |
| `CLOZE` | 填空卡 | "行政诉讼法第____条规定……" |
| `MNEMONIC` | 口诀卡 | "'一事不再罚'的记忆口诀" |
| `PITFALL` | 易错点卡 | "行政复议前置，哪类案件容易漏？" |
| `APPLICATION` | 应用卡 | "某市城管扣押摊贩工具，属于哪种行政行为？" |

**JSON 输出 schema**（EXAM）：
```json
{
  "deckTitle": "...",
  "sectionId": "...",
  "coverage": [{"concept": "...", "covered": true}],
  "cards": [{
    "question": "...",
    "answer": "...",
    "cardType": "DEFINITION",
    "examPoint": "...",
    "memoryHook": "可选口诀"
  }]
}
```

**新增字段**（vs UNDERSTAND）：

| 字段 | 说明 |
|------|------|
| `cardType` | DEFINITION / COMPARISON / CLOZE / MNEMONIC / PITFALL / APPLICATION |
| `examPoint` | 对应考点短名 |
| `memoryHook` | 显式记忆口诀（可空） |
| `sectionId` | 章节归属 |

**调用方**：同测验，`ChapterGenerateService` 按章节批生成，每批 10 张，循环至 `targetCount`。

## 6. 笔记 (Study Note) — 双模式设计

### 6.1 调用链路

```
前端 page.tsx (activeDocMode.studyMode/examTrack)
  → StudyNoteView (props: studyMode, examTrack)
    → api.ts generateStudyNoteStream({studyMode, examTrack, ...})
      → POST /notes/stream（body 含 studyMode, examTrack）
        → StudyNoteController.stream(studyMode, examTrack)
          → AiNoteGenerator.generateStream(studyMode, examTrack)
            → buildNoteMessages(studyMode, examTrack)
              → UNDERSTAND: 内联费曼式模板
              → EXAM: PromptPackBuilder.buildNotePrompt() → ExamPrompts.EXAM_NOTE_TEMPLATE
```

非流式 `/notes/generate` 同样透传。

### 6.2 UNDERSTAND 模式 — 费曼式深度学习笔记

**目标**：产出高信息密度、具备深度理解的 Markdown 学习笔记，帮用户"真正搞懂"。

**系统人格**："顶尖的学术导师和认知科学家"

**核心工作流**（LLM 隐式思考）：
1. 分析文本特征：判断当前内容属于「概念解析型」「流程机制型」「对比辨析型」「推导证明型」
2. 选择输出策略：根据知识类型动态调整各模块篇幅和侧重点
3. 不适用时替换而非编造：如纯理论推导无"典型应用场景"，替换为"理论延伸"或"前置知识依赖"

**输出结构**（Markdown，6 大模块）：

| 模块 | 说明 |
|------|------|
| `# 动态标题` | ≤15字，含最具辨识度关键词，禁止"笔记""总结""概述"等无信息词 |
| `## 核心摘要与知识锚点` | 费曼一句话总结 + 前置依赖 + 后续延伸 |
| `## 底层逻辑与核心机制` | 概念本质 + 运作机制/推导 + 条件与边界（灵魂模块，拒绝罗列定义） |
| `## 知识可视化` | 优先 Mermaid 图表（graph/stateDiagram/sequenceDiagram/classDiagram）；不适配时用 `chart-timeline`/`chart-concept`/`chart-compare`/`chart-tree` 占位符 |
| `## 深度辨析与避坑指南` | 概念对比表 / 常见误区 / 方案选型对比（选 1-2 个最合适维度） |
| `## 场景映射与实战应用` | 典型应用场景 + 实战案例/代码片段（逐行解析）；纯理论可替换为"经典例题解析" |
| `## 费曼自测清单` | 3-5 个启发式问题，检验是否真正理解（不附答案） |

**输出格式**：纯 Markdown 文本（不是 JSON），由 `AiNoteGenerator.cleanMarkdown()` 剥离 LLM 外层包裹的代码块后直接存储到 `study_notes` 表的 `content` 字段。

**学科指引**：`buildNoteSubjectGuide(subjectType)` 按学科提供额外写作指引（如 ALGORITHM 强调复杂度分析+伪代码，MATH 强调推导步骤+几何直觉）。

### 6.3 EXAM 模式 — 考点速记页

**目标**：产出可直接背诵、考前速览的「考点速记页」。

**系统人格**："教研编辑"

**输出结构**（Markdown，5 模块，比 UNDERSTAND 精简）：

| 模块 | 说明 |
|------|------|
| `# {章节名} · 考点速记` | 标题含章节名 |
| `## 本章必背清单` | 条目化，可直接背诵 |
| `## 高频对比表` | Markdown 表格呈现易混淆概念 |
| `## 易错点 3-5 条` | 常见陷阱 |
| `## 预测题型` | 本考点在考试中怎么出 |
| `## 10 分钟自测` | 3 问，不给答案 |

**与 UNDERSTAND 的关键差异**：

| 维度 | UNDERSTAND | EXAM |
|------|-----------|------|
| 定位 | 深度学习笔记（费曼式） | 考前速记页 |
| 篇幅 | 长（6 模块含 Mermaid + 费曼自测） | 短（5 模块，条目化） |
| Mermaid | 优先使用，支持 4 类图表 | 禁止过多（可选 0-1 个） |
| 论述风格 | 费曼式通俗解释 + 推导 | 可背诵短句 + 表格化对比 |
| 自测 | 费曼式启发问题（无答案） | 数量精确（3 问） |
| 提示词 | `AiNoteGenerator` 内联 | `ExamPrompts.EXAM_NOTE_TEMPLATE` |
| 提示词位置 | Generator 内联 | PromptPackBuilder → ExamPrompts |
| Controller 透传 | ✅ | ✅ |

## 7. 闪卡/测验/笔记共通对照

| 维度 | UNDERSTAND 共性 | EXAM 共性 |
|------|----------------|----------|
| 系统人格定位 | 教育专家 / 认知科学家 | 考公/考研命题与教研专家 |
| 核心目标 | 深度理解 | 应试提分 |
| 输出风格 | 解释性、情境化 | 可背诵、条目化、像真题 |
| 提示词位置 | 分散在各 Generator 内联 | 统一在 `ExamPrompts.java` |
| 路由方式 | Generator 直接调用 | `PromptPackBuilder` 路由 → ExamPrompts |
| 赛道注入 | ❌ | ✅ `ExamTrackRules`（命题铁律+题型配额+难度标尺） |
| 章节覆盖追踪 | ❌ | ✅ `sectionId` + `coverage` 数组 |
| 去重机制 | `existingQuestions` 注入 | `existingQuestions` 跨批次传递 |

## 8. 共通规则

- 严格基于文档内容，禁止编造文档外信息。
- 简体中文输出。
- JSON 输出仅输出 JSON，无引导语/结束语。
- `heading` 必须与 markmap 节点标题一致（忽略首尾空格与标点），否则前端面板匹配失败。
- 学科结构指引 `buildMindMapSubjectGuide`（ALGORITHM/MATH/PROGRAMMING/THEORY）两种模式共用。

## 9. 待办

- [ ] **学习日志(FlowNote) 模式分支**：`AiFlowNoteGenerator` 当前为通用「学习日志整理助手」，无 `studyMode` 透传。应试模式下应产出「错题归因日志 / 考点掌握度日志」，与理解模式的「学习洞察日志」区分。优先级 P2。
- [ ] 旧版思维导图数据迁移：历史 `nodeData` 仅有 `technique/code/mistake/examRef`，面板已兼容显示；重新生成后自动获得模式字段。
- [ ] `getOrGenerate`（兼容 GET `/mindmap`）当前默认 UNDERSTAND；如需按文档持久化模式生成，需读取 `StudyProfile`。
