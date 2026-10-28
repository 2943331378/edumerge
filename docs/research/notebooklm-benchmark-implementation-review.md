# NotebookLM 对标报告 · 技术评审与实施计划

> 评审日期：2026-10-25　|　评审对象：`docs/research/notebooklm-gemininotebook-benchmark-report.md`（下称"原报告"）
> 代码事实来源：`E:\EduMerge` main 分支（commit `d5432b4`），全部结论基于本会话亲自读码与调用链追踪，不沿用原报告行号。
> **本轮未修改任何业务代码、配置、协议或数据库；未安装依赖；未执行迁移。仅运行了只读检查（git/grep/文件读取）。**

---

## 1. 执行摘要与最终建议

**总体结论：原报告的方向正确，但存在 4 处与代码不符、1 处重大遗漏，导致其任务清单需要明显修订。**

代码核实后的事实基线比原报告描述的更成熟，同时也有一个原报告完全遗漏的结构性缺口：

- **引用体验的地基已大量存在**：行内引用渲染、悬停原文气泡、无效编号防误渲染、置信度徽章、SourceReader 定位与章节回溯全部已实现且带测试。原报告列为 P1 的"悬停预览"**实际已存在**。
- **最大的真实缺口是：AGENT 聊天路径完全不发射引用**。只有 FAST（纯知识问答）路径有 sources 事件；关键词路由命中"出题/生成/总结"等动作时走 `TutorAgentLoop`，检索结果只进工具结果、从不序列化。原报告的 P0 没有覆盖这一点。
- **原报告高估了三项工作**：聊天"存为笔记"已存在（`createFlowNote`）；文档大纲在处理管线中**已自动生成**；思维导图节点点击已有详情面板。
- **新发现一个授权缺口**：聊天请求的 `documentId`（UUID 字符串）直传路径未做归属校验（数值 `docId` 路径有校验）。可利用性低（UUID 不可枚举），但在做"来源子集选择"前必须先补齐授权设计。

**修订后的第一批建议（可独立交付）：**
1. **T0 引用基线测试集**（先行，固定测试集评估当前表现，避免"模型输出了标号=引用正确"的错觉）。
2. **T1.1 引用补文档标题**（SSE sources 帧加可选 `documentTitle`，tooltip 与参考列表显示标题）。
3. **T1.2 FAST 路径提示词升级为论断级行内引用**（依赖 T0 基线；AGENT 路径是否跟进列产品决策）。
4. **T1.3 documentId 直传授权修复**（安全债，小改动，且是来源子集功能的前置）。

来源子集选择、文档级建议问题、导图追问等推到第二批/第三层（理由见 §6）。

---

## 2. 原报告逐项审查结果

状态定义：✅ 已由当前代码证实｜🟡 部分证实｜❓ 尚未验证｜❌ 与当前代码不符｜⚠️ 方案存在设计问题

