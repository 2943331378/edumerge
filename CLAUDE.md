# CLAUDE.md

本文件为 Claude Code 提供本仓库的代码指引。

## 构建与运行

### 后端 (Spring Boot 3.2.4 + Java 17) — 端口 8085

```bash
# 构建（必须分开执行 clean 和 package — Windows 下合并执行会导致资源打包竞态）
cd backend
mvn clean
mvn package -DskipTests

# 运行（不要用 mvn spring-boot:run — Windows 下会触发 32767 字符的 classpath 上限）
java -Dfile.encoding=UTF-8 -jar target/edumerge-backend-1.0.0.jar

# 强制结束残留 Java 进程 (Windows)
powershell -Command "Stop-Process -Name java -Force"
```

### 前端 (Next.js 16.2.4 + shadcn/ui + Tailwind v4) — 端口 3000

```bash
cd frontend
npm run dev       # 开发服务器 localhost:3000
npm run build     # 生产构建
```

核心组件：
- `page.tsx` — 主页面，含 6 步学习路径、按会话缓存状态、移动端适配、全局键盘快捷键
- `app-sidebar.tsx` — 侧边栏，含文档列表、搜索过滤、上传区域、移动端叠加层
- `workspace/TutorPanels.tsx` + `chat/TutorWorkspace.tsx` — 上下文感知 AI 对话（docked ≥1280px 可拖宽侧栏 / overlay 移动端底部抽屉 双形态；独立全屏路由 `/tutor`；**ChatDrawer 已废弃不存在**）
- `chat/ChatRoom.tsx` — 对话核心（文档级会话隔离、动态建议问题、双击重命名、反馈回路）
- `chat/MessageBubble.tsx` — 消息气泡（Markdown渲染、来源追溯、保存为笔记、有帮助标记）
- `StatsDashboard.tsx` — 学习者个人中心看板（今日待办+进度环、今日学习概况、周度报告+趋势对比、学习节奏热力图+周/月目标、累计成就、成就徽章、薄弱知识点、文档掌握度、文档学习进度、今日时间线、目标预设、情境化行动卡）
- `KnowledgeGraphPage.tsx` — 跨文档知识图谱（react-force-graph-2d 力导向图、概念节点+关系边）
- `FlashcardView.tsx` — 闪卡组（AI生成→预览审核→逐条编辑/删除→翻转学习→SM-2自评→到期复习）含 AbortController 取消
- `QuizView.tsx` — 测验组（AI生成→逐条编辑/删除→答题→错题回顾→历史得分→全局错题本→薄弱度热力图）含 AbortController 取消
- `ErrorBookView.tsx` — 全局错题本（跨测验组聚合错题、逐题重做、标记掌握）
- `StudyNoteView.tsx` — AI 生成学习笔记，含 Mermaid 图表渲染、AbortController 取消
- `MermaidDiagram.tsx` — Mermaid 图表渲染组件（暗黑模式自适应、securityLevel: strict）
- `FlowNoteView.tsx` — 持续学习日志（分类筛选/AI提取/手动添加/复习标记/导出）
- `MindMapViewer.tsx` — markmap 思维导图渲染器（手动触发生成，暗黑模式 PNG 导出）
- `learning-path.tsx` — 6 步进度导航（响应式，所有步骤可自由点击跳转）
- `app/dashboard/page.tsx` — 个人中心全屏页面（移动端使用，含返回导航和操作回调）
- `app/hub/page.tsx` — 资料广场（浏览+预览+加入学科 / AI 生成讲义轮询+取消+配额 / 我的分享与撤回）
- `app/subjects/page.tsx` + `app/subjects/[subjectId]/page.tsx` — 学科空间列表与详情（9 Tab：文档/测验/闪卡/图谱/概念/笔记/模考/对话/统计，Tab 保活）
- `app/source/page.tsx` — 引用溯源阅读器深链（`?documentId=&chunk=`）
- `app/pricing/page.tsx` — 定价页（FREE/PRO 能力由后端 entitlements_json 驱动）+ 应用内「套餐与额度」入口 + 兑换码
- `app/landing|login|register|forgot-password|demo/page.tsx` — 公开页（落地/登录/两步注册/三步找回/免登录演示）
- `workspace/WorkspaceDocumentView.tsx` — 步骤1（上传/大纲/处理进度/失败四态）+ `DocumentOutlineView.tsx`（章节勾选→跨步生成工具栏：笔记/导图/卡片/测验/讲解/演示）
- `workspace/WorkspaceLectureModals.tsx` + `lecture/*` — 讲解文稿三件套（生成向导/播放器/列表）
- `workspace/WorkspaceSlideModals.tsx` + `slide/*` — 演示文稿三件套（2026-10-22 重接；受后端 `app.slides.enabled` 灰度控制）
- `ui/overlay.tsx` — 弹层原语（焦点陷阱/Esc/滚动锁/焦点还原；**新弹层一律用它，禁手写 fixed inset-0**）
- `ui/state-block.tsx` — 三态容器（empty/error + retry + traceId 复制槽 + children CTA 槽）
- `ui/spinner.tsx` / `ui/select.tsx` — 共享加载件 / 下拉原语（F2-011/F2-015 收敛产物）
- `lib/categoryColors.ts` — 文件夹/学科/文件类型色板单一真相源
- `hooks/useGlobalKeyboard.ts` — 全局键盘快捷键 Hook（1-6 步骤跳转、Ctrl+/ 对话、Ctrl+Shift+D 暗黑）

