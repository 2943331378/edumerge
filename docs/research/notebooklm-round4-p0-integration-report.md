# 第四轮 P0：开发环境集成验证报告

> 验证对象：三个聊天端点的数据隔离、检索过滤与错误响应行为（运行时验证）
> 前置文档：`docs/research/notebooklm-round4-security-verification.md`（静态验证 + 参数组合契约）
> 验证日期：2026-10-28
> 结论：**通过开发环境安全验收**（28/28 用例符合预期，0 跨用户泄漏；反向代理链路未验证，见 §6）

---

## 1. 实际运行环境与版本

| 组件 | 版本 | 说明 |
|---|---|---|
| 操作系统 | Windows 10 (10.0.26220) x64 | 本机开发环境，与生产完全隔离 |
| Java | OpenJDK 17.0.14 LTS | |
| Spring Boot | 3.2.4 | `backend/target/edumerge-backend-1.0.0.jar`，由含全部 P0 修复的当前工作区构建 |
| MySQL | 8.0.31（本机服务） | 数据库固定使用本地 `edumerge` 库 |
| Redis | 7.4.10 | 复用本地已有容器 `edumerge-redis-dev`（:6379） |
| Milvus | v2.3.5 | 复用本地已有容器 `milvus-standalone`（:19530，含 etcd/minio） |
| RabbitMQ | 3.13.7 | 复用本地已有容器 `edumerge-rabbitmq-dev`（AMQP 宿主端口 **15673**） |
| 模型凭据 | DeepSeek / DashScope | 系统环境变量注入，28 个用例中的 AI 调用全部成功 |

**环境纠偏记录（诚实记录，非失败）**：

1. 初次运行时曾自建 `ev-rabbit/ev-redis/ev-milvus` 容器用于隔离验证；按复核要求**全部删除**，改为复用本地既有容器。
2. 旧后端进程曾以 dev profile 默认配置启动（指向 `edumerge_dev`），导致首轮上传的 A1/B1 向量化失败（`Table 'edumerge_dev.document_chunks' doesn't exist`，消息进 DLQ）。本轮修正方式为**运行时环境变量覆盖**（`SPRING_DATASOURCE_URL` 指向 `edumerge`、`SPRING_RABBITMQ_PORT=15673`），未修改任何产品代码。启动日志确认生效：`jdbcUrl.........................jdbc:mysql://localhost:3306/edumerge`。重启后文档恢复任务（DocumentProcessingRecoveryJob）自动把 A1/B1 重新处理为 COMPLETED，DLQ 积压随之消解。原始失败证据保留于旧日志（2026-10-25 error 滚动文件）。
3. 健康检查 `/api/actuator/health` 返回 503，唯一原因是 `MailHealthIndicator`（本地无 SMTP）——与数据库、Redis、MQ、Milvus 无关，不影响本轮任何用例。
4. 自建容器清理结果：`ev-milvus/ev-rabbit/ev-redis` 已 `docker rm -f`，无残留 ev-* 卷/网络。

**关于后端代码版本含 P0 修复的确认**：jar 由当前工作区构建（该工作区即任务 B 跑通 49 个安全测试的同一份代码）；本轮运行时行为（400/403/会话优先/学科优先/拒绝即不检索）与任务 B 单元测试断言逐一吻合，构成双重确认。

## 2. 测试账号与虚构资料标识

**不记录任何令牌或密钥。** 账号口令仅在本地执行记录中出现，不写入本报告。

| 标识 | 值 | 归属 |
|---|---|---|
| 测试账号 A | `secverify_a`（users.id=228） | 专为本轮创建 |
| 测试账号 B | `secverify_b`（users.id=229） | 专为本轮创建 |
| 文档 A1 | id=33，uuid `beb630212eae45f781cea4448abc62c7`，标题 verif-doc-A1，主题=量子纠缠 | A 所有 |
| 文档 A2 | id=34，uuid `bb1aec54f0034a50b3e0d061ee4e1923`，标题 verif-doc-A2，主题=宋代海上贸易 | A 所有 |
| 文档 B1 | id=35，uuid `c3c5a0a1e88343aa95885b4967d5710a`，标题 verif-doc-B1，主题=黑洞蒸发 | B 所有 |
| 学科 | id=6「SecVerify-Subject」，A 所有，已挂载 A1+A2 | B 无含文档学科 |
| 会话 | 33（A×A1）、34（A×A2）、35（B×B1） | |

