# 学习计划(Planner)设计文档 — 最小版

> 来源: 考研教师视角评估 P1 项 —「有诊断没有处方,医生只体检不开药」
> 目标: 从「被动响应(到期卡+错题)」升级为「主动规划(N 日任务清单)」
> 最小版范围: 薄弱点 + 到期卡 + 考期倒计时 → LLM 生成 N 日学习计划,任务可勾选完成

## 1. 用户流程

```
个人中心看板(StatsDashboard)新增「学习计划」卡片:
  ├─ 无计划时: 说明文案 + 「生成学习计划」按钮(可设定 每日时长 / 天数 / 目标日期)
  ├─ 生成中: 阶段叙事 loading
  ├─ 有计划时: 按天分组时间轴, 今天高亮置顶, 任务可勾选「完成」
  │    每项: 活动类型图标(📖读笔记/🃏闪卡/✏️测验/✍️论述) + 标题 + 预计分钟 + 完成勾
  └─ 操作: 重新生成 / 删除计划
```

## 2. 数据库(migration_009_study_plan.sql)

```sql
USE edumerge;

CREATE TABLE IF NOT EXISTS study_plans (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '用户ID',
    title VARCHAR(200) DEFAULT NULL COMMENT '计划标题',
    target_date DATE DEFAULT NULL COMMENT '目标考试日期',
    daily_minutes INT DEFAULT 60 COMMENT '每日计划时长(分钟)',
    days INT DEFAULT 7 COMMENT '计划天数',
    status VARCHAR(16) DEFAULT 'ACTIVE' COMMENT 'ACTIVE|COMPLETED',
    plan_json JSON COMMENT '完整计划JSON备份',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted TINYINT DEFAULT 0,
    INDEX idx_plan_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学习计划';

CREATE TABLE IF NOT EXISTS study_plan_items (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    plan_id BIGINT NOT NULL COMMENT '计划ID',
    day_index INT NOT NULL COMMENT '第几天(1-based)',
    sort_order INT DEFAULT 0 COMMENT '当天排序',
    doc_id BIGINT DEFAULT NULL COMMENT '关联文档ID(可空)',
    concept_name VARCHAR(128) DEFAULT NULL COMMENT '概念/考点名',
    activity_type VARCHAR(32) NOT NULL COMMENT 'READ_NOTE|REVIEW_CARDS|TAKE_QUIZ|WRITE_ESSAY',
    title VARCHAR(200) NOT NULL COMMENT '任务标题',
    estimated_minutes INT DEFAULT 15 COMMENT '预计分钟',
    status VARCHAR(16) DEFAULT 'PENDING' COMMENT 'PENDING|DONE|SKIPPED',
    completed_at DATETIME DEFAULT NULL,
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    deleted TINYINT DEFAULT 0,
    INDEX idx_plan_item (plan_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学习计划任务';
```

(不用外键 — 与 card_decks 一致, 应用层级联删除)

## 3. API 契约

| 方法 | 路径 | 请求 | 响应 |
|---|---|---|---|
| POST | /study-plan/generate | {dailyMinutes?, days?, targetDate?, docIds?} | Result<StudyPlanResponse> |
| GET | /study-plan | - | Result<StudyPlanResponse | null> (当前 ACTIVE 计划) |
| PUT | /study-plan/items/{id} | {status: DONE\|SKIPPED\|PENDING} | Result<Void> |
| DELETE | /study-plan | - | Result<Void> (删除计划+级联删任务) |

StudyPlanResponse:
```json
{
  "id": 1, "title": "7 日学习计划", "targetDate": "2026-12-19", "dailyMinutes": 60,
  "days": 7, "createdAt": "...",
  "items": [
    {"id": 1, "dayIndex": 1, "docId": 5, "conceptName": "行政复议", "activityType": "REVIEW_CARDS",
     "title": "复习「行政复议」闪卡 15 张", "estimatedMinutes": 15, "status": "DONE", "completedAt": "..."}
  ]
}
```

生成参数默认值: dailyMinutes=60, days=7, targetDate 取用户最近文档的 exam_date(可选)。

## 4. 后端实现要点

