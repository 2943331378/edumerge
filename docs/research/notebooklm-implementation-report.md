# NotebookLM 对标改造 · 第三轮实施报告

> 实施日期：2026-10-25　|　基线 commit：`d5432b4`（main）　|　分支：main（未提交，按约定由负责人审阅后提交）
> 依据：第二轮评审报告 `notebooklm-benchmark-implementation-review.md` 的任务编号与依赖顺序。
> 每项任务实施前均已重新核实代码与评审报告一致（零漂移），未沿用旧行号。

---

## 1. 本轮实施范围

按任务书执行并全部完成：**T0.1 引用关系测试基线、T0.2 授权缺口测试基线、T0.3 回归基线、T1.3 documentId UUID 归属校验修复、T1.1 引用来源补文档标题、T1.2 FAST 提示词论断级引用优化**。未实施（按范围排除）：来源子集选择、文档级建议问题、导图追问、闪卡溯源展示、拒答协议重构、AGENT 路径引用（未获负责人确认，未扩大范围）。

**本轮修改的业务代码**（10 个文件，+277/-15）：

| 文件 | 任务 | 改动 |
|---|---|---|
| `backend/.../service/DocumentService.java` | T1.3+T1.1 | 新增 `verifyOwnershipByUuid`（403 语义与 `verifyOwnership` 一致）、`listTitlesByUuids`（单次 in 查询） |
| `backend/.../controller/TutorChatController.java` | T1.3 | sessionId 解析只吞 `NumberFormatException`（授权异常不再被吞）；UUID 直传路径调用归属校验 |
| `backend/.../ai/CitationSources.java` | T1.1 | `fromMatches` 新增带 `titleByUuid` 的重载，sources 每项追加可选 `documentTitle`（缺失为 null） |
| `backend/.../ai/tutor/TutorRuntime.java` | T1.1 | 两条 FAST 路径公共汇点 `buildSources` 批量补标题；标题查询失败降级为无标题（不拖垮 sources 帧） |
| `backend/.../ai/PedagogyPolicy.java` | T1.2 | EXPLAIN/SOCRATIC/EXAM 三段提示词升级为论断级引用 + 保留末尾汇总 + 禁止编造标号 |
| 前端 `MessageBubble.tsx` / `CitationChip.tsx` | T1.1 | `SourceRef` 加可选 `documentTitle`；气泡与参考来源列表显示「标题 · 来源 N」，缺失回退「来源 N」 |
| 测试 3 改 2 新 | T0.x/T1.x | 详见 §3 |

**未修改**：数据库结构、SSE 事件名与既有字段、引用编号机制、依赖、其他业务文件。

---

## 2. 修改前的测试基线（T0.3）

| 套件 | 命令 | 结果 | 结论 |
|---|---|---|---|
| 后端 | `mvn test` | **342 tests / 0 failures / 0 errors** | 修改前全绿，无历史失败 |
| 前端 | `npm test`（vitest） | **188 tests / 31 files 全通过** | 修改前全绿 |
| 类型 | `npx tsc --noEmit` | 0 错误 | — |
| Lint | `npm run lint` | 0 告警（--max-warnings=0） | — |

修改前不存在失败用例；无需区分"既有失败"。环境限制：本机无 MySQL/Milvus/Redis/RabbitMQ/AI Key，仅能跑单元层（与 CI 的 `mvn clean verify` 默认套件同层）。

---

## 3. 各任务实施与证据

### T0.1 引用关系测试基线（先行，未改产品代码）

- 后端 `CitationSourcesTest` +2 用例：①`numberingFollowsMatchOrderContinuously`（编号按检索顺序 1..N 连续）；②`contextParagraphNumberingAlignsWithSseSourceIndexes`（**核心不变量**：`buildContext` 注入的【段落N】前缀与 SSE sources 帧的 index 出自同一 matches 列表同序——锁定"编号对齐是构造性保证"）。
  - 限制：`AiRagService.buildSources`（v1 同步路径）为 private，未为测试放宽可见性，v1 编号未直接锁定（与 v2 同构模式）。
- 前端 `CitationChip.test.tsx` renderWithCitations +4 用例：重复引用同一来源渲染多个有效芯片（**引用次数 ≠ 来源条数**）；空/undefined sources 时全部保持纯文本；`[段落 2]` 按映射到第二来源；无效编号还原为统一 `[N]` 格式（实施中发现的真实契约：`[段落 1]` 无效时规范化为 `[1]`，非保留原文）。
- 前端 `MessageBubble.test.tsx` +2 用例：纯降级来源（lexical_fallback）时置信度徽章整体隐藏；拒答式回答（无 sources）无参考区无徽章。

