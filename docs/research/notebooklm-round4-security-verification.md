# 第四轮第一批 P0 安全收尾 — 限定范围安全验证报告

- 日期：2026-10-25
- 基线：`notebooklm-round4-p0-security-report.md`（缺口 C/D 修复后的工作区，未提交）
- 本轮性质：**纯验证轮**。仅新增/修改测试文件与本报告；未改任何产品代码、前端、数据库结构、端点与依赖；未执行任何 Git 提交或破坏性操作。前几轮未提交工作全部原样保留（`git status` 证实）。
- 验证方式：@WebMvcTest 切片（加载真实 `SecurityConfig` + `JwtAuthFilter`，仅 mock 业务 Service）+ AiRagService 静态入口审计。**这是自动化单元/切片级证据，不是运行时集成验证**；两者边界见 §6–§7。

---

## 1. 三个聊天 Controller 的实际参数解析顺序（语义定义依据）

以下顺序逐行读自当前工作区代码，测试断言全部据此编写，无猜测成分。

### POST /chat/v2/stream（TutorChatController.java:90-177）

1. `docId`(字符串→Long，NumberFormatException 静默忽略) → 非 null 即 `documentService.verifyOwnership(docId)`（他人/不存在 → 403）
2. `sessionId` 非空 → `Long.parseLong`（**只吞 NFE**）→ `resolveDocUuid(sessionId)`（内部含会话归属校验，他人会话 → 403）；成功则**覆盖** `resolvedDocId` 并标记 `resolvedFromSession`
3. `!resolvedFromSession && documentId 非空非 blank` → `verifyOwnershipByUuid(documentId)`（他人/不存在 → 403）
4. message 空校验（SSE 错误返回）
5. `SseStream.open`（仅设响应头，不提交响应、不启动异步）
6. `subjectId` 非 null → `subjectService.verifyOwnership(subjectId)`（403）+ `listDocumentUuids`（空列表 → SSE 错误返回）
7. **空范围检查**：`subjectUuids == null && documentId 空/blank` → 400（`请先选择文档或学科后再开始对话`）
8. 异步分发：subjectUuids 非空 → `tutorRuntime.handleSubject`（学科优先）；否则 `tutorRuntime.handle`（documentId 为检索范围，docId 仅透传作历史关联）

### POST /chat/stream（LearningChatController.java:99-141）

① docId 归属校验 → ② subjectId 归属校验+文档列表 → ③ sessionId 解析（覆盖，只吞 NFE）→ ④ 非session来源 documentId `verifyOwnershipByUuid` → ⑤ 空范围 400 → ⑥ message 空校验 → ⑦ 异步 `chatStreamForSubject`（学科优先）/ `chatStream`。
（message 校验与 v2 的先后顺序不同，但两条路径都 fail-closed，无安全差异。）

### POST /rag/chat（RagChatController.java:48-81，无 subjectId）

① docId 归属校验 → ② sessionId 解析（覆盖，只吞 NFE）→ ③ 非session来源 documentId `verifyOwnershipByUuid` → ④ 空范围 400（`请先选择文档后再开始对话`）→ ⑤ 同步 `aiRagService.chat`。

### 组合语义结论（从上述顺序推导）

| 语义 | 内容 |
|---|---|
| **session 覆盖** | sessionId 有效时其解析出的 UUID 覆盖 documentId 参数；被覆盖值不进入任何校验或读取路径（覆盖发生在校验之前） |
| **所有定位字段都要过校验** | docId、sessionId、documentId、subjectId 各自独立校验；任何一个非法（403）即拒绝，即使另一字段合法或本字段最终不被用作检索范围 |
| **docId 不构成检索范围** | 数值 docId 只做归属校验并透传给历史记录；检索范围永远是 UUID（documentId/学科列表）。仅带合法 docId 的请求 → 400 fail-closed |
| **学科优先但不豁免** | subjectId 与 documentId 同传时检索走学科范围，documentId 仍必须通过归属校验 |
| **空/空白即拒绝** | 四个定位字段全空或全 blank（含空格）→ 400，不进入检索 |

---

## 2. 参数组合矩阵与测试覆盖

新增 **24** 个用例（v2 6 个 + /chat/stream 10 个 + /rag/chat 8 个），加上既有 25 个安全用例，合计 49 个。✅=本轮新增，○=既有用例。