| # | 原报告结论 | 状态 | 本轮证据 |
|---|---|---|---|
| R1 | CitationSources 字段为 index/content/score/documentId/chunkIndex/retrievalMode，无页码/无标题/无偏移 | ✅ | `backend/.../ai/CitationSources.java:15-34`（逐字段核对）；来源定位仅靠 chunkIndex |
| R2 | 提示词只要求"回答末尾标注 [段落N]" | ✅ | `PedagogyPolicy.java:34,44,69,85`（EXPLAIN/SOCRATIC/EXAM 三段均为末尾标注） |
| R3 | 前端 `renderWithCitations` 已支持行内 chip，但模型很少内联标注 | ✅ | `citation-utils.tsx:5-63`；`MessageBubble.tsx:347-356` 已应用于 p/li/strong/em 文本节点 |
| R4 | 行内引用与"参考来源(N)"共用同一 sources 数据 | ✅ | 两者均消费 `message.sources`（`MessageBubble.tsx:347` 与 `:466-474`），单一事实来源 |
| R5 | 置信度徽章排除降级检索占位分 | ✅ | `MessageBubble.tsx:136-145`；`lib/source.ts:67-69` `hasTrustworthyScore` |
| R6 | **P1-1"引用 chip 无悬停原文预览，需新建"** | ❌ | `CitationChip.tsx:67-90` 已有 hover/focus 气泡：来源序号 + 可信相关度百分比 + content 四行摘录（line-clamp-4）；`CitationChip.test.tsx` 存在。**唯一缺的是气泡里没有文档标题** |
| R7 | **P1-5"聊天回答保存为笔记：待验证，可能缺失"** | ❌ | 已存在：`MessageBubble.tsx:9`（`createFlowNote, markChatHelpful`）、`:190-196`（保存逻辑）、`:409`（"保存为笔记"按钮） |
| R8 | **P1-4"思维导图 markmap 静态展示，节点交互缺失"** | ❌（部分） | `MindMapViewer.tsx:230-258` 已实现增强节点点击 → 详情面板（`data-enhanced-node` 委托点击 + nodeMap 匹配 + `setPanelOpen`）。缺的只是面板内"追问"入口 |
| R9 | **P2-2"闪卡 explain 无来源回溯"** | ❌（部分） | `FlashcardView.tsx:9` 头注释明确"每张卡片记录 sourceSegment，可溯源至原始文档片段"——**数据字段已存在**；但视图未渲染溯源入口（grep 仅注释命中）。真实差距=展示已有数据 |
| R10 | **P1-2"文档就绪后空白，大纲需手动生成"** | ❌（部分） | `EmbeddingPipelineService.java:39,151-154`：处理管线内 `CompletableFuture.runAsync` **自动生成大纲**；`AutoPrepareService`（`:23-25`）另有可关闭的自动准备机制。真实差距缩小为"文档级建议问题缺失"；且聊天已有 FollowUpChips（`MessageBubble.tsx:529` `message.followUps`）可复用 |
| R11 | SSE 协议（单键 JSON + [DONE]）| ✅ | `web/sse/SseStream.java`、`ai/tutor/SseEventWriter.java:18-46` |
| R12 | 上传状态机 UPLOADING/PROCESSING/COMPLETED/FAILED + 2s 条件轮询 + 15min 上限 | ✅ | `entity/Document.java:31-32`、`service/DocumentService.java:170,305`、`hooks/useSessionState.ts:39-87` |
| R13 | 多文档检索已支持（subjectId → listDocumentUuids） | ✅ | `TutorChatController.java:126-137` + `dto/ChatStreamRequest.java`（subjectId 字段，注释明确"检索范围=学科全部文档"） |
| R14 | **（遗漏）AGENT 路径不发射 sources** | ⚠️ 新发现 | FAST 路径发射 sources（`TutorRuntime.java:277-280` 单文档、`:157` 附近学科 FAST）；`TutorAgentLoop.java` 全文无任何 sources 发射（`grep writeSources/sources` 仅命中错误与 token 流）。`IntentRouter.java:17` 关键词（生成/出题/做套卷/总结…）命中即走 AGENT |
| R15 | **（遗漏）sources 发射时序 = 全部 token 之后** | ⚠️ 新发现 | `TutorRuntime.java:273-281`：sources 在 `onCompleteResponse` 中发射。流式过程中行内 `[N]` 呈纯文本，完成后才变芯片 |
| R16 | **（遗漏）documentId UUID 直传无归属校验** | ⚠️ 新发现 | `TutorChatController.java:81-105`：仅数值 `docId` 走 `verifyOwnership`；`documentId` 字符串直接 `resolvedDocId = documentId`（:97）。对照：session 路径有校验（`SessionService.resolveDocUuid:82-92`）、chunks 接口有校验（`DocumentController.java:64-68`） |
| R17 | 检索去重与截断 | ✅（补充） | `AiRagService.java:435-471`：fetchK=topK×3、多查询合并去重、topK 截断；`:659` 去重保序。**关键结论：buildContext（`【段落N】` 编号）与 buildSources 消费同一 matches 列表、同一顺序——编号对齐由构造保证，模型幻觉编号由前端 `sources.some(s=>s.index===idx)` 兜底（`citation-utils.tsx:43`）** |
| R18 | QuizVerifyBadge 存在 | ✅ | `QuizView.tsx`、`ErrorBookView.tsx` 使用 |
| R19 | 对标功能矩阵（引用交互/拒答/学习功能） | 🟡 | 引用悬停=官方帮助页未细化、多来源收敛（C 级），本轮未推翻；时效性更新见 §4 |

---

## 3. 代码证据与实际调用链（关键链路）

### 3.1 引用编号 ↔ 来源的对应机制（含失效路径）

