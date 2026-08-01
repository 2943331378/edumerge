# 全真模考(Exam Simulator)设计文档

> 来源: 考研教师视角评估 P2 项 —「冲刺期缺全真模考」
> 目标: 章节测验之上加"整卷组卷 + 限时 + 答题卡 + 考后分析", 模拟考场状态
> 首版: 全屏答题卡版(用户已确认)

## 1. 用户流程

```
测验区域(QuizView 头部)新增「全真模考」按钮 → 配置弹层(题量 10/20/30 + 时长 15/30/45 分钟)
  → 创建会话 → 全屏考试界面:
     顶部: 返回(确认放弃) + 标题 + 倒计时(MM:SS, 最后 5 分钟变红)
     中部: 题目卡(单选/多选/判断/填空 复用 QuizView 的选项渲染逻辑)
     底部: 上一题/下一题 + 标记本题(Toggle)
     右侧/底部抽屉: 答题卡(题号网格: 已答=绿/标记=琥珀/未答=灰/当前=赤陶描边) + 交卷按钮
  → 交卷(未答题数确认) → 保存成绩 → 五维报告
     ① 总分环 + 正确率
     ② 题型正确率条形图(单选/多选/判断/填空)
     ③ 知识点正确率(按 deck, 绿黄红色阶)
     ④ 薄弱知识点清单(错误次数排序, 展开看解析)
     ⑤ 建议(规则生成: 低于60%的题型→建议练习; 错题→建议错题本重做)
  → 「再考一次」/「返回」
```

## 2. 数据库(migration_010_exam_sessions.sql)

```sql
USE edumerge;

CREATE TABLE IF NOT EXISTS exam_sessions (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '用户ID',
    title VARCHAR(200) DEFAULT NULL COMMENT '模考标题',
    exam_track VARCHAR(40) DEFAULT NULL COMMENT '考试赛道',
    total_questions INT DEFAULT 0 COMMENT '总题数',
    time_limit_minutes INT DEFAULT 30 COMMENT '限时(分钟)',
    answers_json JSON COMMENT '作答JSON [{quizId, selected, correct}]',
    score_percent DECIMAL(5,2) DEFAULT 0 COMMENT '正确率 0-100',
    report_json JSON COMMENT '考后分析报告JSON',
    status VARCHAR(16) DEFAULT 'IN_PROGRESS' COMMENT 'IN_PROGRESS|SUBMITTED',
    submitted_at DATETIME DEFAULT NULL,
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    deleted TINYINT DEFAULT 0,
    INDEX idx_exam_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='模拟考试会话';
```

(题目不冗余存 — 提交时 answer_details 存 quizId 列表, 报告按 quiz 表 join 生成, 题被删则跳过)

## 3. API 契约

| 方法 | 路径 | 请求 | 响应 |
|---|---|---|---|
| POST | /exam/sessions | {docIds?: Long[], count?: int(10-50), minutes?: int(10-90)} | Result<ExamSessionResponse> |
| GET | /exam/sessions/{id} | - | Result<ExamSessionResponse> (题目全量, 作答可空) |
| POST | /exam/sessions/{id}/submit | {answers: [{quizId, selected}]} | Result<ExamSessionResponse> (scorePercent + report 就绪) |
| GET | /exam/sessions | ?limit=10 | Result<ExamSessionResponse[]> (历史, 不含题目) |
| DELETE | /exam/sessions/{id} | - | Result<Void> |

ExamSessionResponse:
```json
{
  "id": 1, "title": "全真模考 · 30 题 · 30 分钟", "examTrack": null,
  "totalQuestions": 30, "timeLimitMinutes": 30,
  "quizzes": [ {QuizItem字段 + id/quizType/difficulty/options/answer/explanation/...} ],  // 仅 GET /{id} 返回
  "answers": [ {"quizId": 3, "selected": "B", "correct": true} ],  // submit 后返回
  "scorePercent": 76.67, "report": { ... }, "status": "SUBMITTED", "submittedAt": "...", "createdAt": "..."
}
```

report JSON:
```json
{
  "typeBreakdown": [{"type": "SINGLE", "label": "单选", "correct": 18, "total": 20, "rate": 90.0}],
  "deckBreakdown": [{"deckId": 2, "deckTitle": "行政法基础", "correct": 5, "total": 8, "rate": 62.5}],
  "weakQuizzes": [{"quizId": 9, "question": "...", "correctAnswer": "...", "yourAnswer": "A", "explanation": "..."}],
  "suggestions": ["单选正确率 90%...", "「行政法基础」掌握度偏低(62.5%), 建议重做该组错题", ...]
}
```

## 4. 后端实现要点

