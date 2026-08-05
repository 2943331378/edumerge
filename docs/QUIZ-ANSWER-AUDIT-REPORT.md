# EduMerge 答题功能模块全面审查报告

> 审查日期：2026-08-05
> 审查范围：测验（QuizView / QuizController / QuizService）、全真模考（ExamSimulatorView / ExamSessionController / ExamSimulatorService）、学习卡片（FlashcardView）、错题本（ErrorBookView）、进度持久化（progressStorage / useSessionState）、API 层（api.ts）
> 严重度定义：🔴 严重（数据错误/可作弊/功能不可用）｜🟠 中等（边界缺陷/体验受损）｜🟡 轻微（体验瑕疵/潜在风险）

---

## 一、结论摘要

整体架构（分层组织、进度恢复、前后端双判分、模考会话化）方向正确，但存在 **5 个必须优先修复的严重问题**：

| # | 严重问题 | 一句话描述 |
|---|---------|-----------|
| 1 | 🔴 测验成绩完全信任客户端 | `POST /quizzes/attempts` 的分数/判分结果由前端提交，服务端不重算，可伪造满分，并污染薄弱度/错题本统计 |
| 2 | 🔴 模考交卷可作弊 | 服务端不校验提交的题目是否覆盖会话全部题目，只统计"提交了的题"，可只交会做的题刷满分 |
| 3 | 🔴 模考创建时正确答案下发给前端 | `createExamSession` 响应含 `answer` 字段，"全真"模考形同虚设 |
| 4 | 🔴 前后端判分规则不一致 | 填空判分：前端保留空格、后端删除全部空白，同一答案在测验和模考中结果可能相反 |
| 5 | 🔴 模考无中断恢复 | 刷新/误关页面即全丢，服务端遗留大量 IN_PROGRESS 垃圾会话，且无"继续考试"入口 |

其余 20+ 个中低问题分布在边界处理、状态管理、错误处理、性能四类，详见下文。

---

## 二、答题流程逻辑

### 🔴 1. 判分规则前后端不一致（填空/单选）
- **位置**：前端 `QuizView.tsx:55-59`、`ErrorBookView.tsx:50-54`；后端 `ExamSimulatorService.java:447-452`
- **原因**：前端 `isAnswerMatch` 的归一化是 *trim + 去标点 + 合并空格*（`\s+`→单空格）；后端 `normalizeForCompare` 是 *trim + 去标点 + 删除全部空白*（`\p{P}\p{S}\s` 全删）。
- **影响**：答案含空格时结果相反。例：answer=`JVM 内存模型`，用户输入 `JVM内存模型`——前端判**错**、后端判**对**。同一用户在"测验"（前端判分）与"全真模考"（后端判分）中，对同一题结果不同，数据互相矛盾。
- **修复**：将判分归一化抽为单一共享规则（建议统一为删除空白，即对齐后端宽松规则），前端引入同一实现（如共享 util 模块 + 单测）；判断题/SINGLE 也用 `trim` 后比较而非全等（前端 `QuizView.tsx:437` 用 `selected === quiz.answer`，后端用 `equalsIgnoreCase+trim`）。

### 🔴 2. 测验成绩完全信任客户端提交
- **位置**：`QuizController.java:71-75`、`QuizService.java:212-229`
- **原因**：`saveAttempt` 直接接收前端传来的 `correctCount` / `scorePercent` / `answerDetails` 入库，无服务端重判分。
- **影响**：抓包改请求即可伪造满分记录；`getWeakness`（薄弱度热力图）、`getErrorBook`（错题本）、模考组卷的 `getWeakDeckIds` 全部基于这批数据，统计被系统性污染。
- **修复**：`saveAttempt` 由服务端按 `answerDetails` 里的题目 + 数据库正确答案重判分，覆盖客户端提交的成绩字段；若判分逻辑与模考复用同一 `scoreOne`。