```
检索: AiRagService.retrieveMatchesByDocUuids (AiRagService.java:391)
  → 多查询改写并行检索, fetchK=topK*3, 合并去重, topK 截断 (:435-471)
  → matches 列表（同一列表、同一顺序喂给两个消费者）
消费 A: buildContext (:762-770)   → 文本前缀【段落1..N】注入用户消息
消费 B: buildSources (:872-883)   → SourceReference(index=1..N, ...) → SSE sources 帧
前端:  SSE {sources} → message.sources (ChatRoom.tsx:344-349)
  → 正文 [N]/[段落N] 匹配 sources.index 才渲染 chip, 无效编号还原纯文本 (citation-utils.tsx:41-56)
  → chip 按 documentId+chunkIndex 深链 /source (CitationChip.tsx:33, lib/source.ts:42-45)
  → SourceReader: UUID→docId(经 session 列表) → /documents/{docId}/chunks → 按 chunkIndex 精确定位+prev/next+大纲章节 (SourceReader.tsx:55-120, source.ts:105-127)
```

**结论**：编号对齐是**构造性保证**（同列表同序），不是模型自由发挥后靠运气对上；模型幻觉编号被前端白名单过滤。多次引用同一来源 = 多个 chip 指向同一 index，前端无需去重（chip 数量与来源条数本就允许不等）；来源列表本身已由检索层去重（`:659`），空检索 → FAST 路径拒答分支（`AiRagService.java:195-197` "未在知识库中找到相关内容"）。

### 3.2 降级/同名/时序行为

- **降级检索**：`retrievalMode=lexical_fallback` 一路透传到前端；`hasTrustworthyScore`（`source.ts:67-69`）让徽章与气泡相关度%自动隐藏，显示"原文匹配（无相关度）"（`CitationChip.tsx:84`）。此链路闭环正确。
- **同名文档**：来源无 documentTitle 字段，同名问题当前不存在；**引入标题后必须带 index 序号区分**（见 §6 T1.1 设计）。
- **时序**：sources 在 token 流完后到达（R15）——流式中 chip 不存在、`[N]` 以纯文本呈现，完成后自动升级为芯片。这是现状行为，任何行内引用改造都应保持"流式中不阻塞、完成后增强"的模式。

### 3.3 授权链现状

| 路径 | 归属校验 | 证据 |
|---|---|---|
| 数值 docId（聊天） | ✅ `documentService.verifyOwnership(docId)` | `TutorChatController.java:93` |
| sessionId（聊天） | ✅ 校验 session 归属后取 docUuid | `SessionService.java:82-92` |
| subjectId（聊天） | ✅ `subjectService.verifyOwnership(subjectId)` | `TutorChatController.java:128` |
| **documentId UUID 直传（聊天）** | **❌ 无校验** | `TutorChatController.java:97` 直接采用 |
| /documents/{docId}/chunks | ✅ | `DocumentController.java:66` |

可利用性评估：UUID 为 32 位十六进制不可枚举，属于**低风险但真实的纵深防御缺口**；在引入"客户端可传 documentIds 列表"的功能前必须修复，否则子集功能会把"传单个他人 UUID"扩大为"传任意列表"。

---

## 4. 对标产品需要更新的事实

仅保留影响 EduMerge 决策的新增项（均为 C 级二手信息，日期为报道时间，未经第一手验证）：

| 发现 | 时间 | 对 EduMerge 的影响 |
|---|---|---|
| 测验/闪卡支持**手动编辑**（修正错误、删卡、补充数据） | 2026 Q4 报道 | EduMerge 已支持编辑解析/卡片（`FlashcardView.tsx:785` 解析编辑区）——**方向已对齐，无需新增任务**；验证了"可编辑性"是保留项而非负债 |
| **交互式学习概览**：把测验+闪卡+思维导图打包为单一学习格式 | 2026-09/10 报道 | 与 EduMerge 既有的"大纲 → 笔记 → 导图 → 闪卡 → 测验"六步流同构。**不改计划**；若后续做"一键学习概览"，其本质是现有步骤的编排入口，列为第三层观察项 |

原报告其余对标结论（引用交互、拒答三情形、来源管理、Studio 输出）经本轮复核无变化。**本轮无任何结论推翻原报告的对标事实，推翻的都在 EduMerge 现状侧。**

---

## 5. 修订后的优先级及决策理由

