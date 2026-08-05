# EduMerge 答题功能第二轮审查报告（系统/架构视角）

> 审查日期：2026-08-05（第二轮）
> 前置：第一轮 36 项细节 bug 已全部修复（见 `QUIZ-ANSWER-AUDIT-REPORT.md` 第八节）
> 本轮视角：跳出细节，从**统计口径、数据流转、跨模块一致性、长期运行、成本/安全**等大方向审查
> 严重度：🔴 严重（数据错误/逻辑漏洞）｜🟠 中等（体验/性能）｜🟡 轻微（长期/策略）

---

## 一、结论摘要

第一轮聚焦"单点 bug"，本轮发现 **11 个系统性问题**，其中 **3 个严重**：

1. 🔴 **attemptType=REVIEW 污染全部统计**（第一轮 #6 的真正遗留——只加了字段，没改查询）
2. 🔴 **模考续考题目顺序错乱**（selectBatchIds 不保证快照顺序）
3. 🔴 **模考报告 deckBreakdown N+1**（第一轮 #29 只修了错题本/薄弱度，漏了模考报告）

其余 8 项为中低问题（数据增长、续考时间口径、生成去重上限、掌握度同步等）。

---

## 二、严重问题（🔴）

### S1. attemptType=REVIEW 污染薄弱度/错题本/模考组卷统计
- **位置**：`QuizService.getWeakness()` / `getErrorBook()` / `ExamSimulatorService.getWeakDeckIds()`
- **现状**：`saveAttempt` 已写入 `attemptType=REVIEW`（错题回顾），但上述三个统计查询 **WHERE 条件均未过滤 `attemptType='QUIZ'`**，错题回顾记录被当作正式测验计入统计。
- **影响**：
  - 薄弱度热力图（`getWeakness`）：错题回顾答对会拉高 deck 正确率，掩盖真实薄弱点
  - 全局错题本（`getErrorBook`）：回顾记录的错误被重复计入 errorCount
  - 模考组卷（`getWeakDeckIds`）：薄弱 deck 识别被回顾记录干扰，组卷策略失准
- **根因**：第一轮 #6 只增加了字段区分，未同步修改统计 SQL，属于"改了一半"
- **修复**：三个查询的 LambdaQueryWrapper 加 `.eq(QuizAttempt::getAttemptType, "QUIZ")`；或统计时显式排除 REVIEW

### S2. 模考续考题目顺序错乱
- **位置**：`ExamSimulatorService.getById()` 第 225-228 行
- **现状**：续考（IN_PROGRESS）返回题目用 `quizMapper.selectBatchIds(new ArrayList<>(snapshot))`，MySQL `IN` 查询**返回顺序不保证与快照顺序一致**（通常按主键 id 升序）。
- **影响**：用户开始模考时题目是组卷后的随机顺序，续考后变成 id 升序，**前后顺序不一致**——体验受损，用户可能误以为题目变了
- **修复**：查回后按 `snapshot`（List 顺序）重排，如：
  ```java
  Map<Long, Quiz> map = quizzes.stream().collect(toMap(Quiz::getId, q -> q));
  quizzes = snapshot.stream().map(map::get).filter(Objects::nonNull).toList();
  ```

### S3. 模考报告 deckBreakdown N+1 查询
- **位置**：`ExamSimulatorService.buildReport()` 第 491-508 行
- **现状**：按 deck 分组后，**每个 deck 调一次 `cardDeckService.getById(deckId)`** 取标题。第一轮 #29 修了 `getErrorBook`/`getWeakness` 的 N+1，**漏了模考报告这里**。
- **影响**：模考题目跨 N 个 deck 时报告生成发 N 次查询；deck 越多越慢
- **修复**：`cardDeckMapper.selectBatchIds(byDeck.keySet())` 一次查回，建 id→title Map

---

## 三、中等问题（🟠）