### 🔴 3. 模考交卷可作弊（未校验题目集合）
- **位置**：`ExamSimulatorService.java:101-179`
- **原因**：`submit` 只校验 `answers` 非空；`total` 统计的是"提交中能找到的题"，session 创建时下发的题目快照未保存、未比对。
- **影响**：恶意调用只提交会做的题（或任意自己题库的 quizId）即可让 `scorePercent` 逼近 100%；未作答的题不计入分母。
- **修复**：`create` 时把组卷的 quizId 列表写入 session 快照；`submit` 校验提交集合 ⊇ 快照集合、答案 quizId 必须在快照内；判分分母固定为快照长度，缺失作答计错。

### 🔴 4. 模考创建时正确答案下发给前端
- **位置**：`ExamSimulatorService.java:582-597`（`quizToMap` 返回 `answer`）
- **原因**：`createExamSession` 响应把正确答案随题目一起返回。
- **影响**："全真模考"场景下用户打开 DevTools 即可看到全部答案，模考失去测试意义。
- **修复**：考试阶段响应剥离 `answer`/`explanation`（交卷报告阶段再下发）；若前端需要即时反馈，可在交卷后用 `getExamSession` 取报告。

### 🟠 5. 自适应模式进度不持久化
- **位置**：`QuizView.tsx:243-253`（注释明确跳过 adaptive）、`285-297`
- **原因**：自适应顺序由 θ 动态决定，未做任何持久化。
- **影响**：答到一半刷新即全部丢失，θ 归零重来。
- **修复**：将 `adaptiveOrder` 的题目 id 序列 + `theta` + 已答记录一并持久化，恢复时重建顺序。

### 🟠 6. 错题回顾记录污染正式答题历史
- **位置**：`QuizView.tsx:734-744`
- **原因**：`handleReviewSubmit` 最后一题把"错题回顾"也写入 `saveQuizAttempt`（`totalQuestions=wrongQuizzes.length`），与完整测验记录同表同类型。
- **影响**：答题历史出现 3/5 这类回顾记录难以区分；薄弱度/错题本统计将"回顾答对"计入正确率，口径混乱。
- **修复**：attempt 增加 `attemptType`（`QUIZ` / `REVIEW`）字段，统计与历史展示时按类型过滤（弱项统计仅用 `QUIZ`）。

### 🟠 7. 回顾模式多选题无法多选
- **位置**：`QuizView.tsx:716-719`（`handleReviewSelect` 直接覆盖）
- **原因**：回顾模式选择逻辑未实现 toggle，MULTI 题每次点击只保留一个选项。
- **影响**：错题回顾里的多选题永远无法正确作答（只能单选中一个），判定必错。
- **修复**：复用 `handleSelect` 的多选 toggle 逻辑。

---

## 三、边界情况处理

### 🔴 8. 模考无中断恢复、无继续考试入口
- **位置**：`ExamSimulatorView.tsx:116-146`（状态全在内存）、`387-406`（退出即丢）、`174-187`（历史只读）
- **原因**：exam 阶段 `session/answersMap/remainingSeconds` 仅组件内存持有；刷新/崩溃/误关页面后 phase 回 config；服务端 session 停在 `IN_PROGRESS`，历史列表显示"未完成"，但 `viewHistory` 只读报告、没有 resume 能力。
- **影响**：做一半的模考全部作废；服务端堆积 IN_PROGRESS 垃圾数据。
- **修复**：① 前端把 `sessionId + answersMap + 剩余时间` 持久化到 localStorage，重新进入时恢复并 `getExamSession` 续考；② 服务端 `getById` 对 IN_PROGRESS 会话返回题目与 `submittedAt=null`，供前端续考；③ `handleExitExam`/删除记录时同步清理或置为 `ABANDONED`；④ 服务端加超时兜底：`createdAt + timeLimit` 已过期的 IN_PROGRESS 会话在查询时自动置为 ABANDONED，历史列表过滤。

### 🟠 9. 测验"已选未提交"的作答丢失
- **位置**：`QuizView.tsx:244-253`（只在 `answers` 变化时保存）
- **原因**：进度快照只含已提交的答案；用户选中当前题答案但未点提交就刷新/切走，该题作答丢失，恢复后需重选。
- **修复**：把当前题的 `selected`（未提交状态）一并纳入快照，恢复时还原。