| # | 组合 | /chat/v2/stream | /chat/stream | /rag/chat | 预期 |
|---|---|---|---|---|---|
| 1 | 本人 session + **他人** documentId | ✅ `sessionResolutionOverridesForeignDocumentIdParamWithSessionScope` | ✅ `oldStreamSessionResolutionOverridesForeignDocumentId` | ✅ `v1SyncSessionResolutionOverridesForeignDocumentId` | 放行；检索 scope = session 解析的本人 UUID（捕获参数断言）；他人 documentId 被覆盖前不会触达校验（打桩 403 反证） |
| 2 | 本人 session + 本人 documentId | ○ `verifyOnlyRunsOncePerRequest` | —（同构，#1 覆盖） | —（同构，#1 覆盖） | 放行；scope=session UUID；不重复校验 |
| 3 | **他人** session + 本人 documentId | ○ `sessionIdPathRejectsForeignSessions`（单独）+ NFE-only catch 语义 | ✅ `oldStreamForeignSessionWithOwnDocumentIdStillForbidden` | ✅ `v1SyncForeignSessionWithOwnDocumentIdStillForbidden` | 403；`verifyNoInteractions` 证明零检索 |
| 4 | 本人 docId + **他人** documentId | ○ `conflictingFieldsCannotBypassDocumentIdCheck` | ✅ `oldStreamOwnNumericDocIdDoesNotAuthorizeForeignDocumentUuid` | ✅ `v1SyncOwnNumericDocIdDoesNotAuthorizeForeignDocumentUuid` | 403；零检索 |
| 5 | 非数字 sessionId + 本人 documentId | ✅ `nonNumericSessionIdFallsBackToOwnDocumentId` | ✅ `oldStreamNonNumericSessionIdFallsBackToOwnDocumentId` | ✅ `v1SyncNonNumericSessionIdFallsBackToOwnDocumentId` | 放行；退回 documentId 直传路径（断言 `verifyOwnershipByUuid` 被调用 + chat/chatStream scope=documentId） |
| 6 | 非数字 sessionId + **仅**本人 docId | ✅ `nonNumericSessionIdWithOnlyOwnNumericDocIdIsRejectedFailClosed` | ✅ `oldStreamNonNumericSessionIdWithOnlyNumericDocIdRejectedFailClosed` | ✅ `v1SyncNonNumericSessionIdWithOnlyNumericDocIdRejectedFailClosed` | **400 fail-closed**（docId 合法但不构成检索范围）；零检索 |
| 7 | 非数字 sessionId + 本人 subjectId | —（同构代码，由 /chat/stream 覆盖） | ✅ `oldStreamNonNumericSessionIdWithSubjectScopeStillStreams` | n/a（无 subjectId） | 放行；学科范围 |
| 8 | 非数字 sessionId 单独 | ○ `invalidSessionIdAloneIsRejectedInsteadOfFallingBackToGlobal` | ○（缺失即 400 的等价路径） | ○（同左） | 400；零检索 |
| 9 | **他人** docId + 本人 documentId | ✅ `foreignNumericDocIdIsCheckedEvenWhenOwnDocumentIdProvided` | ✅ `oldStreamForeignNumericDocIdCheckedEvenWithOwnDocumentId` | ✅ `v1SyncForeignNumericDocIdCheckedEvenWithOwnDocumentId` | 403（docId 位于解析链第一位）；零检索 |
| 10 | 本人 docId + 本人 documentId | —（透传细节，由 #5/#1 锁定 scope） | —（同左） | ✅ `v1SyncOwnDocIdAndOwnDocumentIdCoexistWithDocumentScope` | 放行；scope=documentId，docId 原值透传 |
| 11 | 本人 subjectId + 本人 documentId | ✅ `ownSubjectWithOwnDocumentIdPrefersSubjectScope` | ✅ `oldStreamOwnSubjectWithOwnDocumentIdPrefersSubjectScope` | n/a | 放行；`handleSubject`/`chatStreamForSubject` 收到完整学科 UUID 列表；单文档路径 never |
| 12 | 本人 subjectId + **他人** documentId | ✅ `ownSubjectDoesNotBypassForeignDocumentIdCheck` | ✅ `oldStreamOwnSubjectDoesNotBypassForeignDocumentIdCheck` | n/a | 403（学科合法不豁免 documentId 校验）；零检索 |
| 13 | 本人 subjectId 单独 | ○ `ownSubjectScopeStillStreamsWhenDocumentIdMissing` | ○（结构相同） | n/a | 放行；学科范围 |
| 14 | 定位字段全缺失 | ○ `missingAllLocatorFieldsIsRejectedWithoutRetrieval` | ○ `oldStreamRejectsMissingScopeWithoutRetrieval` | ○ `v1SyncRejectsMissingScopeWithoutRetrieval` | 400；零检索 |
| 15 | 定位字段全空白（空串/空格） | ○ `blankLocatorValuesAreRejectedLikeMissingOnes` | ✅ `oldStreamBlankLocatorsRejectedLikeMissing` | ✅ `v1SyncBlankLocatorsRejectedLikeMissing` | 400；零检索 |