| 原编号 | 原定级 | 修订 | 理由 |
|---|---|---|---|
| P0-1 行内引用+文档标题 | P0 | **拆为 T1.1（标题）+ T1.2（提示词），维持最高优先** | 方向正确；但必须先有 T0 基线测试集（R14/R15 两个新事实使原方案范围不完整），且行内引用只在 FAST 路径有意义——AGENT 路径连 sources 都没有 |
| P1-1 悬停原文预览 | P1 | **取消** | 已存在（R6）。剩余工作"气泡补文档标题"并入 T1.1 |
| P1-2 Source Guide | P1 | **降级 + 缩小为"文档级建议问题"** | 大纲已自动生成（R10），"就绪后空白"前提不成立；剩余价值=在大纲视图补 3-4 个建议问题 chips（可复用 FollowUpChips 组件）。且注意 R15：聊天已有 message.followUps 机制，需先弄清其数据来源避免重复建设 |
| P1-3 来源子集选择 | P1 | **保留但后移**，前置 T1.3 授权修复 | 授权设计必须先行（R16）；DTO/校验/空列表语义需定义；收益真实但非最高 |
| P1-4 导图节点追问 | P1 | **降级 P2** | 点击→详情面板已存在（R8），剩余工作=面板加一个追问按钮，价值与成本同步缩小 |
| P1-5 存笔记 | P1 | **取消** | 已存在（R7） |
| P2-1 拒答结构化 | P2 | 维持 P2 | 理由不变 |
| P2-2 闪卡溯源 | P2 | **简化为"展示 sourceSegment"**（维持 P2） | 数据已有（R9），纯前端展示 |
| — | — | **新增 T1.3：documentId 授权修复**（第一批） | R16 安全债；改动极小；是来源子集的前置 |

---

## 6. 任务拆分

### 6.1 第一层：验证与基线测试（实施前必做）

**T0.1 引用固定测试集（离线评估）**
- 内容：不依赖真实模型——mock `StreamingChatModel` 返回含 `[段落1]`/`[3]`/`[99]`/重复编号/无编号的回答，跑通 `chatStreamForSubject` → `buildContext/buildSources` → SSE 帧 →（前端已有 `CitationChip.test`/`MessageBubble.test`/`SourceReader.test`）单测链。
- 断言设计基于**来源身份与引用关系**（非次数相等）：① sources 列表 = 检索返回的去重集合，index 连续；② 每个行内 chip 的 index ∈ sources.index；③ 无效编号还原纯文本；④ 降级来源不参与徽章/相关度展示；⑤ 重复引用同一 index 渲染多个 chip 均有效。
- 设施：全部复用现有 JUnit5+Mockito 与 Vitest，**不引入新依赖**。
- 产出：当前表现的基线记录（Fast 路径引用覆盖率、幻觉编号率）。**没有基线不改提示词。**

**T0.2 授权现状基线**
- 写 `@WebMvcTest`（参考 `AdminLectureQuotaSecurityTest` 切片风格）断言：仅传 `documentId` UUID（不传 docId/sessionId）时当前**无**归属校验的事实；session/subject/docId 路径已有校验。
- 产出：R16 的事实确认 + 修复用例。

**T0.3 回归基线**
- 运行 `mvn test`（含 `CitationSourcesTest`、`AiGeneratorBaseRetrievalFallbackTest`）与 `npm test`（chat 三测试）、`npx tsc --noEmit`，记录全绿基线。纯本地单测，不触基础设施。

**T0.4 需你决策的产品问题（阻塞项）**：见 §8。

### 6.2 第二层：第一批最小可行改进

**T1.1 引用来源补文档标题**
- 用户问题：多资料学习中 `[段落3]` 分不清来自哪份文档；气泡只显示"来源 3"。
- 代码证据：`CitationSources.java:15-34`、`TutorRuntime.buildSources`、`CitationChip.tsx:75`、`MessageBubble.tsx:465-525`。
- 修改范围：后端——`CitationSources.fromMatches` 与 `AiRagService.buildSources` 增加 `documentTitle`（由 `documentId` 批量查 `DocumentMapper.selectList(in uuids)` 一次取回，matches ≤ topK，无 N+1）；SSE sources 帧为每项加可选字段。前端——`SourceRef` 类型加可选 `documentTitle`；`CitationChip` 气泡标题行显示 `documentTitle`（缺失时回退"来源 N"）；"参考来源"列表项显示标题。
- 协议/DB/依赖变化：SSE 载荷加可选字段（向后兼容）；无 DB 结构变化；无新依赖。
- 前置：T0.3 基线。
- 风险与兼容：旧前端忽略新字段（现状代码按 key 取值，天然兼容）；同名文档靠"标题 + 序号"区分，不做改名联动（重命名后引用展示旧标题属可接受行为，记录之）；Milvus 匹配的 documentId 若已删文档 → 标题为 null，回退显示序号。
- 测试：后端 `CitationSourcesTest` 扩展（标题映射/缺失/null）；前端 `CitationChip.test` 扩展（有标题/无标题/同名）；手动验收：学科多文档提问，气泡与列表显示文档名。
- 完成定义：多文档回答的气泡与参考列表均显示文档标题；单文档与降级路径行为不回归；两套测试全绿。
- 估算：0.5-1 天（后端 0.5 + 前端 0.5；依据：改动点明确、测试设施现成）。