### 🟠 10. 空答案/纯空格答案判定不一致
- **位置**：`QuizView.tsx:432`、`ExamSimulatorView.tsx:373/388/594`
- **原因**：填空题输入纯空格 `" "` 时 `selected` 为 truthy，可提交、可计为"已答"；交卷确认与答题卡也以非空串判定。
- **影响**：空白答案算"已作答"，答题卡显示误绿。
- **修复**：提交/已答判定统一用 `trim()` 后的非空判断；后端 `scoreOne` 对空白 selected 直接判错。

### 🟠 11. 模考倒计时后台节流导致超时不准确
- **位置**：`ExamSimulatorView.tsx:287-312`
- **原因**：`setInterval` 在页面切后台/标签休眠时被浏览器节流，倒计时变慢；超时自动交卷完全依赖前端计时。
- **影响**：实际可用时间超出设定；关页面后时间到也不会交卷。
- **修复**：改为基于目标时间戳计算剩余（`deadline = Date.now() + remaining*1000`，渲染时 `deadline - now`），并监听 `visibilitychange` 补偿；服务端 submit 时可选校验 `createdAt + timeLimit`。

### 🟠 12. 重复交卷竞态（双击 / 自动+手动并发）
- **位置**：`ExamSimulatorView.tsx:261-280`、`293-306`
- **原因**：前端 `submitting` 是 state，双击交卷或"倒计时归零自动交卷 + 用户同时手动交卷"时两次调用都可能读到 `submitting=false` 而并发发出；后端 `submit` 无锁，两个事务都通过 `IN_PROGRESS` 检查后互相覆盖。
- **修复**：前端加 ref 同步锁（`submittingRef`）；后端用原子更新 `UPDATE exam_session SET status='SUBMITTED' WHERE id=? AND status='IN_PROGRESS'`，影响行数为 0 即返回"已提交"。

### 🟠 13. 自动交卷副作用写在 setState updater 中
- **位置**：`ExamSimulatorView.tsx:294-306`
- **原因**：`setRemainingSeconds(prev => {... setTimeout(...)})` 在 updater 内执行 clearInterval + setTimeout 副作用；React StrictMode 下 updater 可能被调用两次。
- **影响**：开发模式/重放渲染下可能重复触发交卷回调。
- **修复**：把"时间到"判断移出 updater——在 effect 里用 ref 累计或比较 `deadline`，副作用放 effect 主体。

### 🟡 14. 空题库无空状态
- **位置**：`QuizView.tsx:710-712`（`totalItems = quizzes.length`）
- **原因**：deck 存在但题目为 0（生成异常/全被删）时直接进入答题视图。
- **影响**：显示 "1 / 0"、题干空白、按钮禁用，无任何提示。
- **修复**：`totalItems === 0` 时渲染空状态 + "去生成"引导。

### 🟡 15. 进度恢复对"题库已删题"处理粗糙
- **位置**：`QuizView.tsx:304-334`
- **原因**：恢复条件要求 `validAnswers.length === saved.answers.length`，题库删过题则整份丢弃重来。
- **影响**：用户重做已答部分，体验受损（数据量小时可接受）。
- **修复**：按 quizId 过滤后恢复剩余有效部分，idx 相应回退。

---

## 四、状态管理

### 🔴 16. 切换文档后 Quiz/Flashcard 状态残留
- **位置**：`QuizView.tsx:270`、`FlashcardView.tsx:344`（docId 变化只 `reloadDecks + setView("decks")`）
- **原因**：`quizzes/cards/answers/score/currentDeck` 等 state 未随 docId 重置；`handleExportCSV` 用残留数据导出。
- **影响**：切文档后点"导出"会导出**上一个文档**的题目/卡片（真实数据串扰）；顶部得分等 UI 残留。
- **修复**：docId 变化时重置全部答题/学习状态（或组件加 `key={docId}` 强制重建）。

### 🔴 17. 模考状态完全在内存（同 #8）
- 同第八条，合并修复。

