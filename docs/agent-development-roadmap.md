# EduMerge AI 智能体开发场景与功能介绍

> 基于当前架构（Phase 1 Diagnostician + TutorAgentLoop + 双学习模式）的系统性智能体扩展方案。
> 创建：2026-07-28

---

## 目录

1. [当前架构回顾](#1-当前架构回顾)
2. [智能体全景图](#2-智能体全景图)
3. [Phase 2: 学习规划智能体（Planner）](#3-phase-2-学习规划智能体planner)
4. [Phase 3: 自适应教练智能体（Adaptive Coach）](#4-phase-3-自适应教练智能体adaptive-coach)
5. [Phase 4: 考试模拟智能体（Exam Simulator）](#5-phase-4-考试模拟智能体exam-simulator)
6. [Phase 5: 申论/写作批改智能体（Writing Coach）](#6-phase-5-申论写作批改智能体writing-coach)
7. [Phase 6: 跨文档知识侦探智能体（Knowledge Detective）](#7-phase-6-跨文档知识侦探智能体knowledge-detective)
8. [Phase 7: 学习习惯优化智能体（Habit Coach）](#8-phase-7-学习习惯优化智能体habit-coach)
9. [基础设施增强](#9-基础设施增强)
10. [实施路线图](#10-实施路线图)

---

## 1. 当前架构回顾

### 1.1 已有的 Agent 基础设施

```
┌─────────────────────────────────────────────────────────┐
│                    AgentOrchestrator                      │
│              (INIT → DIAGNOSE → PLAN → DONE)             │
│                  Phase 1: 仅 DIAGNOSE 激活                │
├─────────────────────────────────────────────────────────┤
│  DiagnosticianAgent                                      │
│  ├─ 测验结果采集 (最近30天 quiz_attempts)                  │
│  ├─ 概念掌握度计算 (正确率 + 最近性加权)                    │
│  ├─ 知识图谱薄弱信号传播 (BFS, maxDepth=3)                 │
│  ├─ LLM 错误模式分类 (概念混淆/记忆遗忘/推理错误/粗心)       │
│  └─ 输出: AgentState.ConceptWeakness[] → concept_mastery  │
├─────────────────────────────────────────────────────────┤
│  AgentStateStore / AgentService / AgentController         │
│  ├─ POST /agent/plan (SSE 流式)                          │
│  ├─ GET  /agent/recommendations (JSON)                   │
│  └─ agent_run_state 表持久化                              │
└─────────────────────────────────────────────────────────┘

┌─────────────────────────────────────────────────────────┐
│                    TutorAgentLoop                         │
│         (ReAct 模式: Think → Tool Call → Observe)         │
├─────────────────────────────────────────────────────────┤
│  IntentRouter                                            │
│  ├─ FAST:   关键词不匹配 → 直接 RAG 对话                   │
│  ├─ AGENT:  匹配生成/练习关键词 → 进入 Agent Loop          │
│  └─ CLARIFY: 短消息无上下文 → 反问澄清                     │
├─────────────────────────────────────────────────────────┤
│  ToolRegistry (11 个工具)                                 │
│  ├─ 只读: get_document_profile, get_outline_sections,     │
│  │         search_document, get_weakness,                 │
│  │         get_due_flashcards, get_error_book             │
│  ├─ 生成: generate_quiz_for_section (需确认),             │
│  │         generate_cards_for_section (需确认),           │
│  │         generate_exam_note (需确认)                    │
│  └─ 交互: ask_clarify, open_learning_action               │
├─────────────────────────────────────────────────────────┤
│  PendingActionStore / LearnerMemoryService                │
└─────────────────────────────────────────────────────────┘
```

### 1.2 关键待填充能力

| 缺口 | 说明 | 当前状态 |
|------|------|---------|
| **Planner Agent** | `AgentOrchestrator.PLAN` 步骤存在但未实现 | 状态机占位 |
| **Executor Agent** | `AgentOrchestrator.EXECUTE` 步骤存在但未实现 | 状态机占位 |
| **学习计划持久化** | 无 `study_plans` 表，`LearningPlan` 仅内存对象 | 缺失 |
| **计划执行追踪** | 无计划完成度追踪 | 缺失 |
| **自适应难度** | 测验/闪卡无自适应难度调整机制 | 缺失 |
| **写作批改** | 无申论/英语作文批改能力 | 缺失 |
| **学习习惯分析** | `StatsDashboard` 有数据但无智能建议 | 半成品 |
| **跨文档综合** | 知识图谱有数据但无跨文档学习路径 | 缺失 |

---

## 2. 智能体全景图

```
                          ┌──────────────────┐
                          │   学习习惯优化    │
                          │   Habit Coach    │  ← Phase 7
                          │  (学习数据分析)   │
                          └────────┬─────────┘
                                   │ 提供行为特征
                                   ▼
┌──────────────┐    ┌──────────────────────┐    ┌──────────────┐
│  知识侦探     │───▶│    学习规划智能体      │◀───│  考试模拟     │
│  Detective   │    │      Planner         │    │  Simulator   │
│  (Phase 6)   │    │     (Phase 2)        │    │  (Phase 4)   │
│ 跨文档发现    │    │  个性化学习路径       │    │ 全真模考      │
└──────────────┘    └──────────┬───────────┘    └──────────────┘
                    │          │          │
                    ▼          ▼          ▼
              ┌──────────────────────────────────────┐
              │        自适应教练 Adaptive Coach       │
              │              (Phase 3)                │
              │  ┌─────────┐ ┌────────┐ ┌─────────┐  │
              │  │自适应测验│ │自适应闪卡│ │写作批改 │  │
              │  │  (P3a)  │ │ (P3b)  │ │ (P5)   │  │
              │  └─────────┘ └────────┘ └─────────┘  │
              └──────────────────────────────────────┘
                                   │
                                   ▼
                          ┌──────────────────┐
                          │   Diagnostician   │
                          │    (Phase 1 ✅)   │
                          │  诊断 → 薄弱分析   │
                          └──────────────────┘
```

**核心循环**: **诊断 → 规划 → 执行 → 评估 → 诊断**（闭环自适应学习）

---

## 3. Phase 2: 学习规划智能体（Planner）

### 3.1 定位

接过 Diagnostician 输出的薄弱概念列表，综合考虑用户目标（考试赛道、可用时间、截止日期），**自动生成可执行的个性化学习计划**。

### 3.2 核心流程

```
Diagnostician 输出 (ConceptWeakness[])
  │
  ├─→ 1. 目标解析: 读取 StudyProfile (examTrack + targetDate + dailyMinutes)
  │
  ├─→ 2. 优先级排序: masteryScore × downstreamImpact × examWeight
  │      (当前已有 priorityScore，需加上 examWeight)
  │
  ├─→ 3. 时间分配: 按 dailyMinutes 切割为每日任务块
  │      - 优先安排高优先级 + 短耗时的概念（快速见效）
  │      - 长耗时概念拆分为多日子任务
  │
  ├─→ 4. 活动编排: 每个概念映射到具体学习活动
  │      - 基础概念 → 笔记 + 导图
  │      - 需要记忆 → 闪卡
  │      - 需要检验 → 测验
  │      - 需要输出 → 申论/简答练习 (Phase 5)
  │
  └─→ 5. 输出: LearningPlan → study_plans 表
```

### 3.3 新增数据模型

```sql
-- 学习计划主表
CREATE TABLE study_plans (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    run_id VARCHAR(64) NOT NULL,
    exam_track VARCHAR(32),
    target_date DATE,
    daily_minutes INT DEFAULT 60,
    total_items INT,
    completed_items INT DEFAULT 0,
    status VARCHAR(16) DEFAULT 'ACTIVE',  -- ACTIVE | PAUSED | COMPLETED
    plan_json JSON,  -- 完整计划 JSON
    created_at DATETIME,
    updated_at DATETIME
);

-- 计划任务表
CREATE TABLE study_plan_items (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    plan_id BIGINT NOT NULL,
    day_index INT NOT NULL,       -- 第几天
    sort_order INT NOT NULL,      -- 当天排序
    concept_id BIGINT,
    concept_name VARCHAR(128),
    activity_type VARCHAR(32),    -- READ_NOTE | REVIEW_CARDS | TAKE_QUIZ | WRITE_ESSAY
    estimated_minutes INT,
    mastery_before DECIMAL(3,2),  -- 计划前掌握度
    mastery_after DECIMAL(3,2),   -- 执行后掌握度(执行后回填)
    status VARCHAR(16) DEFAULT 'PENDING',  -- PENDING | IN_PROGRESS | DONE | SKIPPED
    completed_at DATETIME
);
```

### 3.4 PlannerAgent 核心代码结构

```java
@Component
public class PlannerAgent {

    // LLM 辅助生成学习计划（利用 prompt 而非规则引擎硬编码）
    private static final String PLAN_SYSTEM_PROMPT = """
        你是 EduMerge 学习规划师。基于以下信息生成 N 日学习计划：

        # 输入
        - 考试赛道: {TRACK}
        - 考试日期: {TARGET_DATE}（距今 {DAYS_LEFT} 天）
        - 每日可用时间: {DAILY_MINUTES} 分钟
        - 薄弱概念列表（按优先级排序）:
        {WEAKNESS_LIST}

        # 规划原则
        1. 每个概念分配 1-3 个 15-45 分钟的学习活动
        2. 同一天内不超过 {MAX_ACTIVITIES} 个活动，避免认知过载
        3. 高优先级概念优先安排在前期
        4. 同一概念的"学→练→测"活动间隔 1-2 天（间隔效应）
        5. 每天末尾预留 5-10 分钟回顾已学内容

        # 活动类型
        - READ_NOTE: 阅读考点速记笔记（15-25分钟）
        - REVIEW_CARDS: 复习闪卡（10-20分钟）
        - TAKE_QUIZ: 做章节测验（20-40分钟）
        - PRACTICE_WRITE: 申论/简答练习（30-45分钟）

        # 输出 JSON
        { "days": [{ "dayIndex": 1, "items": [{...}] }] }
        """;

    public LearningPlan plan(AgentState state) { ... }
}
```

### 3.5 前端呈现

在现有 `AgentRecommendationCard` 下方新增 **"N 日学习计划"** 时间轴卡片：

```
┌─────────────────────────────────────────┐
│ 📋 7 日学习计划                  第1天   │
│                                         │
│ Day 1 ━━━━━━━━━━━━━━━━━━━━━ 3 个任务   │
│   ├─ 📖 行政处罚 · 考点速记 (20min)      │
│   ├─ 🃏 行政许可 vs 行政强制 闪卡 (15min) │
│   └─ ✏️ 行政复议 章节测验 (30min)        │
│                                         │
│ Day 2 ━━━━━━━━━━━━━━━━━━━━━ 2 个任务   │
│   ├─ 📖 行政诉讼管辖 · 考点速记 (25min)   │
│   └─ 🃏 行政复议前置 闪卡复习 (10min)     │
│                                         │
│ Day 3 ━━━━━━━━━━━━━━━━━━━━━ 3 个任务   │
│   ...                                  │
└─────────────────────────────────────────┘
```

点击任务可直接跳转到对应学习活动（笔记页面/闪卡页面/测验页面）。

---

## 4. Phase 3: 自适应教练智能体（Adaptive Coach）

### 4.1 定位

将当前**一刀切的生成逻辑**升级为**基于学习者能力的自适应系统**。自适应教练在三个维度运作：

### 4.2 子模块

#### 4.2a 自适应测验 (Adaptive Quiz Engine)

```
当前: 固定难度分布（basic + application 混合）
目标: 基于 IRT (项目反应理论) 的难度自适应

流程:
  1. 初始题: 从 concept_mastery 读取初始能力估计 θ₀
  2. 选题策略: 选择难度最接近当前 θ 估计值的题目
     - 答对 → θ 上升 → 下一题更难
     - 答错 → θ 下降 → 下一题更简单
  3. Fisher 信息量最大化选题
  4. 终止条件: θ 估计标准误 < 0.3 或 达到最大题数

新增:
  - quiz_items.difficulty_irt DECIMAL(4,3)  -- IRT 难度参数
  - quiz_items.discrimination DECIMAL(4,3)  -- 区分度参数
  - quiz_items.guessing DECIMAL(4,3)        -- 猜测参数
  - 自适应测验会话表 adaptive_quiz_sessions
```

#### 4.2b 自适应闪卡 (Adaptive Spaced Repetition)

```
当前: SM-2 算法 (固定 EF 初始值 2.5)
目标: 基于个人遗忘曲线的参数调优

增强:
  1. 个性化初始 EF: 基于 concept_mastery 为该概念的掌握度设置初始 EF
     - mastery > 0.8 → EF_init = 2.8
     - mastery < 0.4 → EF_init = 2.1
  2. 难度预标注: 生成闪卡时 LLM 预标注 difficulty (1-5)
     → 简单卡 (1-2) interval 增长更快
     → 困难卡 (4-5) 间隔更保守、更多短间隔重复
  3. 补学触发: 某概念下多张卡连续评"忘了" → 触发
     "建议先阅读考点速记" 提示 → 一键跳转笔记页面
```

#### 4.2c 智能干预 (Smart Intervention)

```
当学习者在同一天内:
  - 同一 deck 的测验正确率连续 3 次 < 50% → 暂停测验，
    推送"建议先复习闪卡或阅读考点笔记"干预卡片
  - 闪卡自评连续 5 张选择"忘了" → 推送"休息一下 
    或换个概念学习"建议
  - 同一概念反复错误 → 触发 Diagnostician 增量诊断
    (增量而非全量，仅分析该概念及其下游)
```

### 4.3 实现方式

```java
// 新增 InterventionAgent 集成到现有的 ToolRegistry
// 在 TutorAgentLoop 中添加 intervention 工具
register(new GetInterventionTool(interventionService));

// InterventionService
public Intervention check(Long userId, Long conceptId) {
    // 查询最近 N 次 quiz_attempts + flashcard_review_logs
    // 计算 frustration_score
    // 返回干预建议
}
```

---

## 5. Phase 4: 考试模拟智能体（Exam Simulator）

### 5.1 定位

从单章节测验升级为**全真模拟考试**，模拟目标考试的时间压力、题型分布、难度曲线。

### 5.2 核心功能

#### 5.2a 智能组卷引擎

```
输入:
  - 考试赛道 (ExamTrack)
  - 目标难度 (easy | medium | hard | adaptive)
  - 时间限制 (分钟)
  - 已掌握概念排除 (mastery > 0.9 的概念可选跳过)

组卷算法:
  1. 从 concept_mastery 获取各概念的掌握度分布
  2. 按 ExamTrack 的题型配额选题目:
     - 公基: 单选×50 + 多选×20 + 判断×30
     - 行测: 言语×40 + 数量×10 + 判断×35 + 资料×15 + 常识×20
     - 申论: 概括题×1 + 对策题×1 + 大作文×1
  3. 难度分布: 易 30% + 中 50% + 难 20%（模拟真实考试）
  4. 知识点覆盖: 优先覆盖低掌握度概念，保证覆盖面
  5. 时间分配: 按题型设置每部分建议用时
```

#### 5.2b 模拟考试界面

```
┌──────────────────────────────────────────────────┐
│  🏛️ 2026 公基模拟考试                     02:58:34│
│  ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━ │
│  进度: 23/100  │  第一部分: 单选 (23/50)          │
├──────────────────────────────────────────────────┤
│                                                    │
│  23. 下列关于行政处罚的说法，正确的是：              │
│                                                    │
│  ○ A. 行政处罚只能由行政机关实施                    │
│  ● B. 限制人身自由的行政处罚只能由法律设定           │
│  ○ C. 行政处罚的追诉时效统一为2年                   │
│  ○ D. 行政处罚决定书应当在宣告后当场交付            │
│                                                    │
│                    [上一题]  [下一题]  [交卷]        │
│                                                    │
│  ┌─────────────────────────────────────────────┐  │
│  │ 📊 答题卡: [1] [2] [3] ✓ [5] ... [100]     │  │
│  │           ●  ○  ○  ●  ○        ○          │  │
│  │  ✓=已答 ○=未答 ●=标记                        │  │
│  └─────────────────────────────────────────────┘  │
└──────────────────────────────────────────────────┘
```

#### 5.2c 考后分析报告

```
考试时间: 2026-07-28 14:00-17:00
总分: 72/100 (72%)
排名: 无排名数据（个人模拟）

┌─ 题型分析 ───────────────────────────────┐
│ 单选 38/50 (76%)  ████████████▌          │
│ 多选 12/20 (60%)  ██████████             │
│ 判断 22/30 (73%)  ███████████▋           │
└──────────────────────────────────────────┘

┌─ 知识点分析 ─────────────────────────────┐
│ ✅ 行政处罚 (90%) — 已掌握               │
│ ⚠️ 行政许可 (65%) — 需加强，混淆条件      │
│ ❌ 行政诉讼管辖 (40%) — 严重薄弱          │
│ ⚠️ 行政复议 (58%) — 前置条件记忆不清       │
└──────────────────────────────────────────┘

┌─ 时间分析 ───────────────────────────────┐
│ 总用时: 168min / 180min                  │
│ 单选均时: 1.2min/题 (建议 ≤1min)         │
│ 多选均时: 2.8min/题 (建议 ≤2min) ⚠️      │
│ 判断均时: 0.6min/题 (合理)               │
└──────────────────────────────────────────┘

┌─ 建议 ───────────────────────────────────┐
│ 1. 多选耗时过长，建议先排除明显错误选项     │
│ 2. 重点复习: 行政诉讼管辖 (P0)、行政许可 (P1)│
│ 3. 下次模考建议: 3天后 (保证遗忘+再学习循环) │
│ → [一键生成复习计划]                       │
└──────────────────────────────────────────┘
```

### 5.3 实现要点

- 新增 `exam_sessions` 表存储模拟考试记录
- 新增 `ExamSimulatorAgent` 继承 Agent 模式
- 组卷复用 `ChapterGenerateService` 的题目池 + 跨章节筛选逻辑
- 前端新增 `ExamSimulatorView` 组件（全屏模式、倒计时、答题卡）

---

## 6. Phase 5: 申论/写作批改智能体（Writing Coach）

### 6.1 定位

针对申论、英语作文、考研政治论述题等**主观题**，提供 AI 批改和提升建议。

### 6.2 批改维度

```
┌─────────────────────────────────────────────┐
│              写作批改报告                      │
│                                              │
│  【审题准确度】 ★★★★☆ (4/5)                   │
│  要点覆盖: 问题本质/原因/影响/对策 4个维度      │
│  缺失: 未涉及长远制度建设维度                  │
│                                              │
│  【结构逻辑】 ★★★☆☆ (3/5)                     │
│  总分结构清晰，但段落间过渡生硬                 │
│  建议: 使用"在此基础上→""进一步而言→"等连接词    │
│  第2段与第3段存在逻辑跳跃                      │
│                                              │
│  【论据质量】 ★★★★☆ (4/5)                     │
│  引用了十九大报告原文 ✅                       │
│  数据支撑不足 ⚠️（建议引用统计年鉴数据）         │
│                                              │
│  【语言表达】 ★★★☆☆ (3/5)                     │
│  公文语体基本准确                              │
│  高频词: "加强"出现7次（过度重复）             │
│  句式单一: 72%的句子以主语开头                 │
│                                              │
│  【字数规范】 ✅ 842字 / 800-1000字            │
│                                              │
│  【逐段批注】                                  │
│  第1段: "随着经济社会发展..." — 开篇过于模板化   │
│  第2段: ✓ 问题归纳准确                         │
│  第3段: ⚠️ 对策与问题不完全对应                 │
│  第4段: ✓ 总结呼应开头                         │
│                                              │
│  【范文参考】                                  │
│  (展示 AI 生成的同题范文，标注亮点)             │
└─────────────────────────────────────────────┘
```

### 6.3 实现方式

```java
// WritingCoachAgent — 内置结构化评分 + 逐段批注
// 使用 ExamPrompts 的 EXAM 系统人格（赛道适配）

@Component
public class WritingCoachAgent {
    // 申论批改 prompt (公考赛道)
    // 英语作文批改 prompt (考研赛道)
    // 政治论述题批改 prompt (考研政治赛道)

    public EssayFeedback evaluate(EssaySubmission essay, ExamTrack track) { ... }
}
```

### 6.4 前端交互

- 文本输入区（支持粘贴 + 手动输入）
- 一键"开始批改"按钮
- 批改报告卡片（按维度展开）
- 逐段高亮批注（原文标注 + 侧边批注面板）
- "参考范文"对比视图

---

## 7. Phase 6: 跨文档知识侦探智能体（Knowledge Detective）

### 7.1 定位

当前知识图谱是按文档独立生成的。侦探 Agent 负责**跨文档发现知识关联、矛盾、互补**，主动提醒学习者。

### 7.2 核心场景

#### 场景 1: 跨文档概念关联发现

```
学习者上传了 3 份文档:
  - doc_1: 行政法讲义
  - doc_2: 历年真题解析
  - doc_3: 法条汇编

侦探 Agent 发现:
  "行政许可" 概念在 doc_1 中有定义，在 doc_2 中有 7 道真题，在 doc_3 中有 12 条法条引用
  → 建议: 先读 doc_1 的定义+对比表 → 再读 doc_3 法条原文 → 最后做 doc_2 的真题

  新关联: doc_1 的 "行政许可的撤销与撤回" ⊆ doc_3 "行政许可法第8条、第69条"
  → 自动创建跨文档概念关联边
```

#### 场景 2: 知识缺口检测

```
基于 ExamTrack 的考点大纲，扫描所有已上传文档:

  考纲要求: 行政法 14 个考点
  已覆盖: 10 个  未覆盖: 4 个
  ⚠️ 缺失:
    - 行政协议诉讼 (考纲必考, 建议补充)
    - 规范性文件附带审查
    - 行政公益诉讼
    - 国家赔偿的计算标准

  → 推荐上传/搜索: "行政诉讼法司法解释 2024"
```

#### 场景 3: 矛盾发现

```
doc_1: "行政复议的申请期限为知道行政行为之日起 60 日内"
doc_2 (真题解析): "行政复议申请期限为 60 日，但法律规定超过 60 日的除外"

→ 标记为"需要辨析的概念"→ 生成「行政复议期限辨析卡」
```

### 7.3 实现方式

```java
@Component
public class KnowledgeDetectiveAgent {

    // 1. 跨文档概念聚类: 对不同文档的同名/近义概念做相似度匹配
    //    (利用 Milvus embedding 做语义去重 + 合并)
    public List<CrossDocConcept> clusterConcepts(Long userId) { ... }

    // 2. 考纲覆盖率分析: 对比 ExamTrack 考纲 vs 已上传文档的概念覆盖
    public CoverageReport analyzeCoverage(Long userId, ExamTrack track) { ... }

    // 3. 矛盾检测: 对合并后的概念，提取其在不同文档中的描述
    //    → LLM 判断是否存在矛盾/不一致
    public List<Contradiction> detectContradictions(Long userId) { ... }
}
```

---

## 8. Phase 7: 学习习惯优化智能体（Habit Coach）

### 8.1 定位

当前 `StatsDashboard` 已有丰富的数据看板（学习节奏热力图、成就、时间线），但缺少**主动的智能建议**。习惯教练智能体定期分析学习数据，给出行为层面的优化建议。

### 8.2 分析维度

```
┌──────────────────────────────────────────────┐
│          📊 你的学习周报 (7/21 - 7/27)         │
│                                               │
│  ┌─ 学习节奏 ────────────────────────────┐    │
│  │ 总学习时间: 8.5h (上周 7.2h ↑18%)      │    │
│  │ 最佳时段: 20:00-22:00 (效率最高)        │    │
│  │ 低效时段: 14:00-15:00 (正确率 ↓40%)    │    │
│  │ 建议: 下午时段改为闪卡复习或整理笔记     │    │
│  └────────────────────────────────────────┘    │
│                                               │
│  ┌─ 学习模式 ────────────────────────────┐    │
│  │ 测验偏好: 66% 时间在做题                │    │
│  │ ⚠️ 阅读/复习仅占 18%（偏低）            │    │
│  │ 建议: 做题前先花15分钟阅读考点速记       │    │
│  │ 先学后练的正确率比直接刷题高 23%         │    │
│  └────────────────────────────────────────┘    │
│                                               │
│  ┌─ 遗忘曲线分析 ────────────────────────┐    │
│  │ 你的最佳复习间隔: 2天（再认率最高）      │    │
│  │ 当前实际间隔: 平均 4.8天（偏长）        │    │
│  │ 建议: 缩短闪卡复习间隔至 2-3 天          │    │
│  │ 到期未复习: 47 张卡片 → [一键复习]      │    │
│  └────────────────────────────────────────┘    │
│                                               │
│  ┌─ 薄弱概念变化趋势 ────────────────────┐    │
│  │ 行政诉讼管辖: 40% → 58% ↑ +18% 🎉     │    │
│  │ 行政许可: 55% → 52% ↓ -3%（退步！）    │    │
│  │   → 上次复习: 12天前，建议立即复习      │    │
│  │ 行政复议: 70% → 78% ↑ +8%             │    │
│  └────────────────────────────────────────┘    │
└──────────────────────────────────────────────┘
```

### 8.3 实现方式

```java
@Component
public class HabitCoachAgent {

    // 每日凌晨 2:00 定时任务（@Scheduled）
    // 分析昨日学习数据，生成 DailyInsight
    @Scheduled(cron = "0 0 2 * * *")
    public void generateDailyInsights() { ... }

    // 每周一生成周报（对比上周）
    @Scheduled(cron = "0 0 3 * * MON")
    public void generateWeeklyReport() { ... }

    // 核心分析：
    // - 最佳学习时段（按小时聚合 quiz_attempts.correct_rate）
    // - 遗忘曲线拟合 (艾宾浩斯参数个性化估计)
    // - 学习模式偏差检测 (测验时间占比 vs 建议占比)
    // - 退步概念预警 (mastery_score 周环比下降 > 10%)
}
```

---

## 9. 基础设施增强

### 9.1 Agent 间通信总线

```
当前: 各 Agent 独立运行，无直接通信
目标: Agent 间通过状态总线松耦合通信

┌─────────────────────────────────────────────┐
│              AgentEventBus                   │
│  ┌─────────────────────────────────────┐    │
│  │ Diagnostician → 发布 DIAGNOSIS_DONE  │    │
│  │ Planner      → 订阅 DIAGNOSIS_DONE   │    │
│  │ Planner      → 发布 PLAN_CREATED     │    │
│  │ Coach        → 订阅 PLAN_CREATED     │    │
│  │ Simulator    → 发布 EXAM_COMPLETED   │    │
│  │ Diagnostician → 订阅 EXAM_COMPLETED  │    │
│  └─────────────────────────────────────┘    │
└─────────────────────────────────────────────┘

实现: Spring Event (同步) + RabbitMQ (异步, 复用已有基础设施)
```

### 9.2 长期记忆增强

```java
// 当前 LearnerMemoryService 已有基础实现
// 增强方向:

// 1. 概念级记忆 (已有 → concept_mastery)
//    - 掌握度 + 最近练习时间 + 错误模式

// 2. 行为级记忆 (新增)
//    - 最佳学习时段
//    - 偏好活动类型
//    - 每日可持续学习时长
//    - 容易分心的时段

// 3. 元认知记忆 (新增)
//    - 学习者对自己能力的认知准确度
//      实际正确率 vs 预期正确率 (confidence calibration)
//    - 高估/低估倾向
```

### 9.3 Agent 可观测性

```
- 每次 Agent 运行的 token 消耗追踪
- 每步延迟 (latency_ms) 记录
- Agent 决策路径可视化 (前端调试面板)
- 用户对 Agent 建议的采纳率
  (建议被点击/执行 → adopted; 建议被忽略 → ignored)
```

### 9.4 安全与权限

```
- 生成类 Agent (Planner/Simulator/Coach) 消耗 AI token 较多
  → 每日调用限额（按用户角色分级）
  → 管理端 AI 用量看板新增 Agent 分类
- 用户可控制:
  - 是否启用学习习惯分析 (隐私考虑)
  - 推送频率 (每日/每周/手动)
```

---

## 10. 实施路线图

```
Phase 1 ✅ (已完成)
  └─ DiagnosticianAgent + AgentOrchestrator 基础框架
     + TutorAgentLoop (ReAct工具调用)
     + AgentRecommendationCard 前端

Phase 2 🔨 (建议下一个迭代, 3-4周)
  └─ PlannerAgent (学习计划生成)
     + study_plans / study_plan_items 表
     + 前端学习计划时间轴组件
     + AgentEventBus 基础

Phase 3 🔮 (4-6周)
  └─ AdaptiveCoachAgent (自适应测验+闪卡+干预)
     + IRT 自适应选题引擎
     + 个性化 SM-2 参数优化
     + 智能干预卡片

Phase 4 🔮 (4-5周)
  └─ ExamSimulatorAgent (全真模考)
     + 智能组卷引擎
     + 模拟考试界面
     + 考后多维分析报告

Phase 5 🔮 (3-4周)
  └─ WritingCoachAgent (写作批改)
     + 申论批改 (公考)
     + 英语作文批改 (考研)
     + 逐段批注视图

Phase 6 🔮 (4-5周)
  └─ KnowledgeDetectiveAgent (跨文档侦探)
     + 跨文档概念聚类
     + 考纲覆盖率分析
     + 矛盾检测

Phase 7 🔮 (3-4周)
  └─ HabitCoachAgent (学习习惯优化)
     + 日/周洞察定时生成
     + StatDashboard 整合智能建议
     + 遗忘曲线个性化

基础设施 (与 Phase 各阶段并行)
  ├─ AgentEventBus (Phase 2+)
  ├─ 长期记忆增强 (Phase 3+)
  ├─ Agent 可观测性 (Phase 2+)
  └─ 安全与权限 (Phase 2+)
```

---

## 附录: 各智能体前置依赖

```
Diagnostician (✅)   ← quiz_attempts, concept_mastery, knowledge_concepts,
                         concept_relationships

Planner (Phase 2)    ← Diagnostician 输出, StudyProfile (examTrack, targetDate)

AdaptiveCoach (P3)   ← Planner 输出 (执行阶段), quiz_items 表,
                         Diagnostician 增量诊断

ExamSimulator (P4)   ← ChapterGenerateService (题目池),
                         ExamTrackRules (组卷配额), concept_mastery

WritingCoach (P5)    ← ExamPrompts (赛道人格), 主观题提交数据 (新表)

KnowledgeDetective(P6)← knowledge_concepts, concept_documents,
                         Milvus embedding (跨文档语义匹配)

HabitCoach (P7)      ← quiz_attempts, flashcard_review_logs,
                         concept_mastery (时序), StatsDashboard 数据
```