**T1.2 FAST 路径论断级行内引用（提示词升级）**
- 用户问题：学习者无法把具体论断对应到依据，末尾汇总式引用允许"局部编造但整体标注"的信任错觉。
- 代码证据：`PedagogyPolicy.java:28-91` 三段提示词均为"回答末尾标注 [段落N]"；前端行内渲染已就绪（R3/R4）。
- 修改范围：**仅后端 `PedagogyPolicy` 三段提示词措辞**——"关键论断句后紧跟 [段落N]，回答末尾仍保留『参考』区"。前端不改。
- 协议变化：无。
- 前置：**T0.1 基线 + T1.1**（无标题的行内引用价值减半）。
- 风险与兼容：① 模型遵循度未知——这正是 T0.1 基线存在的意义，迭代 2-3 轮措辞，用基线对比覆盖率与幻觉编号率；② 行内 chip 变密影响视觉——chip 已是 16px 轻量样式，验收时人工评估密度；③ 时序（R15）决定流式中以纯文本出现、完成后变芯片，属预期行为，需在验收中确认不打断阅读。
- 测试：T0.1 测试集为回归护栏（提示词变更后重跑）；`mvn test` 全绿；手动对比同一问题的 before/after 回答。
- 完成定义：典型知识问答中，主要论断句带有效行内 chip；幻觉编号率不高于基线；拒答路径（无上下文提示词）行为不变。
- 估算：1-2 天（含 2-3 轮提示词迭代与基线对比；依据：单文件改动但需评估循环）。

**T1.3 documentId 直传授权修复**
- 用户问题：安全债——聊天检索未校验 UUID 归属（R16）。
- 修改范围：`TutorChatController` 在 `resolvedDocId` 确定后统一校验归属（新增 `documentService.verifyOwnershipByUuid(uuid)` 或先查 `Document` 实体再校验 userId，一处调用覆盖 documentId 直传与 session 解析两条路径）。
- 协议变化：无（行为变化：无权 UUID 从"可检索"变为 403——正是期望）。
- 前置：T0.2。
- 风险：极低；注意 session 路径已双重校验，避免重复查询。
- 测试：T0.2 的 @WebMvcTest 由红转绿；手动：用另一账号 UUID 请求应 403。
- 完成定义：所有四条路径（docId/documentId/sessionId/subjectId）均有归属校验且测试覆盖。
- 估算：0.5 天。

**实施顺序**：T0.1→T0.2/T0.3（并行）→ T1.3 → T1.1 → T1.2。依赖图：

```mermaid
graph LR
  T01[T0.1 引用基线测试集] --> T12[T1.2 行内引用提示词]
  T02[T0.2 授权基线测试] --> T13[T1.3 授权修复]
  T03[T0.3 回归基线] --> T11[T1.1 文档标题]
  T13 --> T1P1[T1P1 来源子集（第二批）]
  T11 --> T12
```

### 6.3 第三层：后续迭代

| 任务 | 暂缓理由 | 启动条件 | 需预留的接口 |
|---|---|---|---|
| 来源子集选择（原 P1-3） | 依赖 T1.3；DTO 字段/空列表/跨学科语义需定义；非最高收益 | 第一批完成后 | `ChatStreamRequest` 预留 `documentIds` 命名；`buildDocumentFilter` 已支持 `IsIn` 列表（`AiRagService.java:847-851`），后端改造成本低 |
| AGENT 路径 sources 序列化 | **产品决策未定**（§8-1）；agent 是动作型对话，工具检索结果是否需回溯存疑 | 若决策"需要" | `ToolContext` 记录 `search_document` 工具返回的 matches，循环结束、`done` 前发射 |
| 文档级建议问题 chips | 大纲已自动生成，价值是增量；需先核实 `message.followUps` 的现有数据来源避免重复建设 | 第二批 | FollowUpChips 组件可复用；生成端点若新增必须在 `RateLimitFilter.AI_ENDPOINTS` 登记 |
| 导图面板"追问"按钮 | 面板已存在，改动小但价值一般 | 任意批次 | 面板组件预留 onSelect 回调即可 |
| 闪卡 sourceSegment 溯源展示 | 数据已有，纯展示 | 第二批 | 无 |
| 拒答结构化 error 帧 | 现状统一提示已可用 | 成本看板/埋点迭代时 | SseEventWriter error 帧预留 reason 字段 |
| 一键学习概览（对标 2026-09 交互式学习概览） | 与六步流同构，观察项 | 用户反馈要求打包入口时 | OUTLINE_STEP_MAP 已是步骤编排点 |