### 🟠 18. 洗牌模式下"重要标记"UI 不同步
- **位置**：`FlashcardView.tsx:249-257`、`159-160`
- **原因**：`handleToggleImportant` 只更新 `cards`，但洗牌后渲染源是 `shuffledRef.current`（浅拷贝数组，元素仍是旧对象引用，更新后不同步）。
- **影响**：洗牌学习中切换重要标记，界面不刷新（需重新洗牌才生效）。
- **修复**：更新 `cards` 的同时同步更新 `shuffledRef.current` 中对应元素。

### 🟠 19. 到期复习共用 key=-1 的进度且永不消费
- **位置**：`FlashcardView.tsx:328-336`（保存）、`462-477`（due 复习 `currentDeck.id=-1`）、`355-365`（恢复只在 enterDeck）
- **原因**：due 复习以 `flashcardProgressKey(-1)` 写进度，跨文档互相覆盖；且恢复逻辑只存在于 `enterDeck`，due 模式从不读取 → 无用写入 + 潜在冲突。
- **修复**：due 模式不写进度（或使用 docId 维度独立 key）；或在 due 进入时也消费进度。

### 🟠 20. 异步请求竞态（快速切换 deck / 文档）
- **位置**：`QuizView.tsx:274-347`（enterDeck）、`255-267`（reloadDecks）、`ExamSimulatorView.tsx:157-167`（loadHistory）
- **原因**：并发请求无"请求序号/AbortController"校验，慢响应覆盖新选择。
- **影响**：快速点击两个 deck 后可能显示错误 deck 的题目列表。
- **修复**：请求携带递增 id，响应时仅当 id 为最新才 setState；或进入时 abort 前一个请求。

### 🟠 21. useSessionState 在 setState updater 中嵌套 setState
- **位置**：`useSessionState.ts:43-55`、`70-81`
- **原因**：`updateSessionCache` 在 `setActiveSession(updater)` 内调用 `setSessionCache`，updater 应纯函数；StrictMode 下可能双执行。
- **修复**：改为两个独立 setState（不嵌套），或合并为单一 reducer 状态。

### 🟡 22. 恢复的答题记录信任历史判定
- **位置**：`QuizView.tsx:306-321`
- **原因**：恢复时直接采用存档的 `correct` 布尔值；若题库被编辑（答案/选项改动），恢复后的记录与现状不符。
- **修复**：恢复时对存档答案按当前题库重判，或检测到题库变更时提示重置进度。

---

## 五、错误处理与容错

### 🔴 23. 服务端越权面：master 接口无归属校验
- **位置**：`QuizController.java:121-131`、`QuizService.java:390-408`
- **原因**：`markMastered` / `unmarkMastered` 仅按 quizId 操作，不校验题目归属；`saveAttempt` 的 `deckId` 也未校验是否属于传入 `docId`。
- **影响**：任意登录用户可操作任意题目（越权写）；伪造跨 deck 的答题记录污染统计。
- **修复**：master 接口复用 `verifyOwnership`；saveAttempt 校验 `deckId → docId` 一致性。

### 🟠 24. 交卷请求无输入上限校验
- **位置**：`SubmitExamRequest.java`（`ExamAnswerDto` 无校验）
- **原因**：`selected` 长度、answers 数组大小、quizId 重复均未限制。
- **影响**：超大请求体、重复题目刷分、超长文本（填空判分性能）。
- **修复**：`@Size` 限制 answers 与 selected；服务端按 quizId 去重（重复提交以后者为准或报错）。

### 🟠 25. 模考历史 limit 未设上限
- **位置**：`ExamSessionController.java:55`、`ExamSimulatorService.java:220`
- **原因**：`limit` 仅 `Math.max(1, limit)`，无上限 clamp。
- **影响**：传超大 limit 一次返回全量历史，接口性能风险。
- **修复**：clamp 至 `[1, 50]`。

### 🟠 26. 测验记录保存失败无重试
- **位置**：`QuizView.tsx:457-476`（先 clearProgress 再 save，失败即弃）
- **原因**：最后一题提交时先清本地进度、后异步保存；保存失败仅 toast，无重试、无队列。
- **影响**：网络抖动时整次测验记录丢失且无法补交。
- **修复**：保存成功后再清进度；失败时保留进度并提供"重试保存"入口（或提交队列）。

