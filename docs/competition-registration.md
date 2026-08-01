# EduMerge 比赛报名填报材料

> 适用场景：AI 创新应用/智能体开发类比赛报名
> 基于项目真实代码与架构，可直接填入报名表单

---

## 一、项目基本信息

| 字段 | 内容 |
|------|------|
| **项目名称** | EduMerge — AI 驱动的多智能体学习平台 |
| **一句话简介** | 通过 Diagnostician→Planner→Coach→Simulator 四级智能体协作，为每位学习者构建「诊断→规划→执行→评估」的闭环自适应学习系统 |
| **技术栈** | Spring Boot 3.2 + Next.js 16 + Milvus 向量库 + DeepSeek/Qwen 大模型 + LangChain4j Agent 框架 + RabbitMQ + MySQL |
| **当前阶段** | Phase 1 已上线（DiagnosticianAgent + TutorAgentLoop），Phase 2-7 规划中 |

---

## 二、核心创新点（建议填入"技术创新"栏）

### 创新 1：双学习模式下的多智能体协作架构

不同于单一 ChatBot，EduMerge 设计了 **四级 Agent 流水线**：

```
DiagnosticianAgent → PlannerAgent → CoachAgent → SimulatorAgent
    (诊断薄弱点)     (生成学习计划)   (自适应训练)   (全真模考)
         ↑_______________ 闭环反馈 _______________↓
```

每个 Agent 是独立的状态机节点，通过 `AgentOrchestrator` 编排，共享 `AgentState` 总线传递上下文。已实现 Phase 1 DiagnosticianAgent：基于知识图谱的薄弱信号 BFS 传播算法（前置→后置双向传播，最大深度 3 层），配合 LLM 错误模式分类（概念混淆/记忆遗忘/推理错误/粗心），精准定位知识短板。

### 创新 2：ReAct 模式的工具调用型 Tutor Agent

基于 LangChain4j 实现的 `TutorAgentLoop`，配备 11 个可调用工具（文档检索、章节大纲、薄弱分析、错题本、到期闪卡、章节出题、闪卡生成、笔记生成、澄清反问、页面跳转）。首创 **意图路由器（IntentRouter）**：关键词匹配 → 三路分流（FAST 直接回答 / AGENT 工具调用 / CLARIFY 智能反问），解决了通用 ChatBot "不会主动执行操作"的痛点。

### 创新 3：双学习模式提示词工程（UNDERSTAND vs EXAM）

所有 AI 产物（笔记/导图/闪卡/测验）具备**双模式生成能力**：
- **理解模式**：费曼学习法导向，产出深度概念解释 + Mermaid 知识可视化
- **应试模式**：8 大考试赛道适配（考研专业课/公基/行测/申论/考研政治/英语/数学/自定义），模拟真题语感，产出标准化刷题材料

通过 `PromptPackBuilder` 统一路由，按赛道注入命题铁律、题型配额、难度标尺（Bloom 认知层级 1-5），模型温度降至 0.15 确保输出确定性。

### 创新 4：知识图谱驱动的薄弱点传播

不是简单的"错题统计"，而是基于跨文档知识图谱的**图传播算法**：从 `knowledge_concepts` + `concept_relationships` 构建有向图，薄弱概念沿 PREREQUISITE 边反向追溯根因，再沿 DEPENDS_ON 边前向预警下游风险。降级策略：当图谱边密度 < 30% 时自动降级为纯掌握度排序，保证鲁棒性。

---

## 三、智能体功能场景（建议填入"功能介绍"栏）

### 场景 1：智能薄弱诊断（已实现 ✅）

> 学习者完成多次测验后，AI 自动分析全部答题记录，计算每个知识概念的掌握度，沿知识图谱传播薄弱信号，输出排序后的薄弱概念清单 + 错误模式分类 + 预估修复时间。

**技术实现**：`DiagnosticianAgent.diagnose()` → 30 天测验记录采集 → 概念级正确率统计 → BFS 双向图谱传播 → LLM 错误模式分类 → `concept_mastery` 表持久化。

**前端呈现**：`AgentRecommendationCard` — 薄弱概念卡片列表，含掌握度百分比、下游影响数、优先级标签、预计学习时长。

---

### 场景 2：AI 导师对话（已实现 ✅）

> 学习者在任意学习环节中唤起 AI 导师，用自然语言指令即可完成复杂操作。例如在闪卡页面说「帮我出 10 道行政许可的选择题」→ AI 自动识别意图 → 调用工具生成 → 插入到对应章节的测验组。