管理端组件（`app/admin/` 路由，需 ADMIN 角色）：
- `admin/layout.tsx` — 管理端外层布局（240px 侧边栏 + 56px Topbar + 角色校验 + 暗黑切换）
- `admin/page.tsx` — 仪表盘（4 列指标卡 + 用户表 + 活动时间线）
- `admin/users/page.tsx` — 用户管理（全表 + 搜索 + 角色/状态切换 + 详情弹窗 + CSV 导出）
- `admin/documents/page.tsx` — 文档管理（完整文档列表 + 搜索 + 状态标签）
- `admin/system/page.tsx` — 系统监控（6 服务状态 + 数据资产 + AI 用量表 + 存储用量）
- `components/admin/StatCard.tsx` — 指标卡（28px 数值 + 趋势图标 + tabular-nums）
- `components/admin/StatusBadge.tsx` — 状态标签（6 色变体）

### 代码规范

- **禁止行内全限定名**：所有类必须在文件顶部 `import` 后使用短名。禁止 `new com.foo.Bar()`、`com.foo.Bar method()` 等行内全限定写法。唯一例外是 `package` 声明行。
- **import 顺序**：`com.*` → `dev.*` → `io.*` → `lombok.*` → `org.*` → `java.*` → `javax.*`，各组之间空一行。

### 关键设计模式