要求 3 列出的六类组合全部落表：#1（session+documentId）、#4/#9/#10（docId 与 documentId 冲突及本人组合）、#5–#8（非数字 sessionId 组合）、#11/#12/#13（subjectId 与文档范围）、#14/#15（无定位/空白）。

### 「不进检索、不输出他人 sources」的证明方式

- **拒绝类用例**（#3/#4/#6/#8/#9/#12/#14/#15）：全部断言 `verifyNoInteractions(tutorRuntime)` 或 `verifyNoInteractions(aiRagService)`——检索运行时/检索服务零调用，sources 帧（SSE）与 `sources` 字段（JSON）在物理上不可能产生；拒绝均发生在异步分发启动之前，同步返回 400/403。
- **放行的覆盖类用例**（#1/#5/#10/#11）：用 ArgumentCaptor 断言实际传入检索的 scope 参数恒为本人 UUID 或本人学科 UUID 列表——即使请求里携带了他人 documentId，该值也从未到达检索层。

---

## 3. AiRagService 可达聊天入口审计（要求 5）

逐入口静态读码结论（文件：`backend/src/main/java/com/edumerge/ai/AiRagService.java`）：

| 入口 | 空范围防御 | 结论 |
|---|---|---|
| `chat(...)` 3 个重载 → 汇入 6 参版（:189） | `documentId == null \|\| isBlank` → `BusinessException`（:192-194） | ✅ 无全库路径 |
| `chatStream(...)` 5 个重载 → 汇入 10 参版（:268） | 同上（:276-278），随后 `List.of(documentId)` | ✅ |
| `chatStreamForSubject(userMessage, docUuids, ...)`（:288） | 自身无守卫，直接透传 `chatStreamInternal` | 下游统一守卫兜底（见下）；上游两个控制器均先拒绝空学科列表（LearningChatController:112、TutorChatController:138） |
| `retrieveMatches(userMessage, documentId, sectionId)`（:393，public） | null/blank → 转为 null 列表交给下游 | ✅ 由下游统一守卫拒绝 |
| `retrieveMatchesByDocUuids(userMessage, docUuids, sectionId)`（:399） | **统一守卫**：`docUuids == null \|\| isEmpty` → `BusinessException`（:404-406）；`scopeKey` 的 `"global"` 分支已删除（:417 仅 `String.join`） | ✅ 所有路径的最终汇聚点 |
| `chatStreamInternal`（:299） | 自身不检索，调用 `retrieveMatchesByDocUuids` | 其 `catch(Exception)`（:310-317）会把守卫异常降级为 SSE 错误文本——**这是拒绝的呈现层，不是漏放**：捕获发生时检索尚未执行 |

**过滤与缓存链路**：

- `buildDocumentFilter`（:862）对 null/空列表返回 null，但该路径在统一守卫**之后**不可达——`buildCombinedFilter` 只会被非空 `docUuids` 调用（:436），因此 `searchMilvus`（:575）的每次检索都携带 `IsEqualTo`/`IsIn("document_id", ...)` 过滤，不存在无过滤检索。含空白串元素的最坏情况是 `document_id IN ('')`（命中为零），同样不是全库。
- 检索缓存 key = `rag:cache:{userId}:{scope}:{queryHash}`（:411），scope 由非空 UUID 列表 join 而来，无 `"global"` key；聊天链路的检索运行在控制器捕获的 SecurityContext 内（v2:156、learning:160 均显式 `setContext`），userId 恒为真实值。无安全上下文时的 `"anon"` 共享（:415）仅存在于后台任务路径，后台任务不调用聊天检索。

**相邻面（非聊天入口，顺带静态确认）**：

- `SearchDocumentTool`（AGENT 路径）：subject 分支判 `!= null && !isEmpty`（:42）；单文档分支判 `== null`（:63），空白串 documentId 会落入服务层统一守卫被拒（以工具错误文本返回，无检索）。
- `AiGeneratorBase` 的两处检索（:130、:154）恒带 `document_id` `IsEqualTo`/`IsIn` 过滤（生成类管线，归属校验在各自主控制器，属既有审计范围）。

**审计结论：未发现任何通过 null、空集合、空白字符串或异常回退意外触发全库检索的可达路径。**

---

## 4. 测试结果

| 套件 | 结果 |
|---|---|
| `TutorChatControllerSecurityTest` | **19/19 绿**（既有 13 + 本轮 +6） |
| `LegacyChatEndpointsSecurityTest` | **26/26 绿**（既有 8 + 本轮 +18） |
| `AiRagServiceScopeGuardTest` | 4/4 绿（既有，未改动） |
| 目标三类合计 | **49/49 绿** |
| 后端全量 `mvn test` | **Tests run: 399, Failures: 0, Errors: 0, Skipped: 2**，BUILD SUCCESS（上轮 375 + 本轮 24） |
| Skipped: 2 | `AgentControllerTest` 两个既有手动跳过用例（`Requires full Spring context + DB + JWT security — run manually`），与本轮无关，非本轮引入 |