**技术实现**：`IntentRouter` 分类意图 → `TutorAgentLoop` ReAct 循环 → `ToolRegistry` 调度 11 个工具 → SSE 流式返回结果。含确认机制：生成类工具需用户确认后执行；澄清机制：意图模糊时生成可点击选项引导明确需求。

**前端呈现**：`TutorWorkspace` — 可拖拽宽度的对话面板，支持内联答题（DrillPart）、确认卡片（ConfirmActionCard）、澄清芯片（ClarifyPart）。

---

### 场景 3：学习计划自动生成（规划中 Phase 2）

> 学习者设定考试赛道和截止日期后，AI 自动生成 N 日学习计划：每天几点学什么概念、用什么活动类型（读笔记/练闪卡/做测验/写申论）、预计耗时多长。任务间遵循间隔效应（同一概念学练间隔 1-2 天），避免认知过载。

**技术实现**：`PlannerAgent.plan()` — 读取 Diagnostician 输出 + StudyProfile → 优先级排序（mastery × downstreamImpact × examWeight）→ 时间分配引擎 → 活动编排 → `study_plans` 表持久化。

---

### 场景 4：自适应难度训练（规划中 Phase 3）

> 测验不再是固定难度。AI 根据学习者当前能力水平（IRT θ 估计），从题库中选择难度最匹配的题目。答对 → 下一题更难，答错 → 下一题更简单。Fisher 信息量最大化选题，用最少题目精准估计能力值。

**技术实现**：`AdaptiveQuizEngine` — 基于项目反应理论（IRT）的 3PL 模型，`difficulty/discrimination/guessing` 三参数选题，标准误 < 0.3 或达到最大题数时终止。

---

### 场景 5：全真模考 + 多维分析（规划中 Phase 4）

> 模拟目标考试的真实体验：倒计时、答题卡、题型配额按赛道自动组卷。考后生成五维分析报告：题型正确率 × 知识点掌握度 × 时间分配合理性 × 薄弱概念清单 × 一键生成针对性复习计划。

**技术实现**：`ExamSimulatorAgent` — `ExamTrackRules` 驱动智能组卷 → 全屏计时考试界面 → 考后 `DiagnosticianAgent` 增量诊断 → `PlannerAgent` 自动生成补学计划。

---

### 场景 6：AI 写作批改（规划中 Phase 5）

> 针对申论、英语作文等主观题型，AI 从五个维度批改：审题准确度、结构逻辑、论据质量、语言表达、字数规范。逐段高亮批注 + 范文对比。

**技术实现**：`WritingCoachAgent` — `ExamPrompts` 赛道人格注入 → 结构化评分（每维度 1-5 分 + 评语）→ 段落级 diff 批注 → 自动生成同题范文。

---

### 场景 7：跨文档知识侦探（规划中 Phase 6）

> 自动发现多份文档间的知识关联、考点覆盖缺口、甚至内容矛盾。例如发现「行政法讲义」定义了行政许可、「历年真题」有 7 道相关题、「法条汇编」有 12 条引用 → 推荐最优阅读顺序。检测考纲要求 vs 已有文档的覆盖缺口，提示补充材料。

**技术实现**：`KnowledgeDetectiveAgent` — Milvus 跨文档语义聚类 → 概念合并去重 → 考纲覆盖率矩阵 → LLM 矛盾检测。

---

## 四、技术架构亮点（建议填入"技术方案"栏）

```
┌─────────────────────────────────────────────────────────┐
│                      前端 (Next.js 16)                    │
│  ExamModeToggle │ AgentRecommendationCard │ TutorWorkspace │
│  StatsDashboard │ 6-Step Learning Path │ SSE Streaming    │
├─────────────────────────────────────────────────────────┤
│                    Spring Boot 3.2 后端                    │
│  ┌──────────────────────────────────────────────────┐   │
│  │           Agent 层 (agent/)                        │   │
│  │  AgentOrchestrator → DiagnosticianAgent            │   │
│  │  AgentState → AgentStateStore → AgentService       │   │
│  ├──────────────────────────────────────────────────┤   │
│  │           Tutor Agent 层 (ai/tutor/)               │   │
│  │  IntentRouter → TutorAgentLoop → ToolRegistry      │   │
│  │  11 Tools: Search/Generate/Clarify/Navigate         │   │
│  ├──────────────────────────────────────────────────┤   │
│  │           AI 生成层 (ai/)                           │   │
│  │  8 Generators: Note/MindMap/Flashcard/Quiz/         │   │
│  │  Outline/KnowledgeGraph/FlowNote/RagService         │   │
│  ├──────────────────────────────────────────────────┤   │
│  │           Prompt 工程层 (ai/prompt/)                │   │
│  │  ExamPrompts + ExamTrackRules + PromptPackBuilder   │   │
│  │  双模式 × 8赛道 = 16套提示词组合                     │   │
│  └──────────────────────────────────────────────────┘   │
├─────────────────────────────────────────────────────────┤
│              数据层                                       │
│  MySQL (业务数据) │ Milvus (1024维向量) │ Redis (缓存)    │
│  RabbitMQ (异步文档向量化) │ LangChain4j (Agent框架)      │
├─────────────────────────────────────────────────────────┤
│              AI 模型                                      │
│  DeepSeek chat/v4-pro (对话+Agent) │ Qwen 3.7 Plus (生成) │
│  DashScope text-embedding-v4 (向量化)                     │
└─────────────────────────────────────────────────────────┘
```

