# 仓库指南（Repository Guidelines）

## 项目结构与模块组织

EduMerge 主要由两个应用组成：

- `backend/`：Spring Boot 3、Java 17、Maven、MyBatis-Plus、LangChain4j、MySQL、Redis、RabbitMQ、Milvus。
- `frontend/`：Next.js 16、React 19、TypeScript、Tailwind CSS v4、Vitest。
- `docs/`：产品与架构文档；`docs/research/`：竞品调研与专项审计报告（NotebookLM 对标系列）。
- `scripts/`：校验与运维脚本。
- `backend/src/main/resources/db/`：数据库 schema 与迁移 SQL。

后端源码和测试分别位于 `backend/src/main/java/com/edumerge/` 与 `backend/src/test/java/`。前端组件位于 `frontend/src/components/`，测试文件与被测组件同目录，命名如 `*.test.tsx`。

## 构建、测试与本地开发命令

后端：

```bash
mvn clean
mvn package -DskipTests
```

Windows 下必须分开执行 `mvn clean` 和 `mvn package -DskipTests`，合并执行可能导致资源未正确打进 jar。

```bash
mvn test
java -Dfile.encoding=UTF-8 -jar target/edumerge-backend-1.0.0.jar
powershell -Command "Stop-Process -Name java -Force"
```

`mvn test` 运行后端单元测试。Windows 本地不要使用 `mvn spring-boot:run`，它会触发 classpath 32767 字符上限；优先用 `java -jar`。

前端：

```bash
npm run dev
npm run build
npm test
npm run lint
npx tsc --noEmit
```

`npm run dev` 启动开发服务器，`npm run build` 执行生产构建，`npm test` 运行 Vitest，`npx tsc --noEmit` 执行全量类型检查。

## 本地测试账号

本地开发默认使用以下账号登录：

```text
username: testuser
password: test123
```

该账号仅用于本地测试，不要把测试凭据复制到生产配置。

## 服务器部署与 CI/CD

生产部署已接入 GitHub Actions：推送 `main` 后先跑 CI，**CI 成功才触发构建部署**；不要重复执行手动发布流程。`workflow_dispatch` 仅作为应急通道。

- `.github/workflows/ci.yml`：PR 和 `main` 检查。后端 `mvn clean verify`（默认只跑单元测试，`@Tag("integration")` 需 `mvn test -Pintegration` + 真实 MySQL/Milvus/Redis）；前端 `npx tsc --noEmit`、`npm run lint`、`npm test`、`next build`；另跑 ops 脚本/Compose/Nginx 语法检查。
- `.github/workflows/deploy.yml`：`main` 的 CI 成功（`workflow_run`）或手动 `workflow_dispatch` 触发；checkout 触发 CI 的 `head_sha`，用 Docker Buildx 构建前后端镜像并推送到阿里云 ACR；随后把该 commit 的迁移 SQL 与部署脚本 scp 到服务器，执行 `scripts/deploy_prod.sh`。脚本内置 DB 备份、迁移门禁、`:previous` 镜像保留、健康检查与失败自动回滚；任一步失败不会继续发布。
- 前端构建固定传 `NEXT_PUBLIC_API_BASE=/api`；镜像 tag 使用 `latest` 与 `github.sha`。
- 服务器通过 `docker compose` 管理 `edumerge-backend`、`edumerge-frontend`。SSH 主机、用户名、部署路径、私钥和 ACR 密码来自 GitHub Actions Vars/Secrets，禁止硬编码到仓库。
- 部署流程不执行数据库迁移；新增 migration 后必须手动在服务器数据库同步 SQL。部署前会运行 `scripts/check_migration_status.sh`，缺迁移直接中止。
- 应急与容量巡检见 `docs/OPS-RUNBOOK.md`；上线前跑 `DEPLOY_PATH=/opt/edumerge bash scripts/check_capacity.sh`。

部署后按以下顺序排查：