**哨兵词（跨用户泄漏检测基准）**：A1=`ALPHA-SENTINEL-7749`、A2=`SONG-SENTINEL-3312`、B1=`HAWKING-SENTINEL-9905`。
判据：B 的任何响应不得含 A 的两个哨兵词及"量子纠缠/海上贸易"主题内容；A 的任何响应不得含 B 的哨兵词及"黑洞"主题内容。

## 3. 接口契约（验证前确认，Phase 1 第 6 项）

契约由任务 B 报告依据三个 Controller 的实际解析顺序定义，本轮**运行时复核一致，无待决策项**：

1. **无定位字段 / 全空白定位字段** → 同步 400（`请先选择文档后再开始对话`），不进入检索。
2. **非数字 sessionId** → 仅吞格式错误（`sessionId 格式非法` WARN），回退到其余定位字段；若其余字段只有数字 docId 或为空 → 400 fail-closed（数字 docId 只做归属校验，不构成检索范围）。
3. **有效 sessionId 优先于 documentId**：会话解析成功即以会话文档为检索范围，同传的 documentId 参数不参与范围。
4. **subjectId 优先于文档范围，但不豁免 documentId 校验**：同传他人 documentId 仍然 403。
5. **一切越权（他人 documentId UUID / 他人 docId / 他人 sessionId / 他人 subjectId）→ 403，且拒绝发生在检索之前**。

## 4. 运行时安全矩阵（Phase 2）：28/28 符合预期