### T0.2 授权缺口测试基线（新增 `TutorChatControllerSecurityTest`，9 用例）

WebMvc 切片 + 真实 SecurityConfig/JwtAuthFilter/JwtUtils + @MockBean 业务服务（复用 `AdminLectureQuotaSecurityTest` 模式），内联同步 `asyncExecutor` 避免 SSE 异步挂起。

**基线运行结果（修复前）：9 用例 4 红，两类缺口被测试证实**：

1. **缺口 A（评审报告已识别）**：`documentId` UUID 直传无归属校验 → 3 用例红（foreign/missing/conflict 均 200）。
2. **缺口 B（本轮新发现，评审报告未记录）**：`sessionId` 路径 `resolveDocUuid` 内部虽做归属校验（403），但 Controller 用 `catch (Exception)` 把它**吞掉**后继续执行 → 200。sessionId 是可枚举小整数，该缺口风险高于缺口 A。
3. 既有防线 3 用例（docId/session/subject）状态码断言绿（注：SSE 端点 accept=text/event-stream 时 403 响应体不做 JSON 协商，无 `$.code`，测试按状态码断言）。

### T1.3 授权修复

- `DocumentService.verifyOwnershipByUuid(String)`：按 `document_id` 列查，null/非本人 → 403「无权访问此文档」（不区分"不存在"与"越权"，避免探测）。
- `TutorChatController`：`catch (Exception)` → `catch (NumberFormatException)`（授权异常放行抛出）；sessionId 解析成功（`resolvedFromSession`）时跳过 UUID 重复校验（session 路径已校验归属，避免双查）。
- **结果：9/9 全绿**；含防绕过用例（docId 本人合法 + documentId 他人 UUID → 仍 403；合法路径断言校验确被调用 `verify(documentService).verifyOwnershipByUuid`）。
- 行为变化声明：此前"传任意 UUID/sessionId 可触发检索"现在返回 403（会话非法时不再静默回退 documentId）。自家前端只传本人资源，不受影响。

### T1.1 引用来源补文档标题

- 后端：`CitationSources.fromMatches(matches, titleByUuid)` 重载，`documentTitle` 字段缺失时为 null；`TutorRuntime.buildSources` 去重收集 uuid → `listTitlesByUuids` 单次 `in` 查询（matches ≤ topK，无 N+1）→ 标题查询异常时降级无标题（增强信息不拖垮主链路）。覆盖单文档 FAST 与学科 FAST 两条路径（同一汇点）。旧签名保留委托，v1 同步端点（`RagChatController`，前端不消费）按范围未改。
- 前端：气泡与参考来源列表均为「`标题 · 来源 N`」，缺失/已删文档回退「来源 N」；**同名文档靠序号区分**（显示层保留序号）；相关度徽章、降级提示、无效编号过滤、SourceReader 深链、流式先文本后增强的时序全部未动。
- 测试：后端 +2（标题命中 / 缺失与旧签名兼容为 null）；前端 +3（气泡显示标题、缺失回退且无悬空分隔符、同名文档靠序号区分）。
- 兼容性：SSE sources 帧仅追加可选字段，旧消息（无该字段）与新前端（忽略未知字段旧后端）双向兼容。

### T1.2 FAST 提示词论断级引用（前置 T0.1/T1.1 均已通过）

- 三段提示词（EXPLAIN/SOCRATIC/EXAM）加入「论断级引用」条款：关键事实/结论/数据句末紧跟 `[段落N]`；**禁止编造标号**；过渡句/类比/引导性提问不标（避免机械堆砌）；末尾「参考/原文依据」保留且**不新增未引用的编号**；无上下文拒答路径（NO_CONTEXT_PROMPT）未动。
- 结构锁定：新增 `PedagogyPolicyTest` 4 用例断言三段提示词含论断级引用、禁编造、拒答指令且无上下文路径不含引用指令——**仅锁定静态契约，防未来误删**。
- prefix cache：静态系统提示变化会一次性更换缓存键，属预期成本，非功能回归。

---

## 4. 提示词修改前后的对照评估（如实声明）

**真实模型的 A/B 对照本轮未执行**：本机无 AI API Key 与基础设施（MySQL/Milvus/Redis/RabbitMQ），无法运行真实生成链路。Mock 测试只能验证编号映射与渲染逻辑，**不能**据此声称测得真实模型的引用遵循率——本报告不做此类声明。

为后续执行准备的评价协议（需在 dev/prod 环境由负责人或后续任务执行）：