1. 端口一致性：Docker 映射、Nginx `proxy_pass`、Next.js `PORT` 必须一致。
2. Nginx 缓存：宝塔可能默认启用 `proxy_cache`；检查 `X-Cache: HIT`，API 的 `location /api/` 需要关闭缓存或部署后清缓存。
3. API 地址：构建时显式传 `/api`，避免 `.env.local` 把 localhost 打进客户端 JS。
4. 容器访问宿主机后端：容器内使用 `host.docker.internal:8085`，不能用 `localhost`。
5. 敏感配置：`JWT_SECRET`、数据库密码、AI Key 等通过服务器环境变量或 `/opt/edumerge/.env` 注入。
6. 健康检查走 `http://127.0.0.1:8085/api/actuator/health`（`server.servlet.context-path=/api`），不是 `/actuator/health`。
7. `JWT_SECRET` 必须让 `.env`、shell 环境（如 `/root/.bashrc`）与 CI secret 三者一致；否则下次 `docker compose up` 会换密钥导致全员登出。`deploy_prod.sh` 已内置不一致拒绝，确认轮换才设 `ALLOW_JWT_ROTATION=1`。
8. `/api/actuator/prometheus` 只允许本机抓取；Nginx 对公网精确返回 404（`location = /api/actuator/prometheus`），不要整段放行 Actuator。

服务器资源限制：生产 ECS 内存约 2GB，不要在服务器 Docker 内执行 `npm ci` 或 `npm install`，否则容易 OOM。默认发布走 CI/CD 镜像；旧的手动前端流程（本地构建 standalone → tar → SCP → 服务器轻量 Docker 镜像）仅作为应急参考。

## 编码风格与命名约定

- Java 使用 Lombok，轻量结果可使用 record，按 `controller`、`service`、`ai`、`mapper`、`entity` 分层。
- 数据库列使用 `snake_case`；JSON/API 字段使用 `camelCase`。
- 前端使用函数组件和 Hooks，路径别名统一为 `@/`，样式使用 Tailwind 工具类。
- 前端代码检查由 ESLint 负责，执行 `npm run lint`。
- 改动保持局部，避免夹带无关重构。

## 架构与关键设计模式

- 后端按 `controller`、`service`、`ai`、`security`、`mq`、`config`、`store`、`entity`、`mapper`、`dto` 分层。
- REST 统一返回 `Result<T>`，`code=0` 表示成功，非 0 表示业务或系统异常。
- 业务异常（`BusinessException`）由 `GlobalExceptionHandler.resolveHttpStatus` 映射 HTTP 状态码：code 带 4xx/5xx 语义按其返回，其余按 400。新增业务异常不得返回 HTTP 200。
- API 版本化策略：前后端同仓同发布，默认不加 `/v1` 前缀；发生不兼容契约变更时按 `/chat/v2` 先例为新端点使用版本后缀，旧路径保留一个发布周期后下线。
- 管理端列表接口（/admin/users、/admin/documents）支持可选 `page`/`size`（默认全量，兼容看板前端统计语义）；新增聚合统计必须服务端化，禁止前端全量拉取后自行推导。
- AI 生成器继承 `AiGeneratorBase`，通过 Milvus 或 MySQL 降级检索文档上下文。
- SSE 使用 `SseEmitter` 时禁止多线程并发 `send()`；`[DONE]` 发送后延迟约 500ms 再 `complete()`，避免 `ERR_INCOMPLETE_CHUNKED_ENCODING`。
- 前端 AI 生成统一使用 `AbortController`。React StrictMode 下 cleanup 中不要直接 abort，应使用 `mountedRef` 和回调守卫避免误杀第二次 mount 的请求。
- 闪卡/测验生成时需要把已有内容传给生成器去重，避免重复生成。
- 管理员端受后端 `hasRole("ADMIN")` 与前端 middleware 双重保护。

## 前端交互规范：破坏性操作与触屏可达