- `entity/StudyPlan.java` + `entity/StudyPlanItem.java` + 两个 Mapper(仿 Quiz/QuizMapper, @TableLogic)
- `ai/AiStudyPlannerGenerator.java` extends AiGeneratorBase:
  - 入参: userId 学习数据聚合 Map + 参数(见下)
  - **数据聚合**(在 Service 层做, 生成器只收结构化输入), 已确认的方法签名:
    1. 文档列表: `DocumentService.listByUserId(userId)` (只取非归档)
    2. 薄弱项: 对每个文档调 `QuizService.getWeakness(docId)` → 取 accuracyRate < 80 的项, 用 `CardDeckService.getById(deckId).getTitle()` 补 deckTitle; 再取 `QuizService.getErrorBook(docId)` 前 3 条(question 截断 50 字)作高频错题
    3. 到期闪卡: `FlashcardService.listDueCards(docId)` 取 count(注意 listByDocId 在第 55 行, listDueCards 在第 274 行)
    4. 目标日期: documents.exam_date 的最大值(无则 null, prompt 中"距今 N 天"部分省略)
  - Prompt(规划师人格, 输出 JSON):
    ```
    你是 EduMerge 学习规划师。基于以下学习数据生成 {days} 日学习计划:
    # 输入
    - 目标考试日期: {TARGET_DATE}(距今 {DAYS_LEFT} 天)
    - 每日可用时间: {DAILY_MINUTES} 分钟
    - 学习数据: 薄弱知识点(按严重度排序, 含所属文档)、到期闪卡、已有文档
    # 规划原则
    1. 高优先级: 薄弱知识点 → 需复习的到期卡 → 其余
    2. 每项任务 10-30 分钟, 每天总时长 ≤ {DAILY_MINUTES} 分钟
    3. 每天 2-5 个任务, 避免认知过载
    4. 同一知识点的"学→练→测"间隔 1-2 天(间隔效应)
    5. 任务标题具体可执行(如 "复习「行政强制」错题 5 道"), 必须引用文档标题或知识点名
    6. 最后一天安排整体回顾
    # 活动类型
    READ_NOTE(读笔记/教材回顾, 15-25分钟) | REVIEW_CARDS(复习闪卡, 10-20分钟) | TAKE_QUIZ(章节测验, 20-40分钟) | WRITE_ESSAY(论述题练习, 20-40分钟)
    # 输出
    仅输出合法 JSON, 不要 markdown 包裹:
    {"title": "7 日学习计划", "days": [{"dayIndex": 1, "items": [{"title": "...", "activityType": "READ_NOTE", "estimatedMinutes": 20, "docId": 5, "conceptName": "..."}]}]}
    ```
  - 铁律: 任务必须来自输入数据(文档标题/知识点), 禁止编造; docId 只能引用传入文档集合
- `service/StudyPlanService.java`: generate(参数) → 聚合数据 → LLM → 解析(extractJsonObject + objectMapper)→ 事务: 删旧计划+items → 插新计划+items; getCurrent(); updateItemStatus(id, status) 校验归属; delete()
- `controller/StudyPlanController.java`: 4 个端点, 所有操作按 SecurityUtils.getCurrentUserId() 归属校验
- 无计划时 GET 返回 Result.success(null)(前端处理空态)

## 5. 前端实现要点

- `lib/api.ts`: StudyPlanItem/StudyPlanResponse 类型 + generateStudyPlan/getStudyPlan/updateStudyPlanItem/deleteStudyPlan
- 新建 `components/StudyPlanPanel.tsx`(自包含组件, 嵌入 StatsDashboard):
  - Props: {onContextChange?}
  - 状态: loading(拉取)/generating/generatingStage
  - 无计划: 卡片式空态(图标 CalendarRange + "AI 生成 N 日学习计划,把薄弱点和到期复习排进每天" + 设置行(每日时长 select 30/60/90/120 + 天数 select 3/5/7/14)+ 生成按钮)
  - 生成中: GenerationProgress 复用(phases: ["分析薄弱点","编排每日任务","应用间隔效应","生成计划"]), AbortController 取消(遵循 CLAUDE.md 三重防护)
  - 有计划: 按 dayIndex 分组; 今天的组默认展开 + 高亮 border-primary/30; 其他天折叠(ChevronDown); 每组标题 "第 N 天" + 当天总分钟 + 完成度(2/5); 任务行: 完成勾(CheckCircle2 可点击切换 → 调 API + 本地乐观更新)/ 类型图标(📖🃏✏️✍️ 或 lucide 图标映射)+ 标题 + 分钟
  - 操作: 底部 「重新生成」+「删除计划」(useConfirmDialog)
  - 视觉遵循 DESIGN.md: 卡片圆角 2xl、克制配色、图标与现有面板一致
- `components/StatsDashboard.tsx`: 在合适位置(建议「今日待办」下方或「今日学习」下方)渲染 `<StudyPlanPanel />` — 最小侵入: 顶部 import + 一个 <div> 插入点
- 移动端 dashboard 同享该组件

## 6. 验证

- 后端 mvn compile; 前端 npx tsc --noEmit
- 手工: 个人中心 → 生成计划 → 时间轴渲染 → 勾选完成 → 刷新持久化 → 重新生成/删除
