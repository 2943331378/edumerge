# EduMerge AI 对话功能 · 前沿优化方案

> **文档版本**: v1.0  
> **日期**: 2026-07-22  
> **视角**: 高级开发工程师 / 产品技术一体  
> **对标**: [HKUDS/DeepTutor](https://github.com/HKUDS/DeepTutor)（Lifelong Personalized Tutoring）  
> **关联**: `docs/Agent_Architecture_Proposal.md`（已有 ReAct 草案，本文在其上收敛为可落地路径）  
> **状态**: Phase 0 设计产物完成（待评审）· Phase 1 未开始（2026-07-22 代码核查，详见 §13 进度快照）

---

## 目录

1. [执行摘要](#1-执行摘要)
2. [现状诊断：为什么「一般」且不想用](#2-现状诊断为什么一般且不想用)
3. [DeepTutor 对标：他们真正赢在哪](#3-deeptutor-对标他们真正赢在哪)
4. [核心判断：要不要改成 Agent？](#4-核心判断要不要改成-agent)
5. [目标形态：Learning Tutor Runtime](#5-目标形态learning-tutor-runtime)
6. [架构设计](#6-架构设计)
7. [产品与交互重构](#7-产品与交互重构)
8. [RAG / 推理质量升级](#8-rag--推理质量升级)
9. [记忆与个性化](#9-记忆与个性化)
10. [工具与能力系统](#10-工具与能力系统)
11. [UI / 视觉与动效规范](#11-ui--视觉与动效规范)
12. [API 与数据模型改造](#12-api-与数据模型改造)
13. [分阶段落地路线](#13-分阶段落地路线)
14. [详细优化清单（按模块）](#14-详细优化清单按模块)
15. [验收标准与风险](#15-验收标准与风险)

---

## 1. 执行摘要

### 1.1 一句话结论

> 当前对话不是「模型不够聪明」，而是 **产品形态停留在 2023 年通用 RAG Chat 抽屉**：  
> 被动问答、无过程可见性、无教学意图、无跨能力编排、UI 信息密度低。  
> 用户感知 =「侧边栏里的 ChatGPT 阉割版」。

DeepTutor 之所以让人想用，核心不是某个 Prompt，而是：

1. **Chat 是学习工作台的中枢**，不是附属抽屉  
2. **单一 Agent Loop** 驱动问答 / 解题 / 出题 / 研究 / 可视化  
3. **工具调用过程可观察**（Activity / 思考轨迹）  
4. **上下文可组合**（知识库、章节、笔记本、薄弱点、人格）  
5. **记忆可检查**（L1/L2/L3，不是黑盒）

### 1.2 推荐战略（给决策者）

| 选项 | 评价 | 建议 |
|------|------|------|
| A. 继续堆 Prompt / 美化气泡 | 你已验证效果有限 | ❌ 停做 |
| B. 全盘 fork DeepTutor 架构 | 与 Java/Spring 栈、现有 6 步学习路径冲突巨大 | ❌ 不现实 |
| C. **Tutor Runtime：双速路径 + 教学 Agent Loop** | 保留现有 RAG 快路径，复杂意图走工具循环；对话升级为「学习中枢」 | ✅ **采用** |
| D. 多 Agent 大团队（Planner/Critic/Teacher…） | 延迟/成本/调试灾难，教育场景 ROI 低 | ⚠️ Phase 3 再议 |

**关于「改造成 Agent」**：想法方向正确，但 **不要把所有消息都变成 Agent**。  
正确形态是：

```
简单追问 / 定义解释  → Fast RAG（<3s，现有增强）
教学任务 / 多步意图  → Tutor Agent Loop（可观察工具调用）
```

这与 DeepTutor「single agent loop + capability switch」同构，但规模按 EduMerge 裁剪。

### 1.3 成功标准（3 个月后）

| 指标 | 现状（估） | 目标 |
|------|-----------|------|
| 有文档用户周对话次数 | 低 | ≥ 3 次/活跃用户 |
| 首条消息到「有用回答」 | 空状态弱 | < 10s 完成有引用回答 |
| 对话→其他能力转化（生成卡/题/笔记） | 几乎无 | ≥ 15% 会话触发工具 |
| 用户主观「想继续问」 | 低 | 内测 ≥ 4/5 |
| 致命幻觉投诉 | 偶发 | 可溯源 + 拒答率可见 |

---

## 2. 现状诊断：为什么「一般」且不想用

### 2.1 现有能力盘点（客观）

| 层 | 已有能力 | 评价 |
|----|----------|------|
| 检索 | 查询改写、多查询、相关性过滤、阈值回退 | **中上**，工程不差 |
| 生成 | SSE 流式、会话记忆、熔断 | **中** |
| 上下文 | `activityType` + `contextHint` | **有苗头，未产品化** |
| 前端 | 多会话、重命名、来源折叠、反馈、存 FlowNote、建议问题 | **功能清单完整，体验平庸** |
| Agent | `AgentOrchestrator` 仅 DIAGNOSE 骨架；`Agent_Architecture_Proposal` 未落地 | **几乎未用** |
| 人格/教学 | System Prompt 8 条通用规则 | **过薄** |

关键代码：

- 后端：`AiRagService`、`LearningChatController`、`agent/*`（半成品）
- 前端：`ChatDrawer`（侧栏抽屉）、`ChatRoom`、`MessageBubble`、`ChatInput`

### 2.2 十大致命短板

#### S1. 产品位次错误：对话是「抽屉」，不是「中枢」

- 入口：`Ctrl+/` 打开右侧/底部抽屉  
- 心理模型：临时工具，用完关掉  
- DeepTutor：Chat 是默认工作台，能力从对话发射  

**结果**：用户不会形成「有问题就打开 EduMerge 对话」的习惯。

#### S2. 交互是「搜索引擎式一问一答」，不是「导师式对话」

System Prompt 本质是：

> 基于参考文档回答 + 标注段落 + 中文 + 别编造

缺少：

- 苏格拉底追问 / 先测后讲  
- 诊断用户水平  
- 分步讲解（Worked example）  
- 主动给下一步（刷 3 题 / 背 5 卡）  
- 教学模式切换（精讲 / 速答 / 应试）

#### S3. 过程不可见 → 信任感与「智能感」双低

用户只看到：

```
AI 正在思考...
（骨架屏）
然后突然吐字
```

看不到：

- 检索了哪些段落  
- 是否改写了查询  
- 是否调用了工具  
- 置信度如何  

前沿产品（Cursor / Perplexity / DeepTutor）都把 **Activity 轨迹** 做成产品本身。

#### S4. 上下文「传了但没用透」

已有 `contextHint`（步骤上下文）与 `activityType`，但：

- 未注入用户画像（薄弱点、到期卡、考试 track）  
- 未绑定当前大纲章节  
- 未引用当前笔记/错题  
- 建议问题仅从引号抽主题，浅层  

#### S5. 零工具编排能力

用户说「帮我根据刚才讲的出 5 道题」时，系统 **不会** 调 `AiQuizGenerator`，只会再 RAG 一段文字假装出题。  
对话与闪卡/测验/笔记 **数据孤岛**。

#### S6. 空状态与首次体验弱

- 空状态 = 几个建议问题 + 图标  
- 无「今日任务入口」「本章你可能卡在…」「继续上次话题」  
- 无附件、无引用章节、无 @ 提及  

#### S7. 回答形态单一

永远是 Markdown 长文气泡。缺：

- 分步卡片（Step 1/2/3）  
- 对比表组件  
- 随堂小测（嵌入式 MCQ）  
- 可点击的引用跳转原文  
- 结构化 Follow-ups  

#### S8. 记忆只有「聊天记录」

- `ChatMemory` = 最近若干轮原文  
- 无用户长期偏好、掌握度、误解模型  
- FlowNote 自动提取每 5 轮，但 **不回灌对话**  

#### S9. 视觉「正确但无欲望」

对照 DESIGN.md 的赤陶/米白品牌：

- 气泡偏通用 shadcn Chat  
- 会话条是挤在一起的小标签  
- 输入框只有 Send  
- 无品牌导师人格、无状态氛围、无「学习感」排版  
- 移动端 60vh 半屏更像临时面板  

#### S10. 性能体感差（「慢且空」）

单次问答可能串行：

```
查询改写 LLM → 多路 embedding → 相关性过滤 LLM → 主回答 LLM
```

最坏 2–3 次 LLM 前置 + 一次流式。用户等待期只有 Skeleton，**感知延迟被放大**。

### 2.3 「多次让 AI 优化没效果」的原因

| 你做过的优化类型 | 为何无效 |
|------------------|----------|
| 改 System Prompt 措辞 | 不改变产品形态与信息架构 |
| 加一点 UI 样式 | 不改变「为什么打开对话」 |
| 加建议问题 | 仍是同一套 RAG 管道 |
| 局部 Agent 骨架 | 未接到对话主路径，用户感知为零 |

**结论**：需要的是 **Runtime + UX + 教学策略** 一体改造，不是第 N 次 Prompt 微调。

---

## 3. DeepTutor 对标：他们真正赢在哪

> 基于 DeepTutor 公开 README / 架构描述（v1.4–v1.5 系列）。不建议照搬其 Python 全栈。

### 3.1 能力对照表

| 维度 | DeepTutor | EduMerge 现状 | 差距等级 |
|------|-----------|---------------|----------|
| 运行时 | 单一 Agent Loop + Tools + Capabilities | 线性 RAG | 🔴 结构性 |
| 对话入口 | 主工作台 | 侧栏抽屉 | 🔴 |
| 工具可见 | Activity 面板、tool rounds | 无 | 🔴 |
| 知识引擎 | LlamaIndex / PageIndex / GraphRAG / LightRAG | 单路 Milvus 向量 | 🟡 |
| 记忆 | L1 轨迹 / L2 事实 / L3 综合，可检查 | 会话历史 + 弱 FlowNote | 🔴 |
| 教学模式 | Guided Learning / Mastery Path / Quiz 同引擎 | 6 步独立功能 | 🔴 |
| 上下文挂载 | KB、附件、笔记本、题库、@Agent | doc + activityHint | 🟡 |
| 人格 | Partners / Soul / Persona | 无 | 🟡 |
| 研究/解题 | Deep Research / Solve | 无 | 🟢 可后置 |
| 可视化 | Visualize / Manim | 笔记 Mermaid 有限 | 🟢 |
| 工程栈 | Python + Next | Java + Next | — 不必对齐 |

### 3.2 可借鉴的「原则」而非「代码」

1. **一个 Loop，多种目标**：切换的是 capability（答疑/出题/解题），不是换引擎。  
2. **过程即产品**：思考轮次、工具结果要展示。  
3. **上下文是一等公民**：composer 上 sticky 选择（文档/章节/模式）。  
4. **记忆可审计**：个性化要能解释「为什么记得你」。  
5. **ask_user**：不确定时结构化追问，而不是瞎答。  

### 3.3 不可照搬的部分

| DeepTutor 特性 | 不照搬原因 |
|----------------|------------|
| Partners + 15 个 IM 通道 | 偏离考公考研主航道 |
| 社区 Skills / EduHub | 运营成本高，后期再说 |
| 多 RAG 引擎并列 | 运维复杂度爆炸；先把单引擎做深 |
| 全 Python agent runtime | 与现有 Spring/LangChain4j 资产冲突 |
| 完整 Living Book 编译器 | 你们已有笔记/导图/大纲，应「接入」而非重做 |

---

## 4. 核心判断：要不要改成 Agent？

### 4.1 Agent 解决什么、不解决什么

| 用户痛点 | Agent 能否解决 |
|----------|----------------|
| 一句话生成笔记+卡+题 | ✅ 工具编排 |
| 「我错题很多，帮我针对练」 | ✅ 读薄弱点 + 生成 |
| 「贝叶斯怎么理解」 | ❌ 不需要 Agent，Fast RAG 更好 |
| 界面不好看 | ❌ 纯前端问题 |
| 回答无聊没教学感 | ⚠️ 半：靠 Tutor Policy + 模式，不靠多工具 |

### 4.2 推荐：双速 Tutor Runtime（不是「全 Agent 化」）

```
                    ┌─────────────────────┐
  用户消息 ────────►│  Intent + Context    │
                    │  Assembler           │
                    └──────────┬──────────┘
                               │
              ┌────────────────┼────────────────┐
              ▼                                 ▼
     ┌─────────────────┐              ┌─────────────────────┐
     │  FAST PATH      │              │  TUTOR AGENT PATH   │
     │  (默认 70%+)    │              │  (复杂 20–30%)      │
     │                 │              │                     │
     │  增强 RAG       │              │  ReAct / Tool Loop  │
     │  + 教学策略包   │              │  + 可观察事件流     │
     │  + 结构化输出   │              │  + 可中断/可确认    │
     └────────┬────────┘              └──────────┬──────────┘
              │                                  │
              └────────────────┬─────────────────┘
                               ▼
                    SSE: token | activity | card | sources | done
```

**路由规则（可解释、可测）**：

| 信号 | 路径 |
|------|------|
| 短问、是什么/为什么、指代当前步骤 | FAST |
| 含「生成/出题/做套卷/帮我准备/规划复习」 | AGENT |
| 含「针对错题/薄弱/到期复习」 | AGENT |
| 多文档对比、长材料综述 | AGENT（多步检索） |
| 路由失败 | FAST（降级） |

这与已有 `Agent_Architecture_Proposal` 的 IntentRouter **一致**，本文将其 **接到主对话 SSE**，并补齐 UX 与教学层。

### 4.3 成熟度阶梯（避免一步登天）

| 阶段 | 形态 | 用户感知 |
|------|------|----------|
| L0 现状 | 线性 RAG | 普通聊天 |
| L1 | Fast RAG + 教学策略 + 过程条 + 主舞台 UI | 「像个老师」 |
| L2 | + 工具调用（生成卡/题/笔记）+ Activity | 「能办事的老师」 |
| L3 | + 长期记忆 + 掌握度驱动主动建议 | 「记得我的老师」 |
| L4 | + 多能力（解题工作区/研究） | DeepTutor 级工作台 |

**建议 8 周内打到 L2，12 周摸到 L3。** L4 按需。

---

## 5. 目标形态：Learning Tutor Runtime

### 5.1 产品定义

**EduMerge Tutor** = 绑定「当前学习文档 + 学习进度」的 AI 导师工作台。

它不是通用 ChatGPT，而是：

> 知道你在学哪本讲义、哪一章、哪题错了；  
> 能讲清楚、能追问、能出题、能把你送去刷卡；  
> 每句话尽量可追溯到原文。

### 5.2 五种对话模式（Capability）

| 模式 ID | 名称 | 用户心智 | 后端策略 |
|---------|------|----------|----------|
| `EXPLAIN` | 精讲 | 讲透这个点 | Fast RAG + 费曼/类比结构 |
| `SOCRATIC` | 启发 | 别直接给答案 | 反问 → 提示 → 再讲 |
| `EXAM` | 应试 | 考点/答题模板 | 结合 exam_track 与踩点结构 |
| `DRILL` | 陪练 | 出题→判→讲 | Agent：出题工具 + 判分 |
| `PLAN` | 规划 | 今天学什么 | Agent：读薄弱/到期/大纲 |

默认：`EXPLAIN`；考公文档可默认 `EXAM`。

### 5.3 单轮输出「多部件」而非纯文本

每条 Assistant 消息可包含：

```ts
type TutorMessage = {
  role: "assistant"
  // 流式正文
  content: string
  // 结构化扩展
  parts?: Array<
    | { type: "text"; text: string }
    | { type: "citation"; chunkIndex: number; quote: string; score: number }
    | { type: "steps"; steps: { title: string; body: string }[] }
    | { type: "quiz_card"; quizId?: number; question: string; options: string[]; answer?: string }
    | { type: "action"; label: string; action: "open_quiz" | "open_cards" | "goto_section"; payload: object }
    | { type: "followups"; items: string[] }
    | { type: "activity"; kind: "retrieve" | "tool" | "think"; title: string; detail?: string; status: "running" | "done" | "error" }
  >
  sources?: SourceRef[]
  mode?: string
  confidence?: "high" | "medium" | "low"
}
```

前端按 parts 渲染 → **从「聊天」变成「学习组件流」**。

---

## 6. 架构设计

### 6.1 逻辑架构

```
┌──────────────────────────────────────────────────────────────┐
│ Frontend: TutorWorkspace（替代/升级 ChatDrawer）              │
│  - Composer（模式/章节/附件芯片）                              │
│  - MessageStream（parts 渲染）                                │
│  - ActivityRail（检索/工具轨迹）                               │
│  - ContextPanel（文档大纲、薄弱点、到期卡摘要）                 │
└────────────────────────────┬─────────────────────────────────┘
                             │ SSE /chat/v2/stream
┌────────────────────────────▼─────────────────────────────────┐
│ LearningChatController V2                                    │
│  Auth · RateLimit · Cancel · SSE fanout                      │
└────────────────────────────┬─────────────────────────────────┘
                             │
┌────────────────────────────▼─────────────────────────────────┐
│ TutorRuntime                                                 │
│  ├─ ContextAssembler   文档/章节/进度/记忆/考试档案           │
│  ├─ IntentRouter       FAST | AGENT | CLARIFY                │
│  ├─ FastTutorPath      增强 RAG + PedagogyPolicy             │
│  ├─ TutorAgentLoop     Tool calling / ReAct（LangChain4j）   │
│  ├─ PedagogyPolicy     模式模板、追问策略、输出 schema        │
│  ├─ CitationBinder     段落绑定、置信度                       │
│  └─ EventBus → SSE     activity / token / part / done        │
└───────┬───────────────────────────────┬──────────────────────┘
        │                               │
        ▼                               ▼
  AiRagService(增强)              ToolRegistry
  Milvus / MySQL chunks           note/card/quiz/mindmap
                                  weakness/due/outline/section
```

### 6.2 与现有代码映射

| 新组件 | 基于 |
|--------|------|
| `TutorRuntime` | 新建，编排入口 |
| `FastTutorPath` | 重构 `AiRagService.chatStream` |
| `TutorAgentLoop` | 落地并重写 `AgentOrchestrator`（接对话，而非仅 diagnose） |
| `ToolRegistry` | `Agent_Architecture_Proposal` 工具表 + 章节生成服务 |
| `ContextAssembler` | 新建：聚合 Document/Outline/Stats/FlowNote/ExamProfile |
| `PedagogyPolicy` | 新建：Prompt 包（对齐 EXAM-MODE 文档） |
| `TutorWorkspace` UI | 升级 `ChatDrawer/ChatRoom/MessageBubble` |

### 6.3 事件流（SSE 协议 v2）

兼容旧客户端可保留 `/chat/stream`；新前端用 `/chat/v2/stream`：

```text
event: activity
data: {"id":"a1","kind":"retrieve","title":"检索文档片段","status":"running"}

event: activity
data: {"id":"a1","status":"done","detail":"命中 4 段 · 最高相关 0.86"}

event: token
data: {"text":"贝叶斯定理的核心是..."}

event: part
data: {"type":"citation","chunkIndex":12,"quote":"...","score":0.86}

event: part
data: {"type":"followups","items":["能举个行测资料分析的例子吗？","和全概率公式有什么区别？"]}

event: part
data: {"type":"action","label":"针对这个考点生成 5 道题","action":"generate_quiz","payload":{...}}

event: sources
data: {"sources":[...]}

event: done
data: {"messageId":123,"mode":"EXPLAIN","path":"FAST","latencyMs":1840}
```

**铁律**（继承现有）：单线程写 `SseEmitter`；`[DONE]` 后延迟 complete。

### 6.4 Agent Loop 规格（L2）

```
maxIterations: 6
maxWallTimeMs: 120_000
tools: 白名单（见第 10 章）
onToolStart/onToolEnd → activity 事件
危险/长耗时工具（生成笔记/整章题）→ 需用户确认 part（confirm_action）
Final: 自然语言总结 + action cards
```

**不要**用纯文本 `Thought:/Action:` 解析当主路径；优先 **原生 function calling**（LangChain4j `AiServices` / tool specs）。文本 ReAct 仅作 fallback。

### 6.5 澄清轮（ask_user）

当意图模糊（「帮我弄一下复习」无文档/无章节）：

```json
{
  "type": "clarify",
  "question": "你想先从哪一块开始？",
  "options": [
    {"id": "weak", "label": "从我的薄弱点开始"},
    {"id": "chapter", "label": "按大纲第 3 章"},
    {"id": "due", "label": "先复习到期闪卡"}
  ]
}
```

前端渲染为可选芯片，点击即作为下一轮 user message 的结构化 payload。

---

## 7. 产品与交互重构

### 7.1 信息架构：从抽屉到「可钉住的导师台」

| 断点 | 布局 |
|------|------|
| 桌面 ≥1280 | 可选 **右侧固定 Tutor 栏 400px**（可折叠），不再每次 modal 遮罩 |
| 桌面学习主区 | 主内容 + Tutor 分栏，对话与材料同屏 |
| 平板 | 可 dual / 可 overlay |
| 手机 | 全屏 Tutor 页 `/tutor`（类似 dashboard），不是 60vh 半屏凑合 |

**保留**快捷键 `Ctrl+/`，但打开的是「工作台」不是「临时气泡层」。

### 7.2 Composer（输入区）重做 —— 欲望来自这里

现 `ChatInput` 只有 textarea + 发送。目标：

```
┌─────────────────────────────────────────────────────┐
│  [精讲▾] [第3章 条件概率 ▾] [应试]          上下文芯片 │
│  ┌───────────────────────────────────────────────┐  │
│  │ 问问导师，或输入 /出题  /规划  /讲这题 ...      │  │
│  └───────────────────────────────────────────────┘  │
│  +  引用大纲  引用错题  上传图片(可选)     ⏎ 发送    │
└─────────────────────────────────────────────────────┘
```

能力：

1. **模式切换**（EXPLAIN/SOCRATIC/EXAM/DRILL/PLAN）  
2. **章节绑定**（来自 outline sections）  
3. **斜杠命令**：`/出题` `/闪卡` `/规划` `/对比 A B`  
4. **引用 chips**：选中笔记句、错题、大纲节点插入为 context block  
5. **停止 / 重新生成 / 编辑重发**  

### 7.3 空状态：第一次就要有用

三层内容：

1. **情境摘要卡**  
   - 文档名 · 学科/考试 track · 今日到期卡 N · 薄弱点 Top3  
2. **推荐开场（动态）**  
   - 「用大白话讲清本章最难的 1 个点」  
   - 「根据我的错题，出 5 道变式」  
   - 「我只有 25 分钟，怎么安排」  
3. **继续上次**  
   - 恢复上一会话最后主题一句话  

### 7.4 消息区体验

| 元素 | 规格 |
|------|------|
| 用户消息 | 右对齐轻气泡，赤陶浅底 |
| 导师消息 | 左对齐无厚重气泡，用排版层级；品牌小标识 |
| 流式 | 光标闪烁 + 首 token 前展示 activity |
| 引用 | 正文内联 `[1]` 点击高亮来源；底栏来源可「在原文定位」 |
| Follow-ups | 消息下方 2–4 个芯片，一键续问 |
| Action cards | 「生成 5 道题」「加入今日任务」主按钮 |
| 嵌入小测 | DRILL 模式：选项可点，本地或服务端判分后再展开解析 |

### 7.5 Activity Rail（智能感核心）

桌面右侧或消息上方折叠条：

```
✓ 改写查询 · 280ms
✓ 检索 4 片段 · 最高 0.86
· 调用 generate_quiz · 进行中...
```

移动端：首 token 前用「步骤条」压缩展示，完成后可展开。

### 7.6 与 6 步学习路径的关系

对话不应再是第 7 个孤立功能，而应：

| 用户在… | 导师默认上下文 |
|---------|----------------|
| 大纲 | 当前章节 + 学习目标 |
| 笔记 | 当前标题/选区 |
| 导图 | 焦点节点名 |
| 闪卡 | 当前卡片 Q/A |
| 测验/错题 | 题干 + 错因 |
| 个人中心 | 今日任务 + 薄弱 |

**双向跳转**：导师 Action → 打开对应 Step；Step 内「问导师」→ 带 context 打开 Tutor。

---

## 8. RAG / 推理质量升级

### 8.1 延迟优化（先让「快」）

| 问题 | 优化 |
|------|------|
| 改写+过滤两次 LLM | 简单问题跳过过滤；改写与主模型可配置关闭 |
| 串行等待 | activity 立即推送；检索与「打字占位」并行感知 |
| 无缓存 | 同 doc+同 query hash 短 TTL 缓存检索结果（Redis） |
| 过重 multi-query | 默认 1 主查询；仅 AGENT/长问启用 multi |

**目标**：FAST 路径 p50 < 2.5s 首 token（视模型而定）。

### 8.2 检索质量

| 升级 | 说明 |
|------|------|
| 章节约束检索 | composer 选中章节时 filter `chunk_index ∈ [start,end]` |
| Hybrid（P2） | 向量 + 关键词（MySQL FULLTEXT / BM25）融合 |
| Parent-child chunk | 检索小块，返回答案时扩展邻接块 |
| 大纲路由 | 先匹配 section title，再在 section 内检索 |
| 拒答可操作 | 无命中时给「扩大到全书 / 换说法 / 去生成笔记」行动 |

### 8.3 教学策略包（PedagogyPolicy）

替换单薄 system prompt，按 mode 装载：

**EXPLAIN 结构强制**：

```text
1. 一句话结论
2. 直觉类比（可选）
3. 严谨说明（挂钩原文）
4. 易混点
5. 微型检查（1 个问题，先不给答案）
6. 引用 [n]
```

**SOCRATIC**：

```text
最多先问 1–2 个引导问题；用户答后才展开完整讲解。
禁止首轮倾倒长文。
```

**EXAM**（对齐考公/考研文档）：

```text
【考点】【答题要点/踩点】【易错干扰】【原文依据】
禁止空泛鸡汤。
```

### 8.4 结构化输出与引用

- 要求模型输出引用标记与 sources 列表对齐  
- `CitationBinder`：若正文写了 [3] 但无 sources[3]，剥离或重绑  
- `confidence`：基于 top score + 覆盖度估算，前端展示「依据充分/一般/不足」

### 8.5 多模态（P2）

- 题目截图 / 讲义拍照 → vision 模型（项目已有 `qwen-vl-max` 配置线索）  
- 考公资料分析、数学题刚需  

---

## 9. 记忆与个性化

### 9.1 三层记忆（精简 DeepTutor 思想）

| 层 | 内容 | 存储 | 注入方式 |
|----|------|------|----------|
| L1 会话 | 近 N 轮对话 | 现有 `chat_history` | ChatMemory |
| L2 学习事实 | 薄弱考点、掌握章节、偏好（要详/要短） | 新表 `learner_memory` 或复用 stats + profile | ContextAssembler 摘要 500 字 |
| L3 综合画像 | 「该用户备考考研政治，偏好短答+刷题」 | 定期 LLM 压缩 L2 | 每日/每周任务 |

**原则**：可展示「导师记得什么」；用户可删除某条记忆。

### 9.2 自动写入时机

| 事件 | 写入 |
|------|------|
| 测验提交 | 薄弱点更新 |
| 闪卡 review quality≤2 | 记忆「易忘」 |
| 用户负反馈 | 标记回答策略失败 |
| 用户说「以后讲短一点」 | L2 偏好 |
| FlowNote 提取 | 合并进 L2 候选 |

### 9.3 主动导师（非打扰）

仅在打开 Tutor 空状态或每日首次：

> 你有 12 张到期卡，第 3 章正确率 48%。建议先 10 分钟错题变式，还是先背卡？

禁止弹窗轰炸。

---

## 10. 工具与能力系统

### 10.1 Phase L2 工具白名单（务实）

| 工具 | 作用 | 确认？ |
|------|------|--------|
| `get_document_profile` | 元信息+track+进度 | 否 |
| `get_outline_sections` | 章节列表 | 否 |
| `search_document` | 章节内/全书检索 | 否 |
| `get_weakness` | 薄弱 deck/考点 | 否 |
| `get_due_flashcards` | 到期卡摘要 | 否 |
| `get_error_book` | 错题摘要 | 否 |
| `generate_quiz_for_section` | 章节出题 | **是**（耗时长） |
| `generate_cards_for_section` | 章节闪卡 | **是** |
| `generate_exam_note` | 考点速记笔记 | **是** |
| `open_learning_action` | 返回前端跳转指令 | 否 |

**刻意不做（前期）**：知识图谱全量生成、跨全库 Deep Research、外部网页搜索（可选 P3）。

### 10.2 工具结果 UX

- 生成类工具完成 → Action Card「去刷这 18 道题」  
- 失败 → 可读错误 + 重试  
- 部分成功 → 说明 dropped 题数（接章节覆盖方案）  

### 10.3 与「章节覆盖生成」协同

对话 Agent 不应自己再实现一套出题 Prompt，应 **调用** `ChapterGenerateService`（见 `EXAM-MODE-OPTIMIZATION-PLAN.md`）。  
对话 = 编排与教学；生成 = 专业流水线。

---

## 11. UI / 视觉与动效规范

> 必须遵守 `DESIGN.md`（赤陶、米白、克制动效）。不做赛博霓虹 Agent 风。

### 11.1 视觉升级要点

| 区域 | 现状 | 目标 |
|------|------|------|
| 容器 | 通用 Drawer | 品牌纸感面板：暖底、细边框、柔和阴影 |
| 顶栏 | 会话小标签拥挤 | 左：导师名+模式；中：章节；右：会话菜单 |
| 会话列表 | 横向 chip | 可切换「最近会话」下拉 + 搜索 |
| 消息 | 双头像气泡 | 导师区更像讲义批注流 |
| 来源 | 折叠列表 | 引用角标 + 预览卡 |
| 输入 | 单行感 | 多芯片 Composer |
| 空状态 | 弱 | 情境仪表 + 强 CTA |

### 11.2 动效

- 面板：200–250ms ease  
- activity 出现：fade+slide 4px  
- 禁止彩色流光、打字机全句重绘  
- 尊重 `prefers-reduced-motion`  

### 11.3 文案人格

| 避免 | 使用 |
|------|------|
| 「作为 AI 语言模型…」 | 直接讲 |
| 「很高兴为你解答」 | 删 |
| 空泛鼓励 | 具体下一步 |
| 超长 bullet 墙 | 先结论后展开 |

导师名称建议产品化：如 **「Merge 导师」**，固定头像/符号，形成记忆点。

### 11.4 组件拆分建议

```
components/tutor/
  TutorWorkspace.tsx      # 总壳
  TutorTopBar.tsx
  TutorMessageList.tsx
  TutorMessage.tsx        # parts 渲染
  TutorActivity.tsx
  TutorComposer.tsx
  TutorEmptyState.tsx
  TutorContextPanel.tsx
  parts/
    CitationPart.tsx
    StepsPart.tsx
    QuizEmbedPart.tsx
    ActionCardPart.tsx
    FollowupChips.tsx
    ClarifyPart.tsx
```

旧 `chat/*` 可渐进迁移或内部 re-export，避免大爆炸 PR。

---

## 12. API 与数据模型改造

### 12.1 API

| 方法 | 路径 | 说明 |
|------|------|------|
| `POST` | `/chat/v2/stream` | 新协议 SSE |
| `POST` | `/chat/stream` | 保留兼容 |
| `GET` | `/chat/v2/context?docId=` | 空状态情境（薄弱/到期/章节） |
| `POST` | `/chat/v2/actions/confirm` | 确认执行生成类工具 |
| `GET` | `/chat/v2/memory` | 用户可见记忆 |
| `DELETE` | `/chat/v2/memory/{id}` | 删除记忆 |
| `PUT` | `/chat/v2/preferences` | 默认模式/详略 |

### 12.2 请求体（v2）

```json
{
  "message": "条件概率和贝叶斯有什么区别？",
  "sessionId": "uuid",
  "docId": 12,
  "documentId": "milvus-uuid",
  "mode": "EXPLAIN",
  "sectionId": "s3-1",
  "contextBlocks": [
    {"type": "outline", "sectionId": "s3-1"},
    {"type": "error_item", "quizId": 88}
  ],
  "clientMeta": {
    "activityType": "notes",
    "contextHint": "用户正在看「贝叶斯」小节"
  }
}
```

### 12.3 数据表（建议）

```sql
-- 对话消息扩展（或 JSON 列挂在 chat_history）
ALTER TABLE chat_history
  ADD COLUMN mode VARCHAR(20) NULL,
  ADD COLUMN path VARCHAR(20) NULL COMMENT 'FAST|AGENT',
  ADD COLUMN parts_json JSON NULL,
  ADD COLUMN activity_json JSON NULL,
  ADD COLUMN section_id VARCHAR(64) NULL,
  ADD COLUMN confidence VARCHAR(16) NULL;

CREATE TABLE learner_memory (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  doc_id BIGINT NULL,
  kind VARCHAR(30) NOT NULL COMMENT 'PREF|WEAK|FACT|GOAL',
  content VARCHAR(500) NOT NULL,
  evidence VARCHAR(500) NULL,
  deleted TINYINT DEFAULT 0,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  INDEX idx_lm_user (user_id)
);
```

### 12.4 配置项

```yaml
app:
  tutor:
    fast-path-enabled: true
    agent-path-enabled: true
    max-agent-iterations: 6
    skip-relevance-filter-under-ms-query: true
    retrieve-cache-ttl-seconds: 120
    default-mode: EXPLAIN
```

---

## 13. 分阶段落地路线

### 进度快照（2026-07-24 更新）

| 阶段 | 状态 | 实际情况 |
|------|------|----------|
| Phase 0 · 对齐 | 🟢 完成 | 产品稿 + 可点原型已产出；工具白名单与不做清单已确定；v2 SSE 协议已落地 |
| Phase 1 · 像老师 | 🟢 **全部完成** | TutorWorkspace 三模式布局、PedagogyPolicy 三套 Prompt、SSE activity、情境端点、引用内联、延迟治理 |
| Phase 2 · 能办事 | 🟢 **全部完成** | Agent 模型切换到 v4-pro、首轮仅生成工具、tool_choice=AUTO、sectionId 可选自动解析、确认卡片结果展示、**澄清轮**（歧义检测上提路由层，上下文感知可点击芯片）、**章节约束检索**（Milvus chunk 范围过滤）、**会话内 DRILL**（内嵌答题卡：MCQ+填空、即时判分）、**前端 SSE 抽取 lib/sse.ts** |
| Phase 3 · 记得你 | 🟢 **全部完成** | `learner_memory` 表 + 自动写入钩子（测验 ≤80%→WEAK / 闪卡 quality≤2→WEAK / 负反馈→FACT）+ MemoryPanel + 偏好设置 + Agent 记忆摘要注入 |
| Phase 4 · 增强 | 🟢 **P0/P1 全部完成** | 斜杠命令、置信度展示、品牌人格、引用一致性、动效 a11y focus trap、检索缓存 Redis、可观测性 runId+MDC、Parent-child 邻接扩展 |
| UI 优化（2026-07-24） | 🟢 完成 | 消息布局 ChatGPT 化(用户右/AI左气泡)、品牌标识统一(赤陶渐变菱形M)、会话/模式/章节折叠下拉、斜杠命令垂直列表+键盘导航(↑↓Enter/Esc)、Mermaid 图表渲染、KaTeX 公式(\(\)预处理+去rehypeSanitize防MathML剥离)、表格横竖边框、面板可拖拽宽度(320-720px)、abort AbortError修复、历史顺序修复(reverse) |
| Phase 5 · 远期 | ⚪ P2 按需 | Hybrid 检索（向量+BM25）、规划模式、语音输入 |

> **核查说明**：2026-07-23 完成 Phase 0–4 全部 P0/P1 项目。2026-07-24 完成 UI 优化（消息布局/品牌标识/折叠下拉/Mermaid/KaTeX/表格/拖拽宽度/abort 修复/历史顺序，commit `38fcc05`）。剩余 C8(Hybrid检索)和 E5(规划模式)属 P2 按需启动。

### Phase 0 · 对齐（2–3 天）

- [ ] 冻结 v2 SSE 事件协议 —— 草案见 §6.3，待产品稿评审通过后冻结  
- [x] 设计 TutorWorkspace 线框（桌面/移动） —— ✅ `docs/TUTOR-PRODUCT-SPEC.md` + `docs/prototypes/merge-tutor-preview.html`（2026-07-22，待评审）  
- [x] 选定 L2 工具白名单 —— 见 §10.1（6 只读 + 3 生成需确认 + 1 跳转）  
- [x] 明确不做什么（Partners/多引擎 RAG） —— 见 §14-H  

### Phase 1 · 「像老师」—— 不接 Agent 也能质变（1.5–2 周）

**目标**：用户觉得「愿意多问两句」。

| 交付 | 说明 |
|------|------|
| TutorWorkspace UI | 主舞台布局 + Composer 模式/章节 |
| PedagogyPolicy | EXPLAIN/SOCRATIC/EXAM 三套 |
| Activity 最小集 | 检索中/命中 N 段 |
| Follow-ups + Action 雏形 | 前端芯片（可先规则生成） |
| 引用体验 | 内联 [n] + 来源预览 |
| 延迟治理 | 简单问跳过重过滤；首 token 指标 |
| 空状态情境卡 | 接 stats 只读 API |

**不包含**：工具循环。

### Phase 2 · 「能办事」—— Tutor Agent（2–3 周）

| 交付 | 说明 |
|------|------|
| IntentRouter | FAST/AGENT |
| TutorAgentLoop + ToolRegistry | 6–8 个工具 |
| 生成类确认卡片 | 防误触耗时任务 |
| 与章节生成服务对接 | quiz/cards |
| 会话内嵌入小测 | DRILL 最小版 |
| 历史 parts 持久化 | 刷新不丢结构 |

### Phase 3 · 「记得你」—— 记忆与主动（2 周）

| 交付 | 说明 |
|------|------|
| learner_memory | 读写与展示 |
| 打开时主动建议 | 基于 due/weak |
| 偏好学习 | 详略/模式默认 |
| 对话→今日任务 | 写回 learner dashboard |

### Phase 4 · 增强（按需）

- Hybrid 检索、视觉解题、Web 检索开关  
- 会话分支 / 消息编辑重放  
- 语音输入  
- 评测集与回归  

---

## 14. 详细优化清单（按模块）

> 格式：**编号 | 优化点 | 怎么做 | 优先级 | 依赖**

### A. 产品定位与信息架构

| ID | 优化点 | 怎么做 | 优先级 | 依赖 |
|----|--------|--------|--------|------|
| A1 | 对话从抽屉升级为导师工作台 | 桌面可钉住分栏；移动全屏 `/tutor` | P0 | UI |
| A2 | 明确五种模式 | Composer 模式切换 + 后端 PedagogyPolicy | P0 | — |
| A3 | 与 6 步双向跳转 | context 注入 + action 打开 step | P0 | 前端路由状态 |
| A4 | 空状态情境化 | `/chat/v2/context` + EmptyState 重做 | P0 | stats API |
| A5 | 斜杠命令 | 前端 parse → 改 mode 或直接 AGENT | P1 | A2 |

### B. 运行时与 Agent

| ID | 优化点 | 怎么做 | 优先级 | 依赖 |
|----|--------|--------|--------|------|
| B1 | 双速路径 | IntentRouter + Fast/Agent | P0 | Phase2 |
| B2 | 重写 Orchestrator 接对话 | 废弃仅 DIAGNOSE 闭环；接 SSE 事件 | P0 | B1 |
| B3 | 原生 tool calling | LangChain4j tools，文本 ReAct 兜底 | P0 | B2 |
| B4 | 长任务确认 | `confirm_action` part | P0 | B3 |
| B5 | 澄清轮 | clarify part + options | P1 | B1 |
| B6 | 迭代/超时/熔断 | maxIter、wallTime、复用 AI_CIRCUIT_BREAKER | P0 | B2 |
| B7 | 可观测性 | 日志 runId、path、tool、latency | P1 | B2 |

### C. RAG 与回答质量

| ID | 优化点 | 怎么做 | 优先级 | 依赖 |
|----|--------|--------|--------|------|
| C1 | 教学结构化输出 | PedagogyPolicy 模板 | P0 | — |
| C2 | 章节约束检索 | section chunk filter | P0 | outline |
| C3 | 延迟裁剪 | 条件跳过 multi-query/filter | P0 | 配置 |
| C4 | 检索缓存 | Redis TTL | P1 | Redis |
| C5 | 引用一致性 | CitationBinder | P1 | — |
| C6 | 置信度展示 | score 聚合 → UI | P1 | — |
| C7 | Parent-child 扩展 | 命中块 ±1 邻接 | P2 | — |
| C8 | Hybrid 检索 | 向量+关键词 | P2 | — |

### D. 上下文与记忆

| ID | 优化点 | 怎么做 | 优先级 | 依赖 |
|----|--------|--------|--------|------|
| D1 | ContextAssembler | 聚合 doc/section/weak/due/hint | P0 | — |
| D2 | contextBlocks 协议 | 错题/大纲/笔记引用 | P0 | Composer |
| D3 | L2 learner_memory | 表 + API + 注入摘要 | P1 | Phase3 |
| D4 | FlowNote 回灌 | 提取结果进 L2 候选 | P1 | D3 |
| D5 | 记忆可编辑 | 前端「导师记得」面板 | P1 | D3 |
| D6 | 主动建议 | 空状态/每日首启 | P1 | D1 |

### E. 工具与业务闭环

| ID | 优化点 | 怎么做 | 优先级 | 依赖 |
|----|--------|--------|--------|------|
| E1 | 只读工具集 | profile/outline/search/weak/due/error | P0 | B3 |
| E2 | 生成工具对接章节服务 | quiz/cards/note | P0 | EXAM 方案 D 模块 |
| E3 | Action Card 跳转刷题 | open_quiz/open_cards | P0 | 前端 |
| E4 | 会话内 DRILL | 嵌出题+判分 | P1 | E2 |
| E5 | 规划模式 | 读进度输出今日计划 | P1 | D1 |

### F. 前端体验与视觉

| ID | 优化点 | 怎么做 | 优先级 | 依赖 |
|----|--------|--------|--------|------|
| F1 | TutorWorkspace 壳 | 替换 ChatDrawer 主路径 | P0 | DESIGN.md |
| F2 | Composer 多芯片 | 模式/章节/引用 | P0 | — |
| F3 | parts 渲染器 | citation/steps/action/followup/quiz | P0 | SSE v2 |
| F4 | Activity UI | 步骤条/轨道 | P0 | SSE activity |
| F5 | 会话管理重构 | 下拉+搜索，去拥挤 tags | P1 | — |
| F6 | 流式与中断体验 | 光标、保留部分内容、停止态 | P0 | 已有基础增强 |
| F7 | 移动全屏 Tutor | `/tutor` | P0 | 路由 |
| F8 | 动效与 a11y | focus trap、reduced-motion | P1 | — |
| F9 | 品牌人格 | 名称/头像/空状态文案 | P1 | — |

### G. 协议 / 数据 / 工程

| ID | 优化点 | 怎么做 | 优先级 | 依赖 |
|----|--------|--------|--------|------|
| G1 | SSE v2 协议 | 事件类型标准化 | P0 | — |
| G2 | chat_history 扩展列 | parts/mode/path | P0 | migration |
| G3 | 兼容旧 stream | 双端并存一个版本周期 | P0 | — |
| G4 | 限流与配额 | 防 Agent 刷工具 | P1 | — |
| G5 | 前端 SSE 解析复用 | `lib/sse.ts`（消灭 TODO） | P1 | — |
| G6 | 评测集 | 20 问黄金集：正确性/引用/延迟 | P1 | — |
| G7 | 与现有 Agent 文档对齐 | 更新 `Agent_Architecture_Proposal` 状态 | P2 | — |

### H. 明确不做（防范围爆炸）

| 不做 | 原因 |
|------|------|
| 多 Agent 角色扮演群聊 | 延迟与调试成本 |
| 完整 DeepTutor Partners/IM | 偏离主用户 |
| 一次接 4 种 RAG 引擎 | 运维灾难 |
| 无确认的自动整书生成 | 成本与误触 |
| 用 Agent 替代所有 RAG | 简单问题变慢变贵 |

---

## 15. 验收标准与风险

### 15.1 Phase 1 出门标准

- [ ] 桌面可固定导师栏，移动有全屏 Tutor  
- [ ] 三种模式回答结构肉眼可辨  
- [ ] 检索 activity 可见  
- [ ] 引用可点开展示原文片段  
- [ ] 空状态展示薄弱/到期或等价情境  
- [ ] 3 名目标用户盲测：「比以前更想问」≥ 2/3  

### 15.2 Phase 2 出门标准

- [ ] 「帮我针对第 3 章出 10 道题」可走工具并生成真实题目  
- [ ] 工具过程在 UI 可见  
- [ ] 长任务需确认  
- [ ] FAST 路径不被 Agent 拖慢（简单问仍走 FAST）  
- [ ] 生成失败有可读降级  

### 15.3 风险

| 风险 | 缓解 |
|------|------|
| Agent 延迟与费用 | 双速路径 + 确认 + 迭代上限 |
| 工具乱调 | 白名单 + 强 system 约束 + 确认 |
| SSE 复杂度 | 协议文档化 + 兼容层 |
| UI 大改影响老用户 | 功能开关 `tutor.v2.enabled` |
| 与考试模式方案抢资源 | 生成类工具复用 ChapterGenerate，不双写 Prompt |
| 「智能感」作假 | 禁止伪造 activity；无检索不显示命中 |

### 15.4 技术债清理（顺手）

- 抽取 `lib/sse.ts`  
- `AgentOrchestrator` 空 PLAN/EXECUTE 要么实现要么删除死代码  
- SystemMessage 与动态 context 的 cache 策略写清注释  
- MessageBubble 反馈在历史重载后的状态恢复  

---

## 附录 A：用户故事（验收用）

1. **追问理解**  
   在笔记页选中「充分条件」→ 问导师「和必要条件差在哪」→ 结构化对比 + 引用 + 2 个 follow-up。

2. **应试踩点**  
   模式 EXAM → 「史纲近代化这题怎么答」→ 踩点列表而非散文。

3. **一句话闭环**  
   「根据我错题出 5 道变式」→ 确认 → 生成 → 「去练习」跳转测验。

4. **短时规划**  
   「我只有 20 分钟」→ 结合到期卡与薄弱章给计划 → 一键开始背卡。

5. **拒答仍有用**  
   材料没有的内容 → 明确未找到 + 建议换章节/上传/换问法，不编造。

---

## 附录 B：与现有文档关系

| 文档 | 关系 |
|------|------|
| `docs/Agent_Architecture_Proposal.md` | 工具表与 ReAct 思想复用；本文收敛双速路径与 UX，并要求接到主对话 |
| `docs/EXAM-MODE-OPTIMIZATION-PLAN.md` | 章节生成/考试 track 作为 Agent 工具后端 |
| `DESIGN.md` | UI 必须遵循 |
| `Claude.md` | SSE 线程安全、构建陷阱继续有效 |

---

## 附录 C：建议的首个实现切片（若下周开工）

**只做 5 件事，即可验证方向**：

1. `TutorComposer`：模式 + 章节芯片  
2. `PedagogyPolicy`：EXPLAIN/EXAM 两套 Prompt  
3. SSE 增加 `activity`（检索开始/结束）  
4. 空状态接 `due + weakness`  
5. Follow-up 芯片（规则或轻量 LLM）  

**先不要做**完整 Agent。若这 5 件上线后使用欲望仍无提升，再查 UI 信息架构；若有提升，再上 Phase 2 工具循环——此时 Agent 是锦上添花，不是救命稻草。

---

## 文档维护

| 版本 | 日期 | 说明 |
|------|------|------|
| v1.0 | 2026-07-22 | 初版：诊断、DeepTutor 对标、双速 Tutor Runtime、UX/API/清单/路线图 |
| v1.1 | 2026-07-22 | 同步实施进度：Phase 0 设计产物（产品稿 + 原型）完成待评审；经全量代码核查，Phase 1 代码实现未开始（详见 §13 进度快照） |
| v1.2 | 2026-07-23 | Phase 1 最小切片（附录C）实现完成：PedagogyPolicy 三模式 Prompt、SSE activity 事件、动态空状态情境卡、模式/章节 Composer 芯片、Follow-up 追问建议 |
| v1.3 | 2026-07-23 | Phase 1 核心完成：引用内联体验（CitationChip 上标芯片 + hover 来源预览 + 点击展开面板）、延迟治理（fast-path 跳过 relevance filter + per-step 计时 + activity 事件携带耗时） |
| v1.4 | 2026-07-23 | Phase 2 架构完成：IntentRouter + TutorAgentLoop + ToolRegistry（10工具）+ SSE v2 + confirm 端点 + 前端卡片组件。**待解决**：DeepSeek 不主动调生成工具（见 §13） |
| v1.5 | 2026-07-23 | Phase 1 全部完成：TutorWorkspace 三模式布局（Docked/Overlay/Full）+ `/tutor` 移动端全屏路由 + Pin 持久化 + 删除废弃 ChatDrawer（commit `460229c`） |
| v1.6 | 2026-07-23 | Phase 2 收尾 + Phase 3 全部 + P0/P1 全部（共 9 项增强）。Phase 2：Agent v4-pro + 首轮工具限定 + 澄清轮（歧义检测上提路由层）+ 章节约束检索 + 会话内 DRILL。Phase 3：learner_memory + 自动写入钩子 + MemoryPanel + 偏好设置。增强项：SSE 抽取 lib/sse.ts、斜杠命令、置信度展示、品牌人格、引用一致性、a11y focus trap、检索缓存、可观测性、Parent-child 扩展 |
| v1.7 | 2026-07-24 | UI 优化（commit `38fcc05`）：消息布局 ChatGPT 化(用户右对齐气泡/AI左对齐avatar)、品牌标识统一(赤陶渐变菱形M)、会话列表折叠下拉、模式/章节选择折叠下拉、斜杠命令垂直列表+键盘导航、Mermaid 图表渲染(pre检测language-mermaid)、KaTeX 公式(preprocessLatex转\(\)→$ + 去 rehypeSanitize 防 MathML 剥离)、表格横竖边框+斑马纹、面板可拖拽宽度(320-720px)、abort AbortError 修复(reader.cancel await)、历史顺序修复(reverse)、斜杠命令 Enter 闭包修复(onSend overrideText) |

**下一步**：
1. **解决确认卡片触发问题**（Phase 2 收尾）：DeepSeek 调完只读工具后不继续调 `generate_quiz_for_section`。排查方向：① 尝试 `toolChoice("auto")` 或 `toolChoice(required)` 强制工具调用 ② 检查 DeepSeek API 是否支持 parallel tool calls ③ 备选方案：前端在 Agent 回答中检测到"出题"意图时直接展示生成按钮（绕过 LLM 决策）
2. **Phase 5 · 远期**（P2 按需）：Hybrid 检索（向量+BM25）、规划模式、语音输入