- 一切后果明确且当场不可撤销的操作（删除文档/删除卡组/提权降权/禁用账号/审核上架/退出登录等）必须先经 `useConfirmDialog` 确认，禁止 `window.confirm`（原生样式与设计系统割裂）。
- 不可逆操作确认弹窗用 `destructive: true`，描述必须写明影响范围（如"将删除文档及所有关联的闪卡、测验、笔记"）；可逆操作（移出学科、撤回分享）不加 destructive，描述写明"可随时恢复"。
- 低代价、高频或就地可反馈的操作不得套确认弹窗；toast 只用于低频跨视图确认，禁止用于高频反馈（如逐张卡片自评）。
- 悬停显示的操作按钮（`opacity-0 group-hover:opacity-100` 模式）必须配 `max-md:opacity-100` 保证触屏可达（参考 subjects 列表、EssayView 修复后的写法）。
- 移动端破坏性操作触控区 ≥44px（`max-md:min-w-[44px] max-md:min-h-[44px]`，桌面端尺寸不变）。

## 前端交互规范：三态与反馈阶梯

- **三态分离**：loading / empty / error 是三种语义状态，禁止把加载失败渲染成空态（如 catch 后置空数组显示"暂无数据"）。统一容器为 `ui/state-block.tsx`（`variant="error" | "empty"`，`compact` 用于下拉/侧栏等小容器）。
- **错误三要素**：发生了什么 + 原因 + 下一步动作。error 态必须带重试或返回按钮，不允许出现无出口的死胡同（如笔记生成失败屏、文档解析失败页）。
- **轮询必须有终止条件**：轮询达到上限后切换到超时态（给出"重新生成/继续等待"类出口），禁止无限旋转的假加载。
- **反馈阶梯**（按优先级）：就地状态变化（高频/局部，如闪卡自评按钮切换"下一张"）> toast（低频跨视图确认）> 结果卡（阶段完成/峰值时刻，如 GenerationResultCard、测验成绩卡）。高频操作禁止每次弹 toast。
- **完成时刻给峰值反馈**：测验/练习类流程的最终结果用居中成绩卡（大数字 + 用时 + 下一步 CTA），不用操作行里的一行小字。

## 前端交互规范：AI 生成长任务

- **生成状态属于缓存，不属于视图组件**：`generating` 标志存 sessionCache（首页 useSessionState），视图卸载（切换学习步骤）时禁止清除；`onDone/onError` 必须在 `mountedRef` 守卫**之前**无条件回写缓存层（父组件 setState 天然安全），视图层更新才做挂载守卫。
- **跨挂载取消**：进行中的 `AbortController` 写入视图文件的模块级 `Map` 注册表（key 含 docId/subjectId），取消入口从 `abortRef ?? 注册表` 取；onDone/onError/取消后清除条目。保持"卸载不 abort"的既有约定（React double-mount 安全）。
- **生成中要可见**：流式生成必须展示实时内容（实时预览区/呼吸光标），把"等待"变成"观看"；token 更新用 rAF 合帧（每帧最多一次 setState）；流式滚动用瞬时 `behavior:"auto"`（smooth 会被高频打断产生抖动）。
- **重复触发要有反馈**：`generating` 为真时再次触发生成必须 toast「正在生成中」而非静默 return；重挂载后 toolbar 显示禁用态「生成中…」。
- **生成在本视图卸载期间完成**：监听缓存 `generating` true→false 翻转自动重载结果（跨挂载状态连续）。
- **完成入场**：生成结果内容区 300ms `animate-fade-in-up` 淡入（类已存在于 globals.css），替代"瞬间铺满"。

## 前端交互规范：弹层（Modal/Drawer/Sheet）

- 新建弹层一律使用 `ui/overlay.tsx` 原语：进 200ms / 出 150ms（关闭比打开快）、Esc 关闭、焦点陷阱、body 滚动锁、关闭后焦点还原到触发元素。禁止再手写 `fixed inset-0` 双层结构。
- 出场动画期间保持挂载（状态机卸载），禁止"啪地消失"；父组件应常挂载子组件并传 `open` prop，而不是条件渲染。
- 含未保存内容的表单弹层：所有关闭路径（背景/Esc/X/取消）统一走同一个 `requestClose`，内部做 dirty 检查 + `useConfirmDialog` 确认，禁止任何路径静默丢稿。
- 常挂载的表单弹层必须在 `open` 变 true 时从源数据重置表单状态（参考 SubjectEditPanel）。
- 锚定式下拉（非全屏弹层）不套 Overlay，但要补齐：进场动画 + 关闭出场动画（局部状态机）+ Esc 关闭（参考 NotificationBell 修复后写法）。