**关键数据**：
- 107 个 REST API 端点
- 11 个 Agent 可调用工具
- 8 个 AI 生成器，8 个学科分类，8 个考试赛道
- 知识图谱：概念 + 关系 + 文档来源 三表联动
- SM-2 间隔重复算法（EF 动态调整）
- SSE 流式响应全链路（Chat + Agent + 生成）

---

## 五、已有成果与数据（建议填入"项目成果"栏）

| 指标 | 数据 |
|------|------|
| Phase 1 Agent 系统 | DiagnosticianAgent + TutorAgentLoop 已完整实现并上线 |
| Tutor Agent 工具数 | 11 个（6 只读 + 3 生成 + 2 交互） |
| 双学习模式覆盖 | 笔记/导图/闪卡/测验 全链路 UNDERSTAND + EXAM 生成 |
| 考试赛道 | 8 个赛道（考研专业课/公基/行测/申论/考研政治/英语/数学/自定义） |
| 知识图谱传播 | BFS 双向传播，最大深度 3 层，图谱稀疏时自动降级 |
| 学习数据维度 | 7 大板块：今日待办、学习节奏、进度环、热力图、成就徽章、薄弱度、周报 |
| 提示词工程 | 16 套组合（2 模式 × 8 赛道），统一 PromptPackBuilder 路由 |
| 架构文档 | `docs/ai-prompts.md` + `docs/agent-development-roadmap.md` 完整规范 |

---

## 六、300 字项目摘要（适合报名表"项目简介"文本框）

> EduMerge 是一款 AI 驱动的多智能体学习平台，突破传统"一问一答"式 AI 学习工具的局限，构建「诊断→规划→执行→评估」四级 Agent 闭环。已上线的 DiagnosticianAgent 基于知识图谱的 BFS 双向传播算法，精准定位学习者知识薄弱点；TutorAgentLoop 配备 11 个可调用工具，实现 ReAct 模式的多步推理与自主操作。独创双学习模式（理解模式/应试模式）× 8 大赛道的提示词工程，通过 PromptPackBuilder 统一路由，让同一份文档既能产出费曼式深度笔记，也能生成像真题的标准化训练材料。平台集成 RAG 检索增强生成、SM-2 间隔重复、IRT 自适应难度（规划中）等学习科学方法，为每位学习者构建真正个性化的 AI 导师体验。

---

## 七、团队与分工（如需要）

| 角色 | 职责 |
|------|------|
| 全栈开发 | Spring Boot + Next.js 全栈架构，Agent 系统设计与实现 |
| AI 工程 | Prompt 工程、LangChain4j Agent 工具链、双模式提示词体系 |
| 产品设计 | 学习路径设计、双模式 UX、DESIGN.md 设计系统规范 |
| 算法 | SM-2 间隔重复、知识图谱传播算法、IRT 自适应难度模型 |

---

## 八、差异化竞争优势（适合"为什么你们能做"类问题）

1. **不是 Demo，是已上线系统**：Phase 1 Agent 完整落地，107 个 API、11 个 Agent 工具、16 套提示词全部可用
2. **Agent 不是外挂，是原生架构**：`agent/` 包独立分层，`AgentOrchestrator` 状态机、`AgentState` 共享上下文、`AgentStateStore` 持久化一应俱全
3. **双模式设计是首创**：同一份文档、同一套生成器，通过 PromptPackBuilder 路由产出理解导向 vs 应试导向两套内容，而非简单切换参数
4. **学习科学驱动**：SM-2 算法、间隔效应、认知负荷理论、Bloom 认知层级、IRT 项目反应理论贯穿设计
5. **可扩展性**：Agent 工具注册制（`ToolRegistry.register()`），新增能力只需实现 `TutorTool` 接口