- **上下文感知对话**：`TutorPanels`/`TutorWorkspace` 根据 `currentStep` 显示对应活动标题（"关于「学习笔记」的对话"，STEP_ACTIVITY_MAP）；`contextHint` 从 Step 组件上报，注入 `buildSystemMessage()` 的 `{STEP_CONTEXT}` 占位符，让 AI 知道用户在看什么。
- **动态建议问题**：`ChatRoom.tsx` 的 `getContextualQuestions()` 从 `contextHint` 提取引号内主题，生成个性化追问（如从"贝叶斯定理"生成"能举个实际应用的例子吗？"）。
- **文档级会话隔离**：`conversations` 表 `doc_id` 关联文档；`ChatRoom` 的 `useEffect([docId])` 监听文档切换自动加载对应会话列表。
- **生成去重**：`AiFlashcardGenerator.generate()` / `AiQuizGenerator.generate()` 接受 `existingQuestions` 参数，注入 Prompt 的 `{EXISTING_HINT}` 占位符，防止重复生成已有内容。
- **SSE 流式响应**：`LearningChatController.stream()` 用 `sendDoneAndComplete()` 延迟 500ms 关闭连接，防 `ERR_INCOMPLETE_CHUNKED_ENCODING`。**禁止**多线程并发写 SseEmitter。
- **按会话缓存状态**：`page.tsx` 使用 `sessionCache`（Map<sessionId, {note, mindMap, completedSteps}>）在切换文档时保留 AI 生成内容。
- **AbortController 取消生成**：FlashcardView、QuizView、MindMapView 和 StudyNoteView 使用 `AbortController` + `abortRef` 取消进行中的 AI 生成请求。**React double-mount 安全**：cleanup 中**禁止** `abortRef.current?.abort()`（Strict Mode 的 unmount 阶段会误杀正在进行的请求）。改用三重防护：① `mountedRef` — mount effect 函数体中 `mountedRef.current = true`（`useRef(true)` 只初始化一次，cleanup 设 false 后第二次 mount 不会自动重置）；② 回调中 `if (!mountedRef.current || abortRef.current !== controller) return;` 跳过已卸载或已过期的请求；③ `prevCounterRef.current = undefined` 在 cleanup 中重置，确保 trigger effect 在第二次 mount 时重新触发。
- **FlowNote 自动提取**：`AiRagService.saveExchange()` 每 5 轮对话自动触发 `FlowNoteService.extractFromChat()`。
- **测验错题回顾**：`QuizView` 完成答题后筛选 `wrongQuizzes`，进入回顾模式逐题重做。
- **闪卡预览审核**：`FlashcardView` 生成后先进入 preview 网格视图，用户可逐条编辑/删除后再开始学习。
- **移动端适配**：TutorWorkspace overlay 形态移动端底部抽屉，侧边栏叠加层 + AppShell 底部 TabBar（学习/学科/广场/看板）。个人中心看板响应式：桌面端（≥768px）右侧滑入 340px 面板，移动端跳转 `/dashboard` 全屏页面。`openDashboard` 通过 `window.innerWidth` 判断，resize 监听自动关闭面板，CSS `hidden md:block` 双保险。
- **JWT 认证**：`SecurityUtils.getCurrentUserId()` 从 SecurityContext 提取当前用户 ID。
- **SM-2 间隔重复**：`FlashcardService.review()` 实现完整 SM-2 算法（EF' = max(1.3, EF + (0.1 - (5-q)*(0.08 + (5-q)*0.02)))）。前端翻转后显示 4 个自评按钮（忘了/模糊/记住/秒答），快捷键 1-4。`flashcard_review_logs` 表记录每次自评。到期复习通过 `GET /flashcards/due` 查询 `nextReviewAt <= now` 的 ACTIVE 卡片。
- **全局键盘快捷键**：`useGlobalKeyboard` hook 注册全局快捷键（1-6 步骤跳转、Ctrl+/ 对话、Ctrl+Shift+D 暗黑模式）。FlashcardView 内部的卡片键盘（Space 翻转、←→ 切换、1-4 自评）通过 `numberKeysHandledUpTo` 参数避免冲突：step 4 时仅禁用数字键 1-4，5-6 仍可跳转。`goStep`/`goNext`/`goPrev`/`toggleChat` 均用 `useCallback` 包裹避免事件监听器频繁重建。`LearningPath` 所有步骤均可自由点击跳转（无 `disabled` 限制）。
- **全局错题本**：`GET /quizzes/error-book` 聚合所有 `quiz_attempts` 的 `answer_details`，统计每道题的错误次数。`GET /quizzes/weakness` 按 deck 统计正确率，前端用色标显示（绿≥80%/黄60-80%/红<60%）。两者均先批量收集 quizId 再查询，避免 N+1。
- **暗黑模式 PNG 导出**：`MindMapViewer` 的 `handleExportPNG` 根据 `isDark` 状态选择背景色（深色 `#0f172a` / 浅色 `#ffffff`）。
- **学习者个人中心看板**：`StatsController.getLearnerDashboard()` 返回 `LearnerDashboardResponse`，由 `StatsService.calculateLearnerDashboard()` 一次查询聚合 7 大板块数据。DTO 使用嵌套静态类（TodayTasks、LearningRhythm、Achievement、DocDueInfo、ErrorItem、DeckWeakness、DocProgress、TimelineEntry、WeeklySummary）。前端 `StatsDashboard.tsx` 包含：进度环（SVG）、30 天 GitHub 风格热力图、成就徽章系统（10 枚徽章，基于数据自动解锁）、周度报告（本周 vs 上周趋势对比）、目标管理（日/周/月目标 + 轻松/标准/挑战预设，localStorage 持久化）、情境化行动卡（有待复习/有错题时动态显示）。
- **测验答题记录保存**：`QuizView.handleSubmit()` 在最后一题时立即调用 `saveQuizAttempt()` 写入 `quiz_attempts` 表（而非在 `goNext()` 中调用，因为最后一题不会触发 `goNext`）。`answer_details` 为 JSON 列，格式 `[{quizId, selectedAnswer, correct}]`。
- **错题本状态持久化**：`ErrorBookView` 的 `mastered` 状态通过 localStorage 持久化（key: `edumerge_mastered_${docId}`），刷新页面后保留。
- **Mermaid 图表渲染**：`StudyNoteView` 的 `markdownComponents` 中，`pre` 组件检测 `language-mermaid` 代码块并替换为 `MermaidDiagram`；`rehype-sanitize` 使用自定义 schema 保留 `code` 元素的 `className` 属性。`AiNoteGenerator.cleanMarkdown()` 仅剥离 LLM 输出外层包裹的单个代码块，保留内嵌的 Mermaid 代码块。
- **思维导图学科适配**：`AiMindMapGenerator.buildMindMapSubjectGuide(subjectType)` 为不同学科生成导图结构指引（ALGORITHM 按"定义→操作→实现→复杂度→应用→对比"展开），与 `buildSubjectRules(subjectType)` 的出题策略互补。

## 架构

### 后端分层

