# 第四轮第一批（P0 安全收尾）· 实施报告

> 日期：2026-10-25　|　基线：第三轮未提交工作区（HEAD `d5432b4` 之上）　|　本轮未提交 Git、未装依赖、未改数据库
> 依据：`notebooklm-round3-acceptance-and-round4-plan.md` §1.3 缺口 C/D 与 §3.2 第一批任务

---

## 1. 实施前状态确认（阶段一）

- 工作区 13 项变更与第三轮交付完全一致（未覆盖、未重置）；HEAD `d5432b4`。
- 控制流核实与验收报告一致：v2 缺口 C（`TutorChatController` null 守卫放行 → `AiRagService:410` scopeKey="global" 无过滤全库检索）；旧端点缺口 D（`LearningChatController:125`、`RagChatController:58` 吞 403 + UUID 无校验 + 空范围放行）。
- **调用面证据（决定缺口 D 方案）**：
  - `docs/CHAT-TUTOR-OPTIMIZATION-PLAN.md:413,760` —— 项目文档明示「**兼容旧客户端可保留 `/chat/stream`**；新前端用 `/chat/v2/stream`」，即保留旧端点的动机是仓库外旧客户端兼容假设；
  - `docs/OPS-RUNBOOK.md:133,338` —— `/api/chat/stream` 在运维清单中，Nginx 已用覆盖全部流式端点的正则（不区分新旧）；仓库 Nginx 配置同；
  - **未知项**：服务器访问日志（本机不可得）无法证实/证伪外部调用面。
- **决策：方案 B（修复保留）**。理由：任务规定"没有调用面证据时不得选择破坏兼容性的方案"，而项目文档明示旧客户端兼容意图 + 无日志证据 → 410 下线不具备条件；方案 B 以最小成本消除全部三个漏洞且零兼容性风险。**410 下线转为后续建议**（见 §6），启动条件=服务器 access log 调查确认无调用。

## 2. 缺口 C 修复（v2 全库检索）

**修复前控制流**：四定位字段全空（或 sessionId 非数字回退后为空）→ `resolvedDocId=null` 绕过两处归属校验 → `chatStream(message, null, …)` → `retrieveMatchesByDocUuids(query, null, …)` → `scopeKey="global"` + `buildCombinedFilter(null)=null` → **无用户过滤的全库 Milvus 检索** → 回答与 sources 帧返回任意用户文档内容。任意登录用户可复现，无需凭证知识。

**修复后控制流（双层防御）**：
1. **Controller 同步拒绝**（`TutorChatController.java` 学科段之后）：`finalSubjectUuids == null && (finalDocUuid == null || isBlank)` → `ResponseStatusException(400, "请先选择文档或学科后再开始对话")`，在 `CompletableFuture.runAsync` 之前抛出——**不进入检索流程、不建立 SSE、不可能发出 sources 帧**。blank 与 null 同拦（首轮实现只判 null，被新增测试 `blankLocatorValuesAreRejectedLikeMissingOnes` 抓住后补齐——该测试先行证明了防御的价值）。
2. **服务层纵深**（`AiRagService.java` 三处）：
   - `retrieveMatchesByDocUuids`：`docUuids` null/empty → `BusinessException`，**"global" scopeKey 分支物理删除**（代码注释声明：系统无显式授权的全局检索入口；未来如需管理员跨库，必须新增显式参数+角色校验，不复用"缺省即全局"）；
   - `chat(...)`（v1 同步入口）与 `chatStream(...)` 完整版（单文档流式入口）：documentId blank → `BusinessException`。
   - 流式内部 `chatStreamInternal` 的 catch 会把该异常转为 SSE 错误文本（"检索失败: …"）——作为 controller 漏拦时的最坏降级语义（错误消息而非全库检索）。
3. **AGENT 不受影响**（静态核实）：`SearchDocumentTool.java:57` 对 `ctx.docUuid()==null` 已返回 `{"error":"未指定文档"}`，从不依赖 global 检索；学科分支列表非空。

**范围分类**（任务二阶段要求）：文档范围（单/多 UUID，逐一验归属）、学科范围（`subjectId` 验归属后取全列表）、显式全局范围（**当前不存在**；防御层显式拒绝，未来需显式参数+角色授权）。

**协议/缓存影响**：SSE 事件结构、引用编号、sources 字段（含 documentTitle）零变化；缓存 key 格式不变，仅 "global" 这个非法 scope 不再产生——存量 global 缓存条目按既有 TTL（120s）自然过期，无需清理。合法请求（本人文档/会话/学科）行为不变，由回归测试证明。

## 3. 缺口 D 修复（两个旧端点，方案 B）

`LearningChatController /chat/stream` 与 `RagChatController /rag/chat` 各做与 v2 同源的三段修复：
1. sessionId 解析 `catch (Exception)` → `catch (NumberFormatException)`（授权 403 放行抛出）；
2. UUID 直传路径调用 `documentService.verifyOwnershipByUuid`（session 解析成功时跳过，避免双查）；
3. 空范围同步 400（`/chat/stream` 含学科豁免；`/rag/chat` 无学科概念，消息为"请先选择文档"）。