1. 固定问题集：≥10 个知识型问题（含 2 个跨文档综合题、2 个答案不在资料中的拒答题）+ 固定资料（建议 2 份不同文档，≥20 chunks）。
2. 同模型同参数，分别在 `d5432b4`（改前）与本提交（改后）各跑一轮，保存全部回答原文。
3. 指标：**有效引用覆盖率**（含有效 `[N]` 的论断句 / 总论断句）、**无效编号率**（`[N]` ∉ sources.index 的出现次数 / 总标号数，前端会还原为纯文本）、回答完整性（长度/结构完整）、引用密度（标号/百字）、拒答题是否仍正确拒答。
4. 模型非确定性：同一输入输出会漂移，单次对比不足以下结论；每问题建议 2-3 次，看区间而非单点。
5. 退出规则（任务书 §7）：若两轮提示词迭代后有效覆盖率未改善或回答质量受损，停止堆叠规则，保留 T1.1 并记录。

---

## 5. 实际执行的测试命令与结果

| 命令 | 时机 | 结果 |
|---|---|---|
| `mvn test`（后端全量） | T0.3 基线 / T1.3 后 / T1.1 后 / T1.2 后 | 342→353→355→**359 tests，全程 0 failures 0 errors** |
| `mvn test -Dtest=CitationSourcesTest` | T0.1/T1.1 | 5/5 → 7/7 绿 |
| `mvn test -Dtest=TutorChatControllerSecurityTest` | T0.2 基线 | **4 红**（缺口证据） |
| 同上 | T1.3 修复后 | **9/9 绿** |
| `mvn test -Dtest=PedagogyPolicyTest` | T1.2 | 4/4 绿 |
| `npx vitest run src/components/chat/` | T0.1/T1.1 | 20 → **41/41 绿** |
| `npx vitest run`（前端全量） | T1.1 后 | **198/198 绿**（31 文件） |
| `npx tsc --noEmit` | T1.1 后 | 0 错误 |
| `npm run lint` | T1.1 后 | 通过（--max-warnings=0） |

新增测试 17 后端（4+9+4）+ 10 前端，合计 27 个。

## 6. 未通过、未执行及无法验证的项目

| 项 | 状态 | 原因 |
|---|---|---|
| T1.2 真实模型对照评估 | **未执行** | 无 AI Key/基础设施；协议见 §4，需后续在 dev 环境执行 |
| `@Tag("integration")` 集成测试 | 未执行 | 本机无 MySQL/Milvus/Redis（CI 定义该层需真实基础设施） |
| v1 同步端点 sources 标题 | 未改（有意） | 前端仅消费 v2 SSE；范围控制 |
| AGENT 路径 sources | 未改 | 未获负责人决策（评审报告 §8-1），按任务书不扩大范围 |
| 手动 UI 验收（多文档气泡/列表标题显示） | 未执行 | 前端 dev server + 后端全栈未运行；组件级测试已覆盖渲染逻辑，端到端视觉确认留给部署后验收 |

## 7. 已知风险、回滚方式与后续任务

**风险**：
1. 提示词变更的实际遵循度未知（§4 协议待执行）；最坏情形按退出规则回退提示词 commit 即可，T1.1/T1.3 不受影响。
2. 授权修复把"传他人 UUID/sessionId"从 200 变 403——若有未知客户端依赖旧行为（理论上仅自家前端），表现为其请求被拒；自家前端只传本人资源。
3. 标题查询为每次 sources 序列化增加一次 DB 查询（in 单条，≤ topK 个 uuid）；量级可忽略，且失败已降级。

**回滚**：所有改动未提交且按任务隔离——T1.3 回滚 = 还原 `TutorChatController.java` + `DocumentService.verifyOwnershipByUuid` 段（测试会同步红，属预期）；T1.1 回滚 = 还原 `CitationSources.java`/`TutorRuntime.java`/两个前端组件（前端测试同步红）；T1.2 回滚 = 还原 `PedagogyPolicy.java`（`PedagogyPolicyTest` 同步红）。三者互相独立。

**后续任务（第三层，未启动）**：来源子集选择（前置 T1.3 已就绪）、AGENT 路径引用（待决策）、文档级建议问题（先核实 followUps 数据来源）、导图面板追问按钮、闪卡 sourceSegment 展示、拒答结构化。

## 8. 事实声明

本轮修改了上表 10 个业务/测试文件，均为任务书授权范围内的最小改动；`git status` 除上述与 `docs/research/`（含本报告与前三轮文档）外无其他变更；未提交、未安装依赖、未执行迁移、未访问外部系统。所有测试结论均来自本会话实际执行并附数字，无虚报；Mock 测试的范围限制已在 §4 明示。