```
controller/          → REST 端点（Result<T> 统一响应）— 15 个控制器（含 AdminController 管理端）
  service/           → 业务逻辑（RagChatService: RAG 流程, FlowNoteService: 持续学习日志）
  ai/                → AI 生成器（AiRagService, AiFlashcardGenerator, AiQuizGenerator,
                       AiMindMapGenerator, AiNoteGenerator, AiFlowNoteGenerator,
                       AiKnowledgeGraphGenerator — 均继承 AiGeneratorBase）
  security/          → JWT 认证（JwtUtils, JwtAuthFilter, SecurityUtils, AuthUser）
  mq/
    producer/        → RabbitMQ 消息发送（EmbeddingProducer）
    listener/        → @RabbitListener 消费者（DocumentListener: 异步 PDF 向量化）
    message/         → RabbitMQ 传输的 DTO
  admin/             → AdminController — 管理端 REST API（用户管理、文档列表、活动时间线、AI 用量、存储监控）
    producer/        → RabbitMQ 消息发送（EmbeddingProducer）
    listener/        → @RabbitListener 消费者（DocumentListener: 异步 PDF 向量化）
    message/         → RabbitMQ 传输的 DTO
  config/            → Spring @Configuration Bean（Milvus, RabbitMQ, Redis, CORS, MyBatis-Plus, Security）
  store/             → MilvusEmbeddingStore — 基于 Milvus SDK 2.4.4 实现的
                       LangChain4j EmbeddingStore<TextSegment>。支持 addAll, search, deleteByDocumentId
  entity/            → MyBatis-Plus @TableName 实体（User, Document, DocumentChunk, Session,
                       Conversation, ChatHistory, CardDeck, Flashcard, FlashcardReviewLog,
                       Quiz, QuizAttempt, MindMap, StudyNote, FlowNote, KnowledgeConcept,
                       ConceptDocument, ConceptRelationship）
  mapper/            → MyBatis-Plus BaseMapper 接口（无需 XML）
  dto/               → StatsResponse, FlowNoteExtractRequest（数据资产指标、RAG 评测指标、合规治理）
  common/result/     → Result<T> 统一 API 响应包装（code=0 成功，非 0 失败）
```

### API 端点总览

| 方法 | 路径 | 说明 |
|--------|------|-------------|
| POST | /documents/upload | 上传文档（PDF/Word/PPT/TXT），触发异步向量化 |
| GET | /documents | 查询文档列表（最近 50 条） |
| DELETE | /documents/{id} | 删除文档 + 文件 + Milvus 向量 + 关联会话 |
| GET | /documents/{id}/chunks | 查询文档切片（评测黄金数据集） |
| GET | /sessions | 查询学习会话列表（含文档状态） |
| DELETE | /sessions/{id} | 删除会话 |
| POST | /rag/chat | 同步 RAG 对话（含上下文记忆） |
| POST | /chat/stream | 流式 RAG 对话 (SSE) |
| GET | /rag/history | 查询会话的对话历史 |
| GET | /conversations | 查询对话线程列表 |
| DELETE | /conversations/{id} | 删除对话线程 |
| GET | /flashcards | 查询闪卡（按 docId/sessionId/deckId） |
| POST | /flashcards/generate | AI 生成闪卡（支持 AbortSignal 取消） |
| GET | /quizzes | 查询测验题（按 docId/sessionId/deckId） |
| POST | /quizzes/generate | AI 生成测验题（支持 AbortSignal 取消） |
| POST | /quizzes/attempts | 保存测验答题记录 |
| GET | /quizzes/attempts?docId= | 查询某文档的答题历史 |
| GET | /mindmap?docId= | 获取或生成思维导图（带缓存） |
| GET | /notes?docId= | 获取学习笔记（最新版本） |
| GET | /notes/history?docId= | 查询学习笔记版本历史 |
| POST | /notes/generate | AI 生成学习笔记 |
| GET | /decks | 查询卡片组（按 docId + type） |
| DELETE | /decks/{id} | 删除卡片组 |
| GET | /stats | 全维度数据资产看板指标 |
| GET | /stats/report | 数据素质自评报告 (Markdown) |
| POST | /stats/eval | 接收 evaluate_rag.py 推送的 RAG 评测指标 |
| GET | /stats/learner | 学习者个人中心看板（今日待办、学习节奏、累计成就、薄弱知识点、文档进度、时间线、周报） |
| POST | /auth/register | 用户注册 |
| POST | /auth/login | 用户登录，返回 JWT |
| GET | /auth/profile | 获取当前用户信息 |
| GET | /flownote?docId= | 查询 FlowNote 条目列表（支持 category 筛选） |
| POST | /flownote/extract | AI 从对话中提取 FlowNote 条目 |
| POST | /flownote/entries | 手动创建 FlowNote 条目 |
| PUT | /flownote/entries/{id} | 更新 FlowNote 条目 |
| DELETE | /flownote/entries/{id} | 删除 FlowNote 条目 |
| PUT | /flownote/entries/{id}/review | 标记条目已复习 |
| GET | /flownote/stats?docId= | FlowNote 统计（总数/复习率/分类分布） |
| PUT | /flashcards/{id} | 更新单张卡片 |
| DELETE | /flashcards/{id} | 删除单张卡片 |
| PUT | /flashcards/{id}/review | SM-2 自评（quality: 1=忘了 2=模糊 3=记住 4=秒答） |
| GET | /flashcards/due?docId= | 查询到期需复习的 ACTIVE 卡片 |
| PUT | /quizzes/{id} | 更新单道题目 |
| DELETE | /quizzes/{id} | 删除单道题目 |
| GET | /quizzes/error-book?docId= | 全局错题本（聚合所有答题记录中的错误题目） |
| GET | /quizzes/weakness?docId= | 按 deck 统计正确率（薄弱度热力图） |
| PUT | /conversations/{sessionId} | 重命名对话线程 |
| PUT | /rag/history/{id}/feedback | 提交对话反馈 (isHelpful: 0/1) |
| GET | /knowledge-graph | 获取知识图谱 |
| POST | /knowledge-graph/generate | AI 生成知识图谱 |
| GET | /knowledge-graph/concepts/{id} | 概念详情 |
| GET | /knowledge-graph/concepts/{id}/documents | 概念在各文档的来源片段 |
| GET | /slides/feature | 演示文稿功能开关查询 |
| POST | /slides/stream | 流式生成演示文稿 (SSE: outline → page×N → done, 见下方事件契约) |
| GET | /slides/list?docId= | 文档下文稿列表（元数据） |
| GET | /slides/{slideId} | 文稿详情（含页列表，不含 html 全文） |
| GET | /slides/{slideId}/page/{pageIndex} | 单页内容（懒渲染；生成中/部分完成返回 status=GENERATING） |
| PATCH | /slides/{slideId} | 重命名文稿（body: {title}） |
| DELETE | /slides/{slideId} | 删除文稿（级联删页） |
| POST | /slides/{slideId}/retry | 双语义：无 body = 仅重试失败页；body: {pageIndexes:[N]} = 重做指定任意页。生成参数从 slides 表读取，无需回传 |
| GET | /health/ping | 健康检查 |
| **管理端** | | |
| GET | /admin/users | 全量用户列表（文档数 + 14 天活动 + 活跃度分档） |
| GET | /admin/users/{id}/detail | 用户详情（文档列表 + 30 天测验/闪卡/对话） |
| GET | /admin/users/export | 导出用户 CSV（UTF-8 BOM） |
| PUT | /admin/users/{id}/role | 修改用户角色（ADMIN/USER） |
| PUT | /admin/users/{id}/status | 启用/禁用用户 |
| GET | /admin/documents | 全量文档列表（含所属用户） |
| GET | /admin/activity | 全局最近 14 天活动时间线 |
| GET | /admin/ai-usage | 各用户 AI 生成统计（闪卡/测验/导图/笔记/对话） |
| GET | /admin/storage | 存储用量（上传目录 + 磁盘 + 按用户分布） |