---

## 7. 测试矩阵与验收标准

| 场景 | 覆盖方式 | 挂点 |
|---|---|---|
| 有效/无效/重复引用编号 | 单元（离线 mock 回答） | T0.1 后端链 + 既有 `CitationChip.test`/`MessageBubble.test` |
| 无引用回答（AGENT 路径/拒答） | 单元 + 手动 | T0.1；手动确认无 chip、无参考区、无徽章（现状已如此，防回归） |
| 降级检索（lexical_fallback） | 既有 `AiGeneratorBaseRetrievalFallbackTest` 扩展 + `hasTrustworthyScore` 单测 | source.ts |
| 单文档 vs 多文档（subject） | 手动验收 | T1.1/T1.2 各自验收步骤 |
| 文档标题缺失/同名/已删文档 | 单元（CitationSourcesTest 扩展）+ 手动 | T1.1 |
| 来源筛选缺省/单选/多选/空列表/无权限（第二批） | @WebMvcTest 参数化 | 届时设计，前置 T1.3 |
| 流式取消/超时/重进会话 | 既有手动回归（ChatRoom abort/120s 超时逻辑不变，本轮不触碰） | 每批交付前跑一遍 |
| 文档处理失败/重试 | 既有 ProcessingStatusCard 流程，本轮不触碰 | — |
| 桌面 hover / 键盘 focus / 移动触控 | `CitationChip.test` 已有 focus 用例；手动补充移动端点击直达 SourceReader | T1.1 验收 |
| 旧请求兼容（不传新字段） | 单元：ChatStreamRequest 反序列化缺省值；手动：旧前端页面 | T1.3/T1P1 |

**规则**：未实际运行的测试一律不标记通过；`mvn test`/`npm test`/`npx tsc --noEmit`/`npm run lint` 四件套为每任务完成定义的一部分。

---

## 8. 风险、未决问题与需你决策的事项

1. **【决策】AGENT 路径是否需要引用回溯？** 现状：关键词命中"出题/生成/总结"等 → AGENT → 无 sources。选项 A：维持现状（动作型回答不需溯源，改动为零）；选项 B：在 `ToolContext` 捕获 `search_document` 结果并于完成前发射（中等改动）。**建议 A 起步**，第三层预留接口。若你选 B，T1.2 的验收范围要扩大。
2. **【决策】documentId 授权缺口（R16）确认修复**：我判定修复（T1.3，0.5 天），但它会让"传任意 UUID"行为从可用变 403——若有客户端依赖旧行为（理论上只有自家前端，前端总是传自己的 UUID），需你确认无此依赖。
3. **【风险】提示词改动的输出格式漂移**：T0.1 基线是护栏；若两轮迭代后行内遵循度仍低，退回"末尾汇总+带标题"（T1.1 单独交付仍有价值）。
4. **【风险】prefix cache**：`PedagogyPolicy` 系统提示是静态前缀（`AiRagService.java:801-808` 注释明示为缓存命中率设计）；改措辞会更换缓存键，之后重新稳定，属一次性成本。
5. **【未决】`message.followUps` 的数据来源未追踪**（FollowUpChips 已在 MessageBubble 使用，但建议文本从哪来——后端 done 帧 or 前端生成——本轮未查）；做"文档级建议问题"前必须先弄清，避免重复建设。
6. **【限制声明】** 对标侧 2026-09/10 两条新功能均为二手报道（C 级），未第一手验证（同地区限制原因）；EduMerge 侧 `verifyOwnershipByUuid` 的最终实现位置（Controller vs Service）留给实施时定，本轮不预设。

## 9. 本轮修改事实声明

本轮仅：读取代码与文档、git 只读查询、grep、运行一次 `rea doctor`（只读环境检查）、网页检索；**未修改任何业务代码/配置/依赖/数据库，未创建分支或提交，未运行任何会连接外部服务的测试。** 上一轮产出的 `docs/research/notebooklm-gemininotebook-benchmark-report.md` 保持原样未改动（评审差异以本报告为准）。