### 🟡 27. API 请求无统一超时
- **位置**：`api.ts:64-95`
- **原因**：除生成类接口外均无 AbortSignal 超时。
- **影响**：网络挂起时按钮长期 loading，无兜底。
- **修复**：request 内统一 `AbortSignal.timeout(30s)`（可对生成类接口放宽）。

### 🟡 28. 完成测验即触发 Agent 诊断，无节流
- **位置**：`QuizView.tsx:470-475`
- **原因**：每次完成都 fire-and-forget `POST /api/agent/plan`。
- **影响**：高频完成时后端产生重复诊断任务。
- **修复**：按用户/文档节流（如 10 分钟内一次），失败静默已 OK。

---

## 六、性能与体验

### 🟠 29. 错题本/薄弱度统计 N+1 与全量扫描
- **位置**：`QuizService.java:249-299`（getErrorBook 每错题一次 `getById`）、`306-372`（getWeakness 全量 attempts + 逐条 JSON 解析）、`ExamSimulatorService.java:376-421`（getWeakDeckIds 每次组卷全量加载）
- **影响**：文档题目多/历史记录多时接口耗时明显；组卷每次都重算薄弱度。
- **修复**：题目批量 `selectBatchIds`；attempts 统计改用物化统计表或增量缓存；薄弱度结果短时缓存（TTL 5-10 分钟）。

### 🟠 30. QuizView 计时器每秒全组件重渲染
- **位置**：`QuizView.tsx:198-207`
- **原因**：`setElapsedSeconds` 每秒触发整个组件重渲染（含题目卡、选项、导航）。
- **影响**：题量/选项多时不必要的渲染开销；弱网设备上可感知卡顿。
- **修复**：把计时显示抽成独立 memo 小组件（内部自计时），或渲染仅更新数字节点。

### 🟡 31. 答题历史接口无分页
- **位置**：`QuizController.java:77-81`、`QuizView.tsx:673`（前端只 `slice(0,10)`）
- **影响**：记录多时每次全量拉取。
- **修复**：后端支持 limit 参数。

### 🟡 32. 导出 CSV 立即 revoke URL
- **位置**：`QuizView.tsx:161-162`、`FlashcardView.tsx:183-184`
- **原因**：`a.click()` 后立即 `revokeObjectURL`，Safari/旧 Firefox 下可能下载失败。
- **修复**：`setTimeout(() => URL.revokeObjectURL(url), 1000)` 或 append 到 body 再移除。

### 🟡 33. 闪卡键盘翻转双触发（空格/回车无效）
- **位置**：`FlashcardView.tsx:274-303`（window 监听）+ `824-828`（卡片 onKeyDown）
- **原因**：两处都处理 `Enter`/`Space` → 事件冒泡触发两次 `setFlipped`，翻转两次回到原状。
- **影响**：聚焦卡片时按空格/回车无法翻转（功能失效，且 window 监听在非输入框聚焦时也吞掉空格）。
- **修复**：仅保留一处处理（推荐移除卡片 onKeyDown，统一走 window 监听，或在卡片 handler 中 `e.stopPropagation()`）。

### 🟡 34. 单选选项 React key 用文本、多选题用下标不一致
- **位置**：`QuizView.tsx:1091`（SINGLE `key={opt}`）、`1043`（MULTI `key={idx}`）
- **影响**：选项文本重复时 key 冲突导致渲染异常。
- **修复**：统一用下标或选项文本+下标复合 key。

### 🟡 35. 自评双击竞态（闪卡）
- **位置**：`FlashcardView.tsx:233-246`
- **原因**：`selfAssessed` state 异步，双击 1-4 可能发两次 `reviewFlashcard`。
- **修复**：加 ref 同步锁，请求期间忽略重复点击。

---

## 七、修复优先级建议

**P0（先做，1-2 天）**
1. 服务端重判分：`saveAttempt` 复用 `scoreOne` 重算成绩（#2）
2. 模考提交校验题目集合 + 快照（#3）
3. 模考创建响应剥离答案（#4）
4. 统一前后端判分规则（#1）
5. 模考持久化 + 继续考试 + 垃圾会话清理（#8/#17）
6. master 接口归属校验（#23）