### RAG 流程 (RagChatService.chat)

```
用户提问 → EmbeddingModel.embed()（DashScope text-embedding-v3，OpenAI 兼容 API）
         → MilvusEmbeddingStore.search()（相似度阈值 + Top-K）
         → 构建反幻觉系统提示（"仅基于参考文献回答"）
         → ChatModel.chat()（DeepSeek deepseek-chat，OpenAI 兼容 API）
         → 返回答案 + 来源引用
```

### 演示文稿 SSE 事件契约 (POST /slides/stream)

SSE 推送顺序：`outline` → `page`×N（每批 2 页并行生成完即推，非全量完成后突发）→ `done`，流末以 `data: [DONE]` 哨兵结束。异常时推送 `error` 后同样以 `[DONE]` 收尾。前端消费见 `lib/slideGenerate.ts`（含 11 分钟总超时与流意外结束兜底）。

| 事件 | 字段 | 说明 |
|------|------|------|
| outline | slideId: number, pages: [{no, title}] | 大纲确定后首个事件；slideId 供"生成中预览"使用 |
| page | no: number, title: string, status: "OK"/"FAILED", error: string | 每页生成完成即时推送（逐批流水） |
| done | slideId, status: "COMPLETE"/"PARTIAL"/"FAILED", totalPages, failedPages: [no] | 全部页处理完毕 |
| error | message: string | 生成中断/异常（通用文案，内部细节仅日志） |

重试语义：文稿状态 PARTIAL 时可 `POST /slides/{slideId}/retry`（无 body）重试失败页；`pageIndexes` 参数可重做任意页（含已成功页），生成参数自动从 slides 表读取。

### 异步文档向量化 (RabbitMQ)

```
POST /api/documents/upload → 保存文件 → EmbeddingProducer.sendEmbeddingTask()
  → RabbitMQ EMBEDDING_QUEUE → DocumentListener.handleEmbeddingTask()
      → Apache PDFBox 提取文本
      → SubjectClassifier.classify() 学科分类（取前 2000 字，LLM 判断学科类型，存入 documents.subject_type）
      → DocumentSplitters.recursive(1000, 100) 切块
      → EmbeddingModel 逐块向量化
      → MilvusEmbeddingStore.addAll() 存入 Milvus（metadata: document_id, chunk_index）
```

### 学科分类 (SubjectClassifier)