### M1. 模考续考剩余时间用本地值，非服务端权威
- **位置**：`ExamSimulatorView.resumePendingExam` / `viewHistory`
- **现状**：恢复时 `saved?.remainingSeconds ?? calcRemainingSeconds(detail)` 优先用本地存的剩余时间。用户关页面 1 小时后续考，本地存的剩余（如 25:00）比服务端权威（`createdAt + timeLimit - now`，可能已为 0）大。
- **影响**：续考后倒计时比实际应有多，`deadlineRef` 基于此计算 → 用户获得超时豁免
- **修复**：`Math.min(saved?.remainingSeconds ?? Infinity, calcRemainingSeconds(detail))`，或直接以服务端权威为准

### M2. ErrorBookView 重做中途退出丢失已答对标记
- **位置**：`ErrorBookView.exitRetake`
- **现状**：`retakeMasteredRef` 只在 `retakeDone`（最后一题）时批量标记 mastered；中途 `exitRetake` 直接丢弃 ref，已答对的题未标记掌握。
- **影响**：用户重做一半退出，答对的题仍留在错题本，需重做
- **修复**：`exitRetake` 时若 `retakeMasteredRef.current.size > 0` 也批量提交

### M3. 生成去重 existingQuestions LIMIT 500
- **位置**：`QuizService.generate()` 调 `listByDocId`（LIMIT 500）
- **现状**：文档已有超 500 题时，`existingQuestions` 只取前 500，去重列表不完整。
- **影响**：题库大时 AI 可能重复生成已有题目（去重失效）
- **修复**：去重专用查询只 select `question` 字段 + 提高 LIMIT 或改 `DISTINCT` 投影

### M4. 掌握度本地与远端长期不一致
- **位置**：`ErrorBookView.persistMastered`（fire-and-forget）
- **现状**：`markQuizMastered` 失败静默，本地已标记但远端未同步；下次刷新 `merged = local ∪ backend`，本地标记保留，但跨设备不同步。
- **影响**：A 设备标记掌握，B 设备仍显示为错题
- **修复**：失败入待同步队列（localStorage），下次进入时重试；或改为 await + 失败回滚本地标记

### M5. getWeakDeckIds 每次组卷全量扫描 attempts
- **位置**：`ExamSimulatorService.getWeakDeckIds()`
- **现状**：每次创建模考都全量加载用户所有 `QuizAttempt` + 逐条 JSON 解析 answerDetails 统计 deck 正确率。
- **影响**：用户答题记录多时，组卷接口耗时明显
- **修复**：结果短时缓存（TTL 5-10 分钟，按 userId）；或物化 deck 正确率统计表

---

## 四、轻微/长期问题（🟡）

### L1. 数据增长与清理缺失
- `quiz_attempts.answer_details` JSON 越积越大（每次测验存全量题目快照），无归档/清理
- `exam_sessions` 的 ABANDONED 会话不清理（listHistory 过滤了但表里堆积）
- **影响**：长期运行表膨胀，统计查询变慢
- **修复**：加定时清理 job（如保留 90 天）；answerDetails 改存精简字段（quizId + selected + correct，不存题目全文）

### L2. AI 生成接口限流偏宽松
- **位置**：`RateLimitFilter`（全局 120 次/分钟按 IP）
- **现状**：`/quizzes/generate`、`/flashcards/generate`、`/exam/sessions` 走全局限流，无专门配置。AI 生成单次几秒，120/min 实际并发不高，但恶意调用仍可消耗配额。
- **影响**：AI 成本风险（非功能 bug）
- **修复**：生成类端点单独限流（如 10 次/分钟按用户）

### L3. 前后端 scorePercent 精度不一致
- **位置**：服务端 `rescore` 保留一位小数（83.3），前端提交时整数（83），前端历史显示未格式化小数
- **影响**：历史记录显示 `83.3%` 不统一（轻微 UI）
- **修复**：前端统一 `Math.round` 显示，或后端也取整

### L4. 模考跨文档 deckBreakdown 跨用户deck标题查询
- **位置**：`buildReport` 用 `cardDeckService.getById(deckId)` 不校验 deck 归属
- **现状**：模考组卷池已通过 `documentService.verifyOwnership` 校验文档归属，deck 属于该用户的文档，安全。但报告里 deck 标题查询无二次校验——若 deck 被删（`getById` 返回 null）显示"未知知识点"。可接受。