- `entity/ExamSession.java` + `mapper/ExamSessionMapper.java`(仿 Quiz/QuizMapper)
- `service/ExamSimulatorService.java`:
  - `create(userId, docIds, count, minutes)`: 
    1. 取该用户可见文档的题目池: docIds 为空 → 该用户全部文档的 quizzes(Mapper 联查或逐个 listByDocId + 去重); 否则限定 docIds
    2. 只取 ACTIVE 题; 按难度分组(easy=1-2/medium=3/hard=4-5, difficulty 空归 medium)
    3. 组卷: 题型配额均匀化(每种题型尽量覆盖)+ 难度分布 3/5/2 + **薄弱优先**(按 quiz_attempts 聚合的 deck 正确率, 低正确率 deck 的题优先入选, 用 shuffle+加权或简单规则: 先取低正确率 deck 题的一半配额, 剩余随机)
    4. 目标题量: min(count, 池大小), 随机抽题; 池不足时用全部
    5. 标题 "全真模考 · {n} 题 · {m} 分钟"; 插 exam_sessions (IN_PROGRESS)
    6. 返回 session + quizzes(不带 answer 隐藏? 不 — 本地做题需要判分, answer 给前端本地判分; 提交后端重新判分)
  - `submit(sessionId, userId, answers)`: 校验归属 + IN_PROGRESS; 逐题判分(correct = answer 匹配, 多选用逗号排序比较); 算 scorePercent; 组 report(题型/知识点按 deck 聚合, weakQuizzes = 答错的题 join quiz 表, suggestions 规则生成: 题型 rate<60% → "「单选」正确率偏低(55%), 建议专项练习"、deck rate<60% → "「X」掌握度偏低, 建议重做该组错题"、score≥85 → "表现优秀, 可挑战更高难度"; 0 条时给兜底 "本次模考整体表现良好, 保持复习节奏"); 更新 status=SUBMITTED + submittedAt; 保存 answers_json; 返回
  - `getById`/`listHistory(userId, limit)`(不含 quizzes)/`delete`(归属校验)
- `controller/ExamController.java`: 4 端点, 归属校验(先查 session 行校验 userId)
- **注意**: answers_json 存 JSON 字符串; report_json 同样; DTO 层转对象给前端(在 response 里直接返回 report 对象 — 需要 Jackson 解析后放 Map 或复用 report 类)

## 5. 前端实现要点

- `lib/api.ts`: ExamSessionResponse 等类型 + createExamSession/getExamSession/submitExamSession/listExamSessions/deleteExamSession
- 新建 `components/ExamSimulatorView.tsx`:
  - 两个阶段: `config`(配置卡片: 题量/时长选择 + 说明 + 开始)/ `exam`(考试界面)/ `report`(报告)
  - **exam 界面**: fixed inset-0 z-50 bg-background(全屏, 不进主页面滚动), 顶部 bar(返回=确认放弃 AlertDialog + 标题 + 倒计时), 题目渲染**复用 QuizView 的选项渲染风格**(单选/多选/判断/填空 — 允许把 QuizView 中的判分渲染抽成可复用的小函数/组件, 或直接复制核心渲染逻辑, 优先抽复用)
  - 倒计时: useEffect interval, 归零自动交卷(toast "时间到,已自动交卷"); 最后 5 分钟红色
  - 答题卡: 题号网格(已答绿/标记琥珀/当前赤陶描边), 移动端底部横向滚动条或 grid, 桌面右侧固定面板; 标记按钮(Toggle 状态)
  - 交卷: 未答 n 题确认(useConfirmDialog); 提交后进入 report
  - **report**: 总分环(ProgressRing 风格仿 StatsDashboard, 色阶)+ 题型条形图(简单 div 宽度百分比, 不用图表库)+ 知识点(deck)列表 + 错题回顾(答错的题: 题目+你的答案+正确答案+解析, 折叠)+ 建议列表 + 「再考一次」「返回测验」按钮
  - AbortController: 创建会话请求可取消(遵循 CLAUDE.md 三重防护)
  - 移动端: 答题卡用底部抽屉(固定 bottom bar), 全屏布局自适应
- `components/QuizView.tsx`: 头部「全真模考」按钮(primary 或 brand 配色, 区别于错题本/主观题)+ showExam state + 切换渲染 ExamSimulatorView(注意 ExamSimulatorView 是全屏 fixed 覆盖, 渲染在 QuizView return 里即可)
- 配置默认: 题量 20, 时长 30

## 6. 验证

- 后端 mvn compile; 前端 npx tsc --noEmit
- 手工: 有测验题的文档 → 全真模考 → 答题/标记/倒计时 → 交卷 → 报告渲染 → 历史列表 → 删除