文档上传处理时自动判断学科类型，持久化到 `documents.subject_type` 字段。生成闪卡/测验/笔记/思维导图时，各 Generator 通过 `getSubjectType(docId)` 读取学科类型，注入 `buildSubjectRules(subjectType)` 提供的针对性出题策略。`AiMindMapGenerator` 额外使用 `buildMindMapSubjectGuide(subjectType)` 生成导图结构指引（区别于出题策略，聚焦知识结构组织方式）。

学科类型：`ALGORITHM`（算法）、`MATH`（数学）、`PROGRAMMING`（程序设计）、`SCIENCE`（自然科学）、`THEORY`（计算机理论）、`MEDICAL`（医学）、`HUMANITIES`（人文社科）、`GENERAL`（通用兜底）。

### Milvus 集合结构

集合 `edumerge_knowledge_chunks`：`id` (Int64 主键自增)、`document_id` (VarChar 128)、`chunk_index` (Int32)、`text` (VarChar 65535)、`embedding` (FloatVector 1024)

### 模型配置

`MilvusVectorStoreConfig` 中：Chat → DeepSeek（`deepseek-chat`，api.deepseek.com/v1）。Embedding → DashScope（`text-embedding-v3`，dashscope.aliyuncs.com/compatible-mode/v1）。内容生成 → Qwen（`qwen3.7-plus`，DashScope OpenAI 兼容 API，`maxTokens=4096`，`topP=0.85`）。两者均使用 `OpenAiChatModel`/`OpenAiEmbeddingModel` builder 配合自定义 base URL。Embedding 的 API Key 和 Base URL 独立配置（DeepSeek 不支持 embedding）。LangChain4j 版本 1.12.1。注意：DashScope 的 `enable_search` 是原生 SDK 参数，不支持 OpenAI 兼容端点。

### 管理员端架构

管理员端 (`/admin/*`) 是嵌入在现有 Next.js 前端中的独立子系统，面向平台超级管理员。

#### JWT 角色鉴权链路

```
User.role (USER/ADMIN) → JWT role claim → JwtAuthFilter 提取
  → SimpleGrantedAuthority("ROLE_"+role) → SecurityConfig.hasRole("ADMIN")
  → 前端 middleware 解码 JWT payload 双重校验
```

- `User.java` / `users` 表新增 `role` 字段（`VARCHAR(20)`，默认 `USER`）
- `migration_002.sql`：添加字段 + 将 tongtong (ID=9) 设为 `ADMIN`
- `AuthUser.java`：新增 `role` + `isAdmin()` 方法
- `JwtUtils.java`：`generateToken()` 签名新增 `role` 参数，存入 JWT claim
- `JwtAuthFilter.java`：从 JWT 提取 role，创建 `SimpleGrantedAuthority("ROLE_" + role)`
- `SecurityConfig.java`：`.requestMatchers("/admin/**").hasRole("ADMIN")`
- `AuthController.buildLoginResponse()`：传入 user.getRole() 生成含角色信息的 token
- `SecurityUtils.java`：新增 `getCurrentUserRole()` / `isAdmin()` 静态方法
- `frontend/middleware.ts`：对 `/admin` 路由解码 JWT payload，`role !== "ADMIN"` 则重定向首页

#### AdminController API

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /admin/users | 全量用户列表（含文档数、14 天测验/闪卡活跃、activityLevel 分组） |
| GET | /admin/users/{id}/detail | 用户详情（文档列表 + 30 天测验/闪卡/对话统计） |
| GET | /admin/users/export | CSV 导出（UTF-8 BOM，Excel 兼容） |
| PUT | /admin/users/{id}/role | 修改用户角色（ADMIN/USER） |
| PUT | /admin/users/{id}/status | 启用/禁用用户（1/0） |
| GET | /admin/documents | 全量文档列表（含所属用户、类型、大小、状态） |
| GET | /admin/activity | 全局最近 14 天活动时间线（上传/测验/闪卡/对话） |
| GET | /admin/ai-usage | 各用户 AI 生成统计（闪卡/测验/导图/笔记/对话，按用户聚合） |
| GET | /admin/storage | 存储用量（上传目录大小 + 磁盘概况 + 按用户分布） |

`AdminController` 直接注入各 Mapper 执行批量查询，无独立 Service 层（查询简单，不引入额外抽象）。所有端点受 `SecurityConfig.hasRole("ADMIN")` 保护。

#### 前端路由与组件

```
src/app/admin/
  layout.tsx                240px 侧边栏 + 56px Topbar 布局，含角色校验
  page.tsx                  仪表盘（指标卡 + 用户表 + 活动时间线）
  users/page.tsx            用户管理（表格 + 搜索 + 角色/状态切换 + 详情弹窗 + CSV 导出）
  documents/page.tsx        文档管理（完整文档列表 + 搜索 + 状态标签）
  system/page.tsx           系统监控（6 服务状态 + 数据资产 + AI 用量表 + 存储用量）

src/components/admin/
  StatCard.tsx              指标卡（28px 数值 + 趋势图标 + tabular-nums 对齐）
  StatusBadge.tsx           状态标签（6 色变体: green/yellow/red/slate/brand + 自定义）
```