---

## 五、与第一轮的关系

| 本轮问题 | 与第一轮关系 |
|---|---|
| S1（统计污染） | 第一轮 #6 声称修复但只改字段、未改查询——**真正遗留** |
| S3（报告 N+1） | 第一轮 #29 修了错题本/薄弱度 N+1，**漏了模考报告** |
| M2（重做退出丢失） | 第一轮未提及 |
| M3（去重上限） | 第一轮未提及（LIMIT 500） |
| M4（掌握度同步） | 第一轮提过 fire-and-forget，未修 |
| M5（getWeakDeckIds 全量扫描） | 第一轮 #29 相关，未优化 |
| S2、M1、L1-L3 | 本轮新发现 |

---

## 六、修复优先级建议

**P0（建议立即修）**
- S1：三个统计查询加 `attemptType='QUIZ'` 过滤（改动小，影响数据准确性）
- S2：续考题目按快照顺序重排（改动小，体验直接改善）
- S3：模考报告 deckBreakdown 批量查（改动小，性能提升）

**P1（近期修）**
- M1：续考剩余时间取 min（本地 vs 服务端）
- M2：exitRetake 批量提交已答对标记
- M3：生成去重查询改 select question + 提高 LIMIT

**P2（按需/长期）**
- M4/M5：掌握度同步策略 / getWeakDeckIds 缓存
- L1-L3：数据清理 job / 限流配置 / 精度统一

---

## 七、修复状态（2026-08-05 已实施）

前端 `tsc --noEmit` 通过、后端 `mvn compile` 通过、vitest 与基线一致。

| 编号 | 修复内容 | 涉及文件 | 状态 |
|---|---|---|---|
| S1 | 统计查询加 `attemptType='QUIZ'` 过滤（getWeakness/getErrorBook/getWeakDeckIds） | `QuizService.java`、`ExamSimulatorService.java` | ✅ |
| S2 | 续考题目按组卷快照顺序重排（parseSnapshot 改 List 保留顺序） | `ExamSimulatorService.java` | ✅ |
| S3 | 模考报告 deckBreakdown 改 `selectBatchIds` 批量查标题（消除 N+1） | `ExamSimulatorService.java` | ✅ |
| M1 | 续考剩余时间取 min（本地值 vs 服务端权威），防超时豁免 | `ExamSimulatorView.tsx` | ✅ |
| M2 | 重做中途退出 `exitRetake` 也批量提交已答对标记 | `ErrorBookView.tsx` | ✅ |
| M3 | 生成去重专用查询 `listExistingQuestions`（select question + LIMIT 2000） | `QuizService.java` | ✅ |
| M4 | 掌握标记失败入待同步队列（localStorage），进入错题本自动重试 | `ErrorBookView.tsx` | ✅ |
| M5 | getWeakDeckIds 按 userId 5 分钟缓存（减少组卷全量扫描） | `ExamSimulatorService.java` | ✅ |
| L2 | 生成类端点限流 10 次/分钟；限流 key 改为 method+path，避免 GET 误伤 | `RateLimitFilter.java` | ✅ |
| L3 | 前端历史得分显示统一 `Math.round` | `QuizView.tsx` | ✅ |

**未修复（保留，需产品/架构决策）**：
- L1 数据增长与清理：`quiz_attempts.answer_details` 归档、`exam_sessions` ABANDONED 清理——涉及删除用户数据策略，需产品确认保留周期后再做定时任务
- L4 模考跨文档 deck 标题无二次归属校验：已通过组卷池 `verifyOwnership` 保证安全，保留现状

---

## 附：审查方法说明

本轮采用"大方向"视角，重点检查：
1. **数据流转一致性**：attemptType 字段加入后，下游所有消费者（统计/组卷/报告）是否同步适配
2. **查询顺序保证**：selectBatchIds / IN 查询的顺序假设
3. **N+1 全面排查**：不只看错题本，还看模考报告路径
4. **跨设备/跨会话一致性**：本地缓存与远端权威的口径
5. **长期运行**：数据增长与清理
6. **成本/安全**：AI 配额限流