`RagChatController` 另有一处结构性修正：原 `sessionId … else if (docId != null) verifyOwnership` 的 else-if 使 sessionId 分支跳过 docId 校验，现已改为两段独立校验（docId 有值即验）。

`LearningChatController:168` 的 sources 无标题（第三轮验收指出的覆盖缺口）**本轮未改**——标题是产品功能非安全问题，且该端点列入下线候选；若下线则自然消解，若保留到下轮再补（记录于 §6）。

## 4. 测试清单与实际结果（全部本机真实执行）

| 测试类 | 用例 | 结果 |
|---|---|---|
| `TutorChatControllerSecurityTest`（第三轮 9 + 本轮 +4） | 四空拒绝且 `verifyNoInteractions(tutorRuntime)`（不触检索、不可能发 sources）；blank 定位值同拒；非法 sessionId 不回退 global；学科范围豁免正常流式 | 13/13 绿 |
| `AiRagServiceScopeGuardTest`（新，4） | ByDocUuids null/empty 拒绝；retrieveMatches null/blank 拒绝；sync chat null 拒绝 | 4/4 绿 |
| `LegacyChatEndpointsSecurityTest`（新，8） | 两旧端点各 4：他人会话 403（原被吞）、他人 UUID 403、空范围 400 且 `verifyNoInteractions(aiRagService)`、本人文档正常（流式/同步各一） | 8/8 绿 |
| 后端全量 `mvn test` | — | **375 tests / 0 failures / 0 errors**（第三轮 359 + 本轮 16） |
| 前端全量 `npx vitest run` | — | **198/198 绿**（本轮未动前端） |
| `npx tsc --noEmit` / `npm run lint` | — | 0 错误 / 通过 |

第三轮成果无回归：授权矩阵（含 `verifyOnlyRunsOncePerRequest`）、标题链、编号对齐、提示词契约用例全部仍绿（在全量 375 内）。

**测试过程记录**：① 首轮 gap-C 实现只判 null 漏 blank，被测试抓住后修复；② 测试切片的 MockMvc 未注册 ControllerAdvice（旁证：第三轮 403 用例一直无 JSON body，靠内建 ResponseStatusExceptionResolver），BusinessException 在切片中会 500——controller 层因此改用与授权 403 同机制的 `ResponseStatusException(400)`（内建解析器保证状态码；生产环境 advice 补 Result 载荷），服务层保留 BusinessException（chatStreamInternal 转 SSE 消息、单元测试直证）。

## 5. Diff 审计

本轮新增产品代码改动仅 4 处：`TutorChatController`（+8 行范围检查）、`AiRagService`（+19 行三层防御）、`LearningChatController`（+16 行三段修复）、`RagChatController`（+25 行三段修复）；测试 2 新 1 扩。第三轮其余文件（CitationSources/PedagogyPolicy/TutorRuntime/DocumentService/前端全部）**本轮零改动**。无无关功能混入；未提交、未安装依赖、未改 DB/协议。

## 6. 未验证事项与后续建议

**未验证（如实声明，不得视为已验证）**：
1. **真实部署调用面**：`/chat/stream`、`/rag/chat` 是否有仓库外调用方——本机无服务器 access log，**未知**。这正是选择方案 B 而非 410 的原因。
2. 全栈行为（真实 Milvus 检索、SSE 端到端、403/400 在网关/Nginx 后的实际响应）——单元/切片层已证，未跑集成。
3. 旧客户端（若存在）对新 400 行为的兼容表现——无法在仓库内验证。
4. 第三轮遗留：真实模型提示词对照（T4.3，方案在验收报告 §2）。

**后续建议**：
- **下线路径（需你批准后执行）**：在服务器查 access log（如 `grep -c "POST /api/chat/stream" access.log`）确认无外部调用 → `/chat/stream`、`/rag/chat` 返回 410（一个发布周期观察）→ 物理移除，同时消解 `LearningChatController:168` 标题缺口与两套重复防御的维护成本。
- 若保留旧端点超过一个周期，下轮补齐其 sources 标题（一行换新签名）。

## 7. 最终结论

- **缺口 C（v2 全库检索）：已修复**——Controller 同步 400 + 服务层三处防御 + "global" 分支删除，4 个新用例 + 4 个服务层用例证明（自动化测试层）。
- **缺口 D（旧端点）：已修复（方案 B 修复保留）**——三段修复与 v2 对齐，8 用例证明；**下线决策阻塞于服务器日志证据**，已转为带启动条件的后续建议。
- 诚实边界：以上均为**单元/切片测试 + 静态控制流**层面的事实；真实部署的调用面、网关行为、集成链路未验证（§6）。第三轮全部成果无回归（后端 375/0/0、前端 198/198）。