#### 管理员端设计原则

- **继承品牌，去除装饰**：同赤陶色 + 米白暖调，但无背景光晕、无 Playfair Display 衬线字体、无玻璃拟态侧边栏
- **数据密度优先**：`font-variant-numeric: tabular-nums` 对齐数字，全宽表格，4 列指标卡
- **移动端不优先**：管理员端预期桌面使用，移动端仅基础适配
- 详见 [DESIGN-ADMIN.md](DESIGN-ADMIN.md)

## 已知陷阱

### 构建

- **`mvn clean package` 合并执行**：Windows 下可能导致资源未打包到 jar 中。务必分开执行 `mvn clean` 和 `mvn package -DskipTests`。
- **`mvn spring-boot:run`**：Windows 下报 `CreateProcess error=206`，classpath 字符串超出 32767 字符限制。改用 `java -jar` 启动。
- **Jar 文件占用**：`java -jar &` 后台运行后，重新构建前需先结束进程：`powershell -Command "Stop-Process -Name java -Force"`。Windows 中文版上的 `taskkill /F /IM java.exe` 经常静默失败。

### 依赖

- **mybatis-spring**：必须 ≥ 3.0.4 以兼容 Spring 6.1。MyBatis-Plus 3.5.7 传递引入 2.1.2，已排除并覆写为 3.0.5（见 pom.xml）。
- **LangChain4j `Document` 类**：注意区分 `dev.langchain4j.data.document.Document` 和项目自己的 `com.edumerge.entity.Document`，不要导错。
- **Next.js 16**：API 与 Next 14/15 训练数据有差异。写代码前先查阅 `node_modules/next/dist/docs/`。

### 运行时

- **控制台编码 (Windows 中文版)**：启动前先执行 `chcp 65001`，并传 `-Dfile.encoding=UTF-8`。logback-spring.xml 已配置 `<charset>UTF-8</charset>`。
- **Milvus 集合**：通过 `ensureCollection()` 自动创建索引（IVF_FLAT, nlist=128）并加载到内存。通过 REST API 删除可能不生效 — 用 Milvus Attu UI 操作。
- **空检索结果**：`idScores` 为空时 `SearchResultsWrapper.getFieldData()` 会抛 `ParamException`。`MilvusEmbeddingStore.search()` 已做空检查防护。
- **文档删除级联**：`DocumentService.delete()` 执行顺序：磁盘文件 → Milvus 向量（`deleteByDocumentId`）→ MySQL 切片 → 会话 → 文档（软删除）。Milvus 删除失败仅记录日志，不阻塞 MySQL 清理。
- **测验答题表**：新增 `quiz_attempts` 表存储每次答题记录。`answer_details` 为 JSON 列，格式 `[{quizId, selectedAnswer, correct}]`。由 schema.sql 定义，调用 QuizController `/attempts` 端点前需确保表已存在。
- **SM-2 间隔重复**：`flashcards` 表新增 `ease_factor`(默认 2.5)、`review_interval`(默认 0 天)、`next_review_at`(NULL=新卡片) 三列。`flashcard_review_logs` 表记录每次自评。SM-2 算法实现在 `FlashcardService.review()` 中，Controller 仅做参数校验。`/flashcards/due` 查询 `status='ACTIVE'` 且 `nextReviewAt <= now` 或 `nextReviewAt IS NULL` 的卡片。
- **Stats 评测指标**：`StatsService.evalMetricsRef` 为内存中的 `AtomicReference`，重启即丢失。每次部署后需重新运行 `evaluate_rag.py` 推送数据。
- **JWT 密钥**：默认密钥硬编码在 `application.yml` 中（`edumerge-jwt-secret-key-2026-for-hs256`），生产环境应通过 `JWT_SECRET` 环境变量覆盖。
- **FlowNote 自动提取**：每 5 轮对话触发一次，通过 `ConcurrentHashMap` 计数（服务重启后重置）。提取依赖 `documentId` (Milvus UUID) 精确关联文档，如果对话时未传 `documentId` 则跳过提取。
- **SSE chunked encoding**：`SseEmitter` 不是线程安全的，**禁止多线程并发调用 `emitter.send()`**。`sendDoneAndComplete()` 在 `send("[DONE]")` 后延迟 500ms 再 `complete()`，避免浏览器报 `ERR_INCOMPLETE_CHUNKED_ENCODING`。
- **Maven 编译内存**：99+ 源文件编译时可能 OOM。`pom.xml` 已配置 `maven-compiler-plugin` 的 `fork=true, meminitial=512m, maxmem=2048m`。如果仍失败，设置环境变量 `MAVEN_OPTS=-Xmx2G`。
- **生成去重**：`FlashcardController.generate()` 和 `QuizController.generate()` 在调用 AI 前先查询已有卡片/题目的问题列表，传给 Generator 的 `existingQuestions` 参数。Generator 将其注入 Prompt 的 `{EXISTING_HINT}` 占位符。
- **对话持久化**：`chatStream()` 的空结果路径由 `AiRagService` 内部处理（含 `saveExchange`），控制器不得提前 return。所有路径（onComplete/onError/空结果/异常）都保证 `saveExchange()` 被调用。
- **知识图谱**：`knowledge_concepts`/`concept_documents`/`concept_relationships` 三张表。`AiKnowledgeGraphGenerator` 一次 LLM 调用处理所有文档。前端用 `react-force-graph-2d`，canvas 渲染，SSR 禁用（dynamic import with `ssr: false`）。
- **Mermaid securityLevel**：`MermaidDiagram` 必须使用 `securityLevel: "strict"`，禁止 `"loose"` — 恶意文档可通过 LLM 注入含 `click` 处理器的 Mermaid 图表执行 XSS。
- **mermaid.render() DOM 泄漏**：`mermaid.render(id, code)` 会在 `document.body` 创建隐藏 `<div id="mermaid-xxx">` 作为离屏渲染目标，渲染完成后必须 `document.getElementById(id)?.remove()` 清理。