**P1（次做，3-5 天）**
7. 重复交卷幂等（后端原子状态更新 + 前端 ref 锁）（#12/#13）
8. 切换文档状态重置（#16）
9. 错题回顾类型区分（#6）、回顾多选修复（#7）
10. 空答案 trim 判定（#10）、空题库空状态（#14）
11. 异步竞态保护（#20）、倒计时改 deadline 方案（#11）

**P2（顺手修）**
12. 其余 🟡 项：键盘双触发（#33）、localStorage key 冲突（#19）、N+1 优化（#29）、导出 revoke（#32）、limit clamp（#25）等。

---

## 八、修复状态（2026-08-05 已完成）

按清单逐项修复，前端 `tsc --noEmit` 通过、后端 `mvn compile` 通过。

| 报告编号 | 修复内容 | 涉及文件 | 状态 |
|---|---|---|---|
| #1 | 判分规则统一：新建 `lib/answerJudge.ts` 作为前端唯一判分来源（填空删空白+标点、多选集合、单选/判断 trim+忽略大小写），QuizView/ErrorBookView/ExamSimulatorView 全部接入 | `frontend/src/lib/answerJudge.ts`（新）、QuizView、ErrorBookView、ExamSimulatorView | ✅ |
| #2 | 测验成绩服务端重判分：`saveAttempt` 按 answerDetails 批量查题并用与模考一致的 `scoreOne` 重算，覆盖客户端成绩；deckId 归属校验 | `QuizService.java` | ✅ |
| #3 | 模考提交快照校验：组卷时保存 `quiz_ids_json`，提交时校验作答恰好覆盖快照、判分分母固定为快照长度 | `ExamSession.java`、`ExamSimulatorService.java`、`migration_012_quiz_fix.sql`（新） | ✅ |
| #4 | 模考创建/续考响应剥离正确答案与解析（`includeAnswer` 仅 SUBMITTED 时返回） | `ExamSimulatorService.java`、`api.ts`（ExamQuiz.answer 改为可选） | ✅ |
| #5 | 自适应模式进度持久化（顺序 id 序列 + θ），刷新可恢复 | `QuizView.tsx` | ✅ |
| #6 | 错题回顾 attempt 增加 `attemptType=REVIEW` 与正式测验区分（DB 加列） | `QuizAttempt.java`、`QuizAttemptResponse.java`、`DtoMapper.java`、`QuizView.tsx`、`api.ts`、`migration_012_quiz_fix.sql` | ✅ |
| #7 | 回顾模式多选题支持多选 toggle | `QuizView.tsx` | ✅ |
| #8/#17 | 模考持久化+续考：localStorage 保存作答/标记/剩余时间，config 页"继续考试/放弃"入口；历史列表 IN_PROGRESS 会话点击续考；退出考试删除会话；过期会话自动置 ABANDONED | `ExamSimulatorView.tsx`、`ExamSimulatorService.java` | ✅ |
| #9 | 测验"已选未提交"答案随进度快照保存：快照增加 `selected` 字段，恢复时还原当前题未提交作答 | `QuizView.tsx` | ✅ |
| #10 | 空答案 trim 判定：提交/已答/答题卡统计统一 `isBlankAnswer` | `QuizView.tsx`、`ErrorBookView.tsx`、`ExamSimulatorView.tsx` | ✅ |
| #11 | 倒计时改 deadline 目标时间戳方案，后台节流补偿 | `ExamSimulatorView.tsx` | ✅ |
| #12/#13 | 交卷幂等：前端 ref 同步锁 + 后端原子状态抢占（`UPDATE ... WHERE status='IN_PROGRESS'`）；计时器副作用移出 setState updater | `ExamSimulatorView.tsx`、`ExamSimulatorService.java` | ✅ |
| #14 | 空题库空状态渲染 | `QuizView.tsx` | ✅ |
| #15 | 进度恢复按 quizId 过滤恢复有效部分（不再整份丢弃） | `QuizView.tsx` | ✅ |
| #16 | 切换文档重置全部答题/学习状态（Quiz/Flashcard） | `QuizView.tsx`、`FlashcardView.tsx` | ✅ |
| #18 | 洗牌模式下重要标记同步更新 `shuffledRef` | `FlashcardView.tsx` | ✅ |
| #19 | 到期复习不再写共用 key=-1 的进度 | `FlashcardView.tsx` | ✅ |
| #20 | enterDeck/reloadDecks 请求序号竞态保护 | `QuizView.tsx`、`FlashcardView.tsx` | ✅ |
| #21 | useSessionState 移除 setState updater 嵌套（activeSessionRef 方案） | `useSessionState.ts` | ✅ |
| #22 | 恢复记录按当前题库重判：题库被编辑（答案/选项变更）后，恢复的 score/判定与现状一致（普通/自适应两分支） | `QuizView.tsx` | ✅ |
| #23 | master 接口归属校验、saveAttempt deckId 归属校验 | `QuizService.java` | ✅ |
| #24 | SubmitExamRequest 输入上限校验（@Size） | `SubmitExamRequest.java` | ✅ |
| #25 | 模考历史 limit clamp [1,50] | `ExamSimulatorService.java` | ✅ |
| #26 | 测验保存成功后再清进度，失败保留可重试 | `QuizView.tsx` | ✅ |
| #27 | API 统一 30s 超时（已有外部 signal 的生成接口不受影响） | `api.ts` | ✅ |
| #28 | Agent 诊断节流：完成测验触发 /api/agent/plan 按文档 10 分钟一次（localStorage 时间戳） | `QuizView.tsx` | ✅ |
| #29 | 错题本/薄弱度批量查题（消除 N+1） | `QuizService.java` | ✅ |
| #30 | 计时显示抽独立 memo 组件（TimerText 每秒自刷仅自身重渲染）；父组件降为 5s 低频心跳，提交时精确校准 | `QuizView.tsx` | ✅ |
| #31 | 答题历史接口分页：后端 limit 参数（默认 50，上限 100 clamp），前端默认 50 | `QuizController.java`、`QuizService.java`、`api.ts` | ✅ |
| #32 | 导出 CSV 延迟 revoke | `QuizView.tsx`、`FlashcardView.tsx` | ✅ |
| #33 | 闪卡键盘翻转双触发修复（移除卡片 onKeyDown，统一 window 层） | `FlashcardView.tsx` | ✅ |
| #34 | 单选选项 key 统一下标 | `QuizView.tsx` | ✅ |
| #35 | 闪卡自评双击 ref 锁 | `FlashcardView.tsx` | ✅ |