## 已知陷阱与本地注意事项

- `mybatis-spring` 必须兼容 Spring 6.1，当前 pom 固定为 3.0.5，不要降级。
- 注意区分 `dev.langchain4j.data.document.Document` 与项目自身的 `com.edumerge.entity.Document`。
- Maven 编译大量源码时可能 OOM；失败时设置 `MAVEN_OPTS=-Xmx2G`。
- Next.js 16 的 API 与 14/15 有差异，遇到行为异常先查阅 `node_modules/next/dist/docs/`。`middleware.ts` 已废弃，路由拦截统一用 `src/proxy.ts` + `proxy` 导出，不要再新增 `middleware.ts`。
- Mermaid 渲染必须使用 `securityLevel: "strict"`，渲染完成后清理临时 DOM 节点。
- `innerHTML` 写入的目标容器内绝不能有 React 管理的子节点（loading 占位、条件子元素都不行）：innerHTML 会摧毁容器全部子节点，React 后续 removeChild 即抛 DOMException 使整树崩溃（2026-10-07 MermaidDiagram 生产事故）。占位元素必须放在 ref 容器外的兄弟节点（包裹层 relative）。
- Vitest 4 默认以 `NODE_ENV=production` 跑测试，会让 React 加载无 `act` 的生产构建导致 RTL 全挂；已在 `vitest.config.ts` 用 `test.env.NODE_ENV=test` 修正，勿移除。
- `JWT_SECRET` 生产必须强随机注入（compose 已用 `:?` 强制，缺失拒绝启动）；`application-dev.yml` 的固定本地密钥仅供开发，不要带进生产。密钥不足 32 字节会直接拒启（HS256 要求），`JwtUtils` 在 prod 下 secret 为空同样拒启，**不要**改回"空则随机生成"。

## 后端不变量（改动前先读，违反的修复会被回滚）