## gstack

gstack 提供 headless 浏览器能力，用于 QA 测试和站点体验。项目 `.claude/skills/gstack` 已链接到全局安装。

**所有网页浏览必须使用 `/browse` 技能，禁止使用 `mcp__claude-in-chrome__*` 工具。**

团队成员首次使用需先安装：
```bash
git clone --single-branch --depth 1 https://github.com/garrytan/gstack.git ~/.claude/skills/gstack
cd ~/.claude/skills/gstack && ./setup
```

### 可用技能

| 技能 | 说明 |
|---|---|
| `/browse` | 无头浏览器浏览（所有网页浏览用这个） |
| `/qa` | QA 测试 |
| `/qa-only` | 仅 QA（不修复） |
| `/review` | 代码审查 |
| `/ship` | 发布流程 |
| `/land-and-deploy` | 合并并部署 |
| `/canary` | 金丝雀部署 |
| `/benchmark` | 性能基准测试 |
| `/investigate` | 问题调查 |
| `/office-hours` | 办公时间 |
| `/plan-ceo-review` | CEO 审查规划 |
| `/plan-eng-review` | 工程审查规划 |
| `/plan-design-review` | 设计审查规划 |
| `/plan-devex-review` | DevEx 审查规划 |
| `/devex-review` | DevEx 审查 |
| `/design-consultation` | 设计咨询 |
| `/design-shotgun` | 设计快速迭代 |
| `/design-html` | HTML 设计 |
| `/design-review` | 设计审查 |
| `/document-release` | 文档发布 |
| `/document-generate` | 文档生成 |
| `/codex` | Codex |
| `/cso` | CSO |
| `/autoplan` | 自动规划 |
| `/setup-browser-cookies` | 设置浏览器 cookies |
| `/setup-deploy` | 设置部署 |
| `/setup-gbrain` | 设置 gbrain |
| `/retro` | 回顾 |
| `/connect-chrome` | 连接 Chrome |
| `/careful` | 谨慎模式 |
| `/freeze` | 冻结状态 |
| `/guard` | 守护模式 |
| `/unfreeze` | 解冻状态 |
| `/gstack-upgrade` | 升级 gstack |
| `/learn` | 学习 |

## Skill routing

When the user's request matches an available skill, invoke it via the Skill tool. When in doubt, invoke the skill.

Key routing rules:
- Product ideas/brainstorming → invoke /office-hours
- Strategy/scope → invoke /plan-ceo-review
- Architecture → invoke /plan-eng-review
- Design system/plan review → invoke /design-consultation or /plan-design-review
- Full review pipeline → invoke /autoplan
- Bugs/errors → invoke /investigate
- QA/testing site behavior → invoke /qa or /qa-only
- Code review/diff check → invoke /review
- Visual polish → invoke /design-review
- Ship/deploy/PR → invoke /ship or /land-and-deploy
- Save progress → invoke /context-save
- Resume context → invoke /context-restore
- Author a backlog-ready spec/issue → invoke /spec

## Design System

Always read [DESIGN.md](DESIGN.md) before making any visual or UI decisions for the learner-facing interface.
For the admin panel (`/admin/*`), read [DESIGN-ADMIN.md](DESIGN-ADMIN.md).
All font choices, colors, spacing, and aesthetic direction are defined there.
Do not deviate without explicit user approval.
In QA mode, flag any code that doesn't match DESIGN.md or DESIGN-ADMIN.md.