**未修复（需人工决策/后续）**：无 — 36/36 项全部完成。

> 2026-08-05 三轮补齐：#9/#31（第二轮）、#22/#28/#30（第三轮，本轮）。

**部署注意事项**：需执行 `backend/src/main/resources/db/migration_012_quiz_fix.sql`（新增 `exam_sessions.quiz_ids_json`、`quiz_attempts.attempt_type` 两列，均为可空/默认值，向后兼容）。

---

## 附：关键代码定位索引（修复后行号可能偏移，以实际文件为准）

| 功能点 | 前端 | 后端 |
|---|---|---|
| 判分规则（填空/多选/单选） | QuizView.tsx:55-67, 431-478 | ExamSimulatorService.java:425-452 |
| 测验记录保存 | QuizView.tsx:457-476 | QuizController.java:71-75 / QuizService.java:212-229 |
| 模考创建/提交 | ExamSimulatorView.tsx:223-312 | ExamSessionController.java / ExamSimulatorService.java:67-179 |
| 模考组卷（含答案下发） | api.ts:1697-1711 | ExamSimulatorService.java:560-597 |
| 进度持久化 | progressStorage.ts / QuizView.tsx:244-253 | — |
| 错题本/薄弱度 | ErrorBookView.tsx / QuizView.tsx:143 | QuizService.java:249-372 |
| 到期复习 | FlashcardView.tsx:462-477 | — |
