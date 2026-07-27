# EduMerge AI 提示词规范（双学习模式）

> 单一规范源。记录 **理解模式(UNDERSTAND)** 与 **应试模式(EXAM)** 下各 AI 产物的提示词设计、nodeData schema 差异与调用链路。
> 创建：2026-07-27。状态：思维导图已落地双模式；测验/闪卡/笔记已有模式分支；学习日志待统一。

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
| 测验 | `AiQuizGenerator` 内联 systemTemplate（"严苛命题专家"） | `ExamPrompts.EXAM_QUIZ_TEMPLATE`（经 `PromptPackBuilder` 路由） | ✅ |
| 闪卡 | `AiFlashcardGenerator` 内联（"认知心理学专家"） | `ExamPrompts.EXAM_FLASHCARD_TEMPLATE` | ✅ |
| 笔记(StudyNote) | Generator 内联（费曼式） | `ExamPrompts.EXAM_NOTE_TEMPLATE`（考点速记页） | ✅ |
| 学习日志(FlowNote) | `AiFlowNoteGenerator` 内联（"学习日志整理助手"） | 同 UNDERSTAND | ❌ 待统一（见 §6） |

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

## 4. 测验 / 闪卡 / 笔记（已有模式分支，摘要）

- **EXAM** 模板统一在 `ExamPrompts.java`：`EXAM_QUIZ_TEMPLATE`（含 `examPoint/cognitiveLevel`、题型配额、解析四段式）、`EXAM_FLASHCARD_TEMPLATE`（`cardType=DEFINITION|COMPARISON|CLOZE|MNEMONIC|PITFALL|APPLICATION`）、`EXAM_NOTE_TEMPLATE`（考点速记页：必背清单/对比表/易错点/预测题型/自测）。
- **UNDERSTAND** 提示词内联在各 Generator（`AiQuizGenerator` / `AiFlashcardGenerator` / 笔记 Generator），定位为通用学习辅助。
- 赛道策略：`ExamTrackRules.java` 按 `ExamTrack` 注入命题铁律与题型配额。

## 5. 共通规则

- 严格基于文档内容，禁止编造文档外信息。
- 简体中文输出。
- JSON 输出仅输出 JSON，无引导语/结束语。
- `heading` 必须与 markmap 节点标题一致（忽略首尾空格与标点），否则前端面板匹配失败。
- 学科结构指引 `buildMindMapSubjectGuide`（ALGORITHM/MATH/PROGRAMMING/THEORY）两种模式共用。

## 6. 待办

- [ ] **学习日志(FlowNote) 模式分支**：`AiFlowNoteGenerator` 当前为通用「学习日志整理助手」，无 `studyMode` 透传。应试模式下应产出「错题归因日志 / 考点掌握度日志」，与理解模式的「学习洞察日志」区分。优先级 P2。
- [ ] 旧版思维导图数据迁移：历史 `nodeData` 仅有 `technique/code/mistake/examRef`，面板已兼容显示；重新生成后自动获得模式字段。
- [ ] `getOrGenerate`（兼容 GET `/mindmap`）当前默认 UNDERSTAND；如需按文档持久化模式生成，需读取 `StudyProfile`。