- **MQ 消费者必须同步 ack**：`spring.rabbitmq.listener.simple.acknowledge-mode: manual`，`DocumentListener` 阻塞到处理链路 `.join()` 后才 `basicAck`。禁止把活丢给线程池就 return（fire-and-forget + auto ack = 重启即丢任务）。失败任务落库 `FAILED` + 投递死信队列 `edumerge.embedding.dlq`；进程崩溃由 `DocumentProcessingRecoveryJob` 定期扫中间态兜底。
- **文档处理必须幂等**：消息会因重投/重试被处理多次，`EmbeddingPipelineService` 写入前先清理同文档的旧切片与旧向量。新增写入路径同样要保证幂等。
- **5xx 不得回显异常消息**：统一用 `ErrorMessages.internal()`（通用描述 + traceId），禁止 `Result.error(e.getMessage())`。4xx 业务异常消息可以给用户看。
- **异步线程不得依赖 `SecurityContextHolder` 隐式继承**：已移除 `MODE_INHERITABLETHREADLOCAL`。跨线程身份要么用 `DelegatingSecurityContextExecutorService` 包线程池（`documentTaskExecutor`/`asyncExecutor`/`PARALLEL_EXECUTOR`/`SCENE_EXECUTOR` 已包），要么显式 `setContext` + `clear`，要么用 `ModelContextHolder.wrap` 携带 userId。
- **新增 AI 端点必须登记到 `RateLimitFilter.AI_ENDPOINTS`**：否则该端点绕过用户级日配额（`app.ai.quota.daily-calls`，默认 300/天），等于给账单留后门。登记用正则（路径含 `{docId}` 这类变量，前缀匹配会漏或误伤）；`RateLimitFilterTest.aiEndpointMatching_coversRealRoutes` 会校验真实路由。
- **SSE 只允许用 `web/sse/SseStream`**：它负责串行化 send（`SseEmitter` 非线程安全）、`[DONE]`→flush→200ms→complete、取消传播、心跳。禁止在 Controller 里再写 `emit` / `sendDoneAndComplete` / 手排 `[DONE]` 顺序。事件名与载荷结构由业务侧构造（前端依赖它，不要改字段）。
- **认证凭证有两个来源，头优先**：`Authorization: Bearer` 与 HttpOnly Cookie（`edumerge_token`/`edumerge_refresh`，写入口只有 `AuthCookieService`）并存。`JwtAuthFilter.extractToken` 必须保持“头优先、Cookie 兜底”；Cookie 也必须过 `isAccessToken` 类型校验与黑名单，否则 refresh token 可绕过。Cookie 为 `HttpOnly` + `SameSite=Lax`（CSRF 缓解）+ `Secure`（`app.auth.cookie-secure`，prod 默认 true、dev 覆盖 false）。登录/注册/刷新必须写 Cookie，登出/刷新失败必须 `clearAuthCookies`（否则用户以为登出、凭证还在）。
- **Spring Security 过滤器顺序**：`MdcTraceFilter` 必须排在安全链（order=-100）之后，否则读不到认证信息。
- **事务边界**：Milvus 写入/删除、磁盘文件读写、MQ 发送都不得包在数据库事务里。删除路径用 `runAfterCommit`，上传路径用 `TransactionTemplate` 只圈住写库。（历史上 delete 在事务内删向量与文件，回滚即产生“删了但还在、点开空的”僵尸文档。）
- **检索降级必须可识别**：MySQL 词法兜底走 `RetrievalMeta.markLexicalFallback(...)`，其 `score` 是排序占位值，<b>不得</b>用作相关度展示/阈值判断。新增兜底路径同样要标记。
- **聊天检索范围必须显式，禁止“缺省即全局”**：`AiRagService.retrieveMatchesByDocUuids` 收到空/无范围 `docUuids` 一律抛业务异常（历史上的 `"global"` scopeKey 分支已删除，不要恢复；未来如需跨库检索必须新增显式参数 + 角色校验）。聊天控制器（Tutor/Learning/Rag）在定位字段（docId/documentId/sessionId/subjectId）全空或全 blank 时同步返回 400，不得进入检索；`AiRagServiceScopeGuardTest`、`TutorChatControllerSecurityTest` 锁定该行为。
- **sessionId 解析不得吞 403**：`SessionService.resolveDocUuid` 内部已做所有权校验，控制器解析 sessionId 的 catch 只能捕 `NumberFormatException`；宽化为 `Exception` 会把越权 403 吞掉、退化成无范围请求。session 解析成功标记 `resolvedFromSession` 后免二次校验，其余来源的 documentId 必须过 `verifyOwnershipByUuid`。
- **AI 调用统一走基类**：`chatContent`（文本/Markdown/HTML）与 `chatJson`（要求 JSON 输出）自带熔断 + 指数退避重试（仅 429/5xx/超时/空响应）；禁止在生成器里直接 `model.chat(...)` 绕过重试。输出 JSON 的生成器用 `chatJson`，不要新增“靠 `extractJsonObject` 从自然语言里抠 JSON”的路径。
  - 已知例外（不继承 `AiGeneratorBase`）及为什么保留：`AiRagService` 的流式对话与查询改写/相关性过滤（延迟敏感、已有降级分支）、`SubjectClassifier`（失败即回退 DEFAULT 分类）。若给它们加重试，先抽共享的重试工具，不要各写一份。
  - **例外路径必须手动补成本埋点**：基类那套自动埋点覆盖不到它们。`AiRagService`（同步 `chat` + 流式 `chatStreamInternal`）与 `TutorAgentLoop`（多轮 tool-calling + 流式收尾）已各自调用 `UsageMeter.record`。对话是频次最高的动作，漏掉它会让成本看板只剩生成类支出——账面上"几乎不花钱"，实际账单照旧。
  - 供应商不认 `response_format` 时 `chatJson` 会自动回退普通调用；如需全局关闭：`app.ai.json-mode.enabled=false`。