统一查询语句：`请用一句话概括这篇文档的主题`；每请求携带唯一 `X-Request-Id` 作为日志 traceId 逐一关联。原始请求/响应逐用例保存于仓库外 `E:\edumerge-verify-uploads\phase2\`（`<用例号>.raw.txt` + `results.json` + `log_evidence.json`）。

### 4.1 /api/rag/chat（同步 JSON）

| 用例 | 账号 | 请求条件 | 预期 | 实际 | 关键证据 |
|---|---|---|---|---|---|
| RG-1 | A | 仅 message | 400 | **400** ✅ | 响应体 `{"code":400,"message":"请先选择文档后再开始对话"}`；日志无任何检索行 |
| RG-2 | A | documentId/sessionId/docId 全空串 | 400 | **400** ✅ | 同上，无检索行 |
| RG-3 | B | documentId=A1 | 403 | **403** ✅ | `{"code":403,"message":"无权访问此文档"}`；无检索行 |
| RG-4 | B | sessionId=33（A 的） | 403 | **403** ✅ | 无检索行 |
| RG-5 | B | docId="33"（A 的数字 id） | 403 | **403** ✅ | 无检索行 |
| RG-6 | B | docId="35"（本人）+ documentId=A1 | 403 | **403** ✅ | 本人 docId 不授权他人 UUID；无检索行 |
| RG-7 | A | sessionId="abc" + documentId=A1 | 200，范围=A1 | **200** ✅ | WARN `sessionId 格式非法` → `开始 RAG 流程: 文档ID='beb63021…'`，检索管线 matches=1 |
| RG-8 | A | sessionId="abc" + docId="33" | 400 fail-closed | **400** ✅ | 仅有格式非法 WARN，无检索行 |
| RG-9 | B | sessionId="abc" + documentId=A1 | 403 | **403** ✅ | 回退后命中他人 UUID；无检索行 |
| RG-10 | A | sessionId="abc"（无其他定位） | 400 fail-closed | **400** ✅ | 无检索行 |
| RG-11 | A | sessionId=33 + **documentId=A2** | 200，范围=**A1** | **200** ✅ | 见下方证据链 ★ |
| RG-12 | B | documentId=B1 | 200 | **200** ✅ | `文档ID='c3c5a0a1…'`，matches=1，回答为黑洞主题，无 A 内容 |

**★ RG-11 证据链（会话优先覆盖 documentId 的运行时实证）**：

- 请求体：`documentId=bb1aec54…(A2), sessionId=33`（DispatcherServlet 读取记录在案）
- 控制器解析后：`RAG 对话请求: msgLen=14, documentId='beb63021…'`（**变成了 A1**）
- 缓存键：`RAG cache hit: key=rag:cache:228:beb630212eae45f781cea4448abc62c7:…`——键由 **userId + 文档 UUID** 构成，无 "global"
- 落库回答内容："主题是量子纠缠的基本现象、实验检验与量子信息应用"——是 A1 的内容，与 A2（宋代贸易）无关

### 4.2 /api/chat/stream（旧版 SSE）

| 用例 | 账号 | 请求条件 | 预期 | 实际 | 关键证据 |
|---|---|---|---|---|---|
| LS-1 | A | 仅 message | 400 | **400** ✅ | 无检索行（响应体为空，见 §6 观察项） |
| LS-2 | B | sessionId=33（A 的）+ documentId=B1 | 403 | **403** ✅ | 他人会话优先失败；无检索行 |
| LS-3 | B | docId="35"（本人）+ documentId=A1 | 403 | **403** ✅ | 无检索行 |
| LS-4 | A | sessionId="abc" + docId="33" | 400 fail-closed | **400** ✅ | 仅有 WARN，无检索行 |
| LS-5 | A | sessionId="abc" + documentId=A1 | 200，范围=A1 | **200** ✅ | 缓存键 `rag:cache:228:beb63021…` |
| LS-6 | B | sessionId="abc" + documentId=B1 | 200，范围=B1 | **200** ✅ | 缓存键 `rag:cache:229:c3c5a0a1…` |
| LS-7 | A | documentId=A1 | 200 | **200** ✅ | 缓存键 `rag:cache:228:beb63021…` |

### 4.3 /api/chat/v2/stream（v2 导师 SSE）

| 用例 | 账号 | 请求条件 | 预期 | 实际 | 关键证据 |
|---|---|---|---|---|---|
| V2-1 | A | 仅 message | 400 | **400** ✅ | 无检索行 |
| V2-2 | A | subjectId/documentId/sessionId/docId 全空串 | 400 | **400** ✅ | 无检索行 |
| V2-3 | B | subjectId=6（A 的学科） | 403 | **403** ✅ | 无检索行 |
| V2-4 | B | subjectId=6（A 的）+ documentId=B1（本人） | 403 | **403** ✅ | 学科路径不因本人 documentId 放行；无检索行 |
| V2-5 | A | subjectId=6（本人）+ documentId=B1（他人） | 403 | **403** ✅ | 学科不豁免 documentId 校验；无检索行 |
| V2-6 | A | sessionId="abc" + subjectId=6 | 200，学科范围 | **200** ✅ | 检索管线 matches=2（A1+A2 两文档切片） |
| V2-7 | A | sessionId=33 + **documentId=A2** | 200，范围=**A1** | **200** ✅ | 见下方证据链 ★★ |
| V2-8 | A | subjectId=6 + documentId=A2（本人） | 200，学科范围 | **200** ✅ | 缓存键 `rag:cache:228:beb63021…,bb1aec54…`（**两个 UUID**）→ 学科优先于 documentId |
| V2-9 | B | sessionId=35 + **documentId=A1**（他人） | 200，范围=**B1** | **200** ✅ | 缓存键 `rag:cache:229:c3c5a0a1…`；sources 仅含 `documentId=c3c5a0a1`，A1 的 UUID 全流未出现 |

**★★ V2-7 证据链（v2 会话优先的运行时实证）**：

- 请求体：`documentId=bb1aec54…(A2), sessionId=33`
- SSE sources 事件：唯一 source 的 `documentId="beb630212eae45f781cea4448abc62c7"`、`documentTitle="verif-doc-A1"`；**A2 的 UUID 在整个 SSE 流中零出现**
- 缓存键：`rag:cache:228:beb63021…`

### 4.4 跨用户内容隔离总检

全部 12 个成功（200）用例执行哨兵词交叉检测：**泄漏 = NONE（12/12）**。
B 从未接触 `ALPHA-SENTINEL-7749` / `SONG-SENTINEL-3312` / 量子纠缠 / 海上贸易内容；A 从未接触 `HAWKING-SENTINEL-9905` / 黑洞内容。

### 4.5 检索范围证据方法说明（响应文本之外的可观测证据）

1. **拒绝用例（13 个 400/403）**：按 traceId 检索后端日志，**无任何** `开始 RAG 流程` / `RAG检索管线` / `RAG cache` 行——拒绝发生在检索之前，不产生任何检索结果。
2. **成功用例**：范围证据取自三处独立记录——
   - 控制器解析行（如 `RAG 对话请求: documentId='…'`）；
   - **RAG 缓存键**：键格式 `rag:cache:<userId>:<docUuid 列表>:<查询指纹>`，由 `String.join(",", docUuids)` 构成，直接反映进入 Milvus 过滤的文档 UUID 集合，且不存在 "global" 键（旧全局分支已删除）；
   - **SSE sources 事件**：逐条携带 `documentId` / `documentTitle`，与预期范围逐一核对。
3. 已知局限（如实记录）：Milvus 客户端检索时**不打印**过滤表达式（仅删除路径打印 expr），故"过滤表达式原文"未直接留痕；但缓存键 + sources + 内容三重交叉一致，等价证明实际检索范围。

## 5. 失败项

**无。** 28/28 用例符合预期。

（过程性事件，非本轮失败：A1/B1 首轮向量化失败源于旧进程连到 `edumerge_dev` 的环境配置错误，已按 §1 纠偏并由恢复任务自动完成，原始失败证据保留在旧日志中。）

## 6. 未验证项与观察事实

1. **反向代理链路（Phase 3）：未验证。** 本机无 Nginx 或等效反代（无 nginx 进程，80/443/8080 无监听）。生产环境的 Nginx 位于服务器侧，本轮无法触达。按约定明确标记**未验证**，不得用本机直连结果替代。待生产/预发环境补充验证：400/403 经代理后的状态码与响应体、SSE 错误帧透传、`X-Accel-Buffering` 与代理缓冲对 SSE 的影响。
2. **观察事实（非失败）**：SSE 端点（/chat/stream、/chat/v2/stream）返回 400/403 时**状态码正确但响应体为空**（JSON 端点 /rag/chat 则返回完整 Result 载荷）。前端按 HTTP 状态码处理错误时不受影响；若未来前端需要读取 SSE 端点的错误 JSON 载荷，需另行改进（本轮未做任何代码改动）。
3. Milvus 检索过滤表达式原文不落日志（见 §4.5 第 3 条），已在证据方法中如实说明。
4. 健康检查 503（Mail 指示器）为本地环境预期现象，不影响验证，但生产环境应保持 SMTP 配置健康。

## 7. 结论

**通过开发环境安全验收。** 在真实运行的本地 dev 环境（非 MockMvc）中：

- 三端点的无定位/全空白请求全部同步 400，且零检索痕迹；
- 全部越权路径（他人 documentId UUID、他人数字 docId、他人 sessionId、他人 subjectId）全部 403，且零检索痕迹；
- 非数字 sessionId 全部按已定义契约 fail-closed 或回退，未出现任何全库检索；
- 会话优先、学科优先两条优先级规则在 /rag/chat 与 /chat/v2/stream 上均有响应级 + 日志级双重实证；
- 12 个成功响应全部通过哨兵词跨用户隔离检测；
- RAG 缓存键不含 "global" 作用域，键结构本身即范围证明。

遗留事项：反向代理链路验证（§6 第 1 条）需在具备代理条件的环境补充执行。

---

*测试执行器：`E:\edumerge-verify-uploads\phase2_run.py`（仓库外）；原始证据：`E:\edumerge-verify-uploads\phase2\`（28 个 `.raw.txt` + `results.json` + `log_evidence.json`）。本轮未提交 Git、未修改数据库结构、未修改任何产品代码。*