本轮改动面（`git status` + `git diff` 核对）：仅 `TutorChatControllerSecurityTest.java`、`LegacyChatEndpointsSecurityTest.java` 两个测试文件（均为未跟踪新文件的内含修改）+ 本报告；**产品代码零改动**。

一个实现细节的静态确认：v2 的空范围 400 检查位于 `SseStream.open` 之后，`SseStream.open`（SseStream.java:66-86）只设置两个响应头并构造 emitter——不提交响应、不启动异步（异步由 Spring 在控制器正常返回 SseEmitter 后启动），因此该 400 在真实容器同样可达；切片测试的 400 断言与此一致。

---

## 5. 事实分级

- **自动化证明（切片/单元级）**：§2 矩阵全部 49 用例、§4 结果。覆盖真实 SecurityConfig+JwtAuthFilter 过滤链与控制器控制流；业务 Service 为 mock，按其真实契约打桩（`verifyOwnership*` 他人/不存在 → 403；`resolveDocUuid` 他人会话 → 403）。
- **静态读码证明**：§1 解析顺序、§3 入口审计、SseStream.open 行为。
- **未验证（需运行时环境）**：见 §6。

---

## 6. 仍存在的未知项

1. **真实数据下的归属语义**：`verifyOwnershipByUuid`/`resolveDocUuid`/`subjectService.verifyOwnership` 对真实 MySQL 数据的行为（切片中以 mock 表达契约；两者此前已有各自的单测/使用历史，但"切片+mock → 真实库"的等价性未运行时确认）。
2. **Milvus 过滤执行**：`IsIn("document_id", uuids)` 在真实集合上的下推与命中（静态确认恒带过滤；执行正确性与多文档学科场景的实际效果未运行时确认）。
3. **网关/反代行为**：400/403 经过 Nginx（含宝塔 `proxy_cache` 配置）后的最终状态码与响应体；SSE 错误帧在代理下的透传。
4. **旧端点调用面**：`/chat/stream`、`/rag/chat` 是否仍有真实外部调用方（需服务器 access log，上轮已记录为未知；与本轮验证无直接关系，但影响后续下线决策）。
5. **性能项（非安全项）**：学科文档数很大时 `IsIn` 过滤的检索延迟。

## 7. 开发环境集成验证前置条件与步骤（未执行，禁止伪称已验证）

环境要求：dev MySQL / Milvus / Redis / RabbitMQ（或 `mvn test -Pintegration` 所需本机基础设施）、`JWT_SECRET`（dev 配置）、AI Key。

1. 准备账号 A、B；各上传 ≥1 份文档并等待向量化完成（状态「已完成」）；A 建一个含 2 份文档的学科、发起一次文档对话形成会话（取 sessionId）。
2. 用 A 的 token 以 HTTP 直连 dev 后端重放矩阵中可运行时复现的行，重点：
   - 无定位字段 / 全空白 → 期望 400，响应体业务消息；
   - B 的 documentId / B 的 sessionId / B 的 subjectId（各自单独与组合）→ 期望 403；
   - A 的 session + B 的 documentId → 期望 200/正常流，回答与 sources **全部来自 A 会话文档**（逐条核对 sources 的 documentTitle/内容不出现 B 的任何片段）；
   - 非数字 sessionId + A 的 docId → 期望 400；
   - A 的 subjectId + B 的 documentId → 期望 403。
3. 断言方式：HTTP 状态码 + SSE 帧内容（token/sources）+ JSON `sources` 字段；B 侧数据零出现。
4. 可选补充：`mvn test -Pintegration` 跑 `@Tag("integration")` 用例（需本机 MySQL/Milvus/Redis）。

## 8. 结论

**当前安全修复具备进入开发环境集成验证的条件。** 依据：

1. 三个聊天端点的参数组合语义已由 49 个切片用例锁定，要求 3 的六类组合全覆盖；所有拒绝路径证明零检索调用（sources 不可能产生），所有放行路径证明检索 scope 恒为本人资源。
2. AiRagService 全部可达聊天入口审计完毕：空范围统一拒绝，无 `"global"` 回退，`searchMilvus` 恒带文档过滤——null/空集合/空白串/异常回退四类路径均不存在全库触发。
3. 后端全量回归 399/0/0 绿，本轮产品代码零改动，前几轮修复原样未动。
4. §6 剩余未知项全部属于"需要真实基础设施的运行时确认"，且正是开发环境集成验证（§7 步骤）的目的本身——不存在已知的、会阻止集成验证开展的问题。