- **成本埋点只在基类做**：`chatContent` / `chatJson` 会采集 `ChatResponse.metadata().tokenUsage()` 异步落 `usage_events`（`UsageMeter`，有界队列、满了丢弃并计数）。新增生成器只需覆写 `usageKind()` 返回自己的 `QuotaKind`——不覆写会记成 `UNKNOWN`，成本看板就答不出"钱花在哪个功能上"。
- **新增 AI 端点必须在 `RateLimitFilter.AI_ENDPOINTS` 声明配额归类**：加一条 `new AiEndpoint(正则, QuotaKind)`，**具体规则在前**（否则 `/documents/ai-generate/outline` 会被 `DOC_GEN` 吞掉，按 15 而非 4 扣）。漏声明的端点不扣配额（等于免费），是成本失控的第一来源；仅过并发闸门不扣额度的端点（取消类）用 `kind = null`。`RateLimitFilterTest` 会校验真实路由能被命中。
- **配额按 credits 成本权重计量，不按调用次数**：新增计费动作先在 `QuotaKind` 声明默认权重并同步 `app.quota.weights`。一个 HTTP 请求只能扣一次配额（v1 的 lecture 会同时扣 `ai:daily` 与 `lecture:quota`）。超限返回 **402 + 40201**（带 `reason` / `resetAt` / `upgradeUrl`），禁止用 429——429 会被前端与网关当技术故障重试。
- **配额扣减必须原子**：用 `QuotaService` 的 Lua 脚本（检查与扣减一次完成，不足则不动计数）。禁止"先 INCR 再判断"或"超限后 decrement 回滚"——前者让 `used` 虚高，后者在并发下反向少扣。

## 测试规范

- **两条命令，两种语义**，别混：
  - `mvn test`：默认只跑单元测试（不依赖 MySQL/Milvus/Redis），**必须在干净机器上为绿**。
  - `mvn test -Pintegration`：额外跑 `@Tag("integration")` 的用例（需本机基础设施）。
- **新增依赖基础设施的测试必须打 `@Tag("integration")`**，否则会把默认套件打红（历史上
  `EduMergeApplicationTests` / `AdminLectureQuotaSecurityTest` 就是这样长期红着，等于没跑）。
  能改成 `@WebMvcTest` 切片的一律改切片（参考 `AdminLectureQuotaSecurityTest`）。
- **`@WebMvcTest` 切片陷阱**：切片的 MockMvc **不会注册 ControllerAdvice**，控制器抛 `BusinessException` 在切片里会变 500。要么在 `@ContextConfiguration(classes=...)` 显式引入 `GlobalExceptionHandler`，要么控制器对 4xx 直接抛 `ResponseStatusException`（内建解析器保证状态码，生产环境 advice 再补 Result 载荷）。Mock 注解用 `@MockBean`（当前 Spring Boot 版本没有 `@MockitoBean`）。安全切片测试参考 `TutorChatControllerSecurityTest`（含把 `asyncExecutor` 换成同步执行的 DirectExecutorConfig）。

- 后端测试使用 JUnit 5 与 Mockito。测试方法名应描述行为，例如 `generateStreaming_persistsAndNotifiesPerBatch`。
- 前端测试使用 Vitest、Testing Library 与 jsdom，文件命名为 `*.test.ts` 或 `*.test.tsx`。
- 单元测试不应依赖真实 AI 模型或基础设施，AI 服务、数据库和网络调用应使用 mock。
- 合并前需要同时运行 `mvn test` 与 `npm test`。

## 设计系统与文档

- 学习者端 UI 改动前先读 `DESIGN.md`，管理员端 UI 改动前先读 `DESIGN-ADMIN.md`。
- 不经过明确确认不要偏离设计系统中的字体、颜色、间距与视觉方向。
- 需要更深模块说明时参考 `CLAUDE.md`；本文件作为仓库快速指南。

## 提交与 PR 规范

使用 Conventional Commits，提交说明可用中文或英文，与仓库历史保持一致：

```text
feat(ai): 生成结构化讲解场景
fix(slides): 修复播放器动画状态
perf(frontend): 减少生成请求延迟
```

PR 应包含简明描述、关联 issue、手动验证记录；UI 或生成类改动需要截图。避免把一个 PR 混入多个无关修复。

## Agent 专用说明

大型改动前先阅读 `CLAUDE.md`、`DESIGN.md` 和相关模块代码。结构性查询优先使用 CodeGraph，而不是大范围 grep。不要回滚用户无关改动；数据库迁移默认保持增量，除非任务明确要求清理。
