# 仓库指南（Repository Guidelines）

## 项目结构与模块组织

EduMerge 主要由两个应用组成：

- `backend/`：Spring Boot 3、Java 17、Maven、MyBatis-Plus、LangChain4j、MySQL、Redis、RabbitMQ、Milvus。
- `frontend/`：Next.js 16、React 19、TypeScript、Tailwind CSS v4、Vitest。
- `docs/`：产品与架构文档。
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

生产部署已接入 GitHub Actions，推送 `main` 后会自动构建并部署，不要重复执行手动发布流程。

- `.github/workflows/ci.yml`：PR 和 `main` 构建检查。当前只做后端 Maven 打包与前端 Next.js 生产构建；合并前仍需在本地执行 `mvn test`、`npm test`、`npx tsc --noEmit`、`npm run lint`。
- `.github/workflows/deploy.yml`：`main` push 或手动 `workflow_dispatch` 触发，用 Docker Buildx 构建前后端镜像，推送到阿里云 ACR，再 SSH 到服务器执行 `docker compose pull` 和 `docker compose up -d`。
- 前端构建固定传 `NEXT_PUBLIC_API_BASE=/api`；镜像 tag 使用 `latest` 与 `github.sha`。
- 服务器通过 `docker compose` 管理 `edumerge-backend`、`edumerge-frontend`。SSH 主机、用户名、部署路径、私钥和 ACR 密码来自 GitHub Actions Vars/Secrets，禁止硬编码到仓库。
- 部署流程不执行数据库迁移；新增 migration 后必须手动在服务器数据库同步 SQL。

部署后按以下顺序排查：

1. 端口一致性：Docker 映射、Nginx `proxy_pass`、Next.js `PORT` 必须一致。
2. Nginx 缓存：宝塔可能默认启用 `proxy_cache`；检查 `X-Cache: HIT`，API 的 `location /api/` 需要关闭缓存或部署后清缓存。
3. API 地址：构建时显式传 `/api`，避免 `.env.local` 把 localhost 打进客户端 JS。
4. 容器访问宿主机后端：容器内使用 `host.docker.internal:8085`，不能用 `localhost`。
5. 敏感配置：`JWT_SECRET`、数据库密码、AI Key 等通过服务器环境变量或 `/opt/edumerge/.env` 注入。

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

## 已知陷阱与本地注意事项

- `mybatis-spring` 必须兼容 Spring 6.1，当前 pom 固定为 3.0.5，不要降级。
- 注意区分 `dev.langchain4j.data.document.Document` 与项目自身的 `com.edumerge.entity.Document`。
- Maven 编译大量源码时可能 OOM；失败时设置 `MAVEN_OPTS=-Xmx2G`。
- Next.js 16 的 API 与 14/15 有差异，遇到行为异常先查阅 `node_modules/next/dist/docs/`。
- Mermaid 渲染必须使用 `securityLevel: "strict"`，渲染完成后清理临时 DOM 节点。
- `JWT_SECRET` 生产必须强随机注入（compose 已用 `:?` 强制，缺失拒绝启动）；`application-dev.yml` 的固定本地密钥仅供开发，不要带进生产。

## 测试规范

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
