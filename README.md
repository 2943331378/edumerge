<p align="center">
  <img src="frontend/public/logo-mark.svg" alt="EduMerge Logo" width="120" />
</p>

<h1 align="center">智融 EduMerge</h1>

<p align="center"><strong>AI 学习伴侣 —— 将碎片化文档转化为系统性知识体系</strong></p>

<p align="center">
  <a href="https://github.com/2943331378/edumerge/actions/workflows/ci.yml"><img src="https://github.com/2943331378/edumerge/actions/workflows/ci.yml/badge.svg" alt="CI" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green?style=flat-square" alt="License" /></a>
  <img src="https://img.shields.io/badge/Java-17-orange?style=flat-square&logo=openjdk&logoColor=white" alt="Java 17" />
  <img src="https://img.shields.io/badge/Spring%20Boot-3.2-6DB33F?style=flat-square&logo=springboot&logoColor=white" alt="Spring Boot" />
  <img src="https://img.shields.io/badge/Next.js-16-000000?style=flat-square&logo=nextdotjs&logoColor=white" alt="Next.js" />
</p>

---

几十页的论文、上百页的教材，读完就忘、知识始终碎片化？**EduMerge** 把你上传的文档变成可对话、可记忆、可复习的学习体系：从 RAG 溯源问答，到闪卡、测验、笔记、导图与知识图谱，再到学习看板与掌握度追踪，覆盖「学 → 练 → 测 → 复习」全链路。

## 📸 界面预览

> 截图来自线上演示模式 **[work-tong.cn/demo](https://work-tong.cn/demo)** —— 无需注册即可体验完整学习流程。

<table>
  <tr>
    <td width="50%"><img src="docs/images/demo-note.png" alt="AI 学习笔记" /></td>
    <td width="50%"><img src="docs/images/demo-mindmap.png" alt="思维导图" /></td>
  </tr>
  <tr>
    <td align="center"><sub>AI 学习笔记 · 公式与结构化要点</sub></td>
    <td align="center"><sub>思维导图 · 知识脉络可视化</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/images/demo-flashcards.png" alt="闪卡练习" /></td>
    <td width="50%"><img src="docs/images/demo-quiz-dark.png" alt="知识测验 · 暗色模式" /></td>
  </tr>
  <tr>
    <td align="center"><sub>闪卡练习 · SM-2 间隔重复</sub></td>
    <td align="center"><sub>知识测验 · 即时反馈（暗色模式）</sub></td>
  </tr>
</table>

## ✨ 功能一览

| | 功能 | 说明 |
|---|---|---|
| 📄 | **文档处理** | PDF / Word / PPT / TXT 异步向量化存入 Milvus，扫描版自动视觉 OCR |
| 💬 | **RAG 对话** | SSE 流式回答、来源引用、跨会话记忆；导师 Agent 支持意图路由与工具调用 |
| 🗂️ | **学科空间** | 多文档按学科组织，跨文档对话与生成，Hub 分享（管理员审核上架） |
| 🃏 | **闪卡 & 测验** | SM-2 间隔重复、单选 / 多选 / 判断、错题本与错题变式、考试模拟 |
| 📝 | **笔记 & 图谱** | 版本化学习笔记、思维导图、跨文档知识图谱、作文批改 |
| 🎓 | **讲解 & 演示** | 场景化讲解文稿、HTML 演示文稿、基于掌握度的学习计划 |
| 📊 | **学习看板** | 30 天热力图、章节掌握度、薄弱知识点、成就徽章、FlowNote 学习日志 |
| 💳 | **配额 & 计费** | credits 成本权重计量、免费 / Pro 档、兑换码、管理端成本看板 |

## 🧭 架构

```mermaid
flowchart LR
    FE["Next.js 16 前端<br/>工作区 · 学科空间 · 导师 · 管理后台"]
    BE["Spring Boot 3 后端<br/>REST + SSE · AI 生成器 · 导师 Agent"]
    FE -- "REST / SSE（/api）" --> BE
    BE --> DB[("MySQL<br/>业务数据")]
    BE --> RD[("Redis<br/>缓存 · 配额")]
    BE --> MQ["RabbitMQ"] --> PIPE["向量化管道<br/>提取 · 分块 · 嵌入"] --> MV[("Milvus<br/>向量检索")]
    BE --> MV
    BE --> AI["DeepSeek · DashScope · GLM<br/>对话 / 生成 / 嵌入 / OCR"]
```

- **上传管道**：文档经 RabbitMQ 异步提取（扫描版走视觉 OCR）→ 递归分块 → DashScope 嵌入 → Milvus；失败落死信队列，处理幂等、中间态自动恢复。
- **问答链路**：查询改写 → Milvus 检索 + 相关性过滤（不可用时 MySQL 词法兜底并标记降级）→ 反幻觉提示 → SSE 流式回答并标注来源。检索范围必须显式指定文档 / 会话 / 学科，杜绝跨用户串库。

## 🛠️ 技术栈

| 层 | 技术 |
|---|---|
| 前端 | Next.js 16 · React 19 · TypeScript · Tailwind CSS v4 · Vitest |
| 后端 | Spring Boot 3.2 · Java 17 · MyBatis-Plus · LangChain4j |
| AI | DeepSeek（对话 / 生成）· DashScope（嵌入 / 视觉 OCR）· GLM / Qwen 等可选 |
| 数据 | MySQL 8 · Redis 7 · RabbitMQ · Milvus 2.4 |
| 部署 | Docker Compose · Nginx · GitHub Actions CI/CD |

## 🚀 快速开始

### 方式一：Docker 一键启动（推荐体验）

```bash
git clone https://github.com/2943331378/edumerge.git
cd edumerge
cp .env.example .env   # 填写 API Key、数据库密码与 JWT_SECRET
docker compose up -d
```

访问 `http://localhost/`（Nginx 统一入口，API 在 `/api` 下）。必填 Key：`DEEPSEEK_API_KEY`（对话 / 生成）、`AI_API_KEY`（DashScope 嵌入 / OCR）、`JWT_SECRET`（≥32 字节，可用 `openssl rand -base64 48` 生成），完整变量见 [.env.example](.env.example)。

### 方式二：本地开发

```bash
# 1. 只启动基础设施
docker compose up -d mysql redis rabbitmq etcd minio milvus-standalone

# 2. 后端（首次启动自动执行 schema.sql 建表）
cd backend
mvn clean
mvn package -DskipTests
java -Dfile.encoding=UTF-8 -jar target/edumerge-backend-1.0.0.jar

# 3. 前端
cd frontend
npm install
npm run dev
```

前端 `http://localhost:3000`，后端 `http://localhost:8085/api`。API Key 通过环境变量注入（同方式一）。

> **Windows 注意**：`mvn clean` 与 `mvn package` 必须分开执行；启动用 `java -jar`，不要用 `mvn spring-boot:run`（会触发 classpath 长度上限）。

## 📁 项目结构

```
edumerge/
├── backend/                  # Spring Boot 后端：controller / service / ai / mq / store …
├── frontend/                 # Next.js 前端：App Router 页面 + 组件（测试同目录）
├── docs/                     # 产品、架构与运维文档（OPS-RUNBOOK 等）
├── scripts/                  # 部署与校验脚本（迁移门禁、容量巡检、发布）
├── docker-compose.yml        # 全栈一键部署（9 服务）
├── docker-compose.prod.yml   # 生产部署（仅前后端容器，基础设施由宝塔托管）
└── DESIGN.md / DESIGN-ADMIN.md  # 学习者端 / 管理端设计系统
```

## ✅ 开发与测试

```bash
# 后端：默认只跑单元测试，不依赖外部基础设施
cd backend && mvn test
mvn test -Pintegration        # 集成测试（需本机 MySQL / Milvus / Redis）

# 前端
cd frontend
npx tsc --noEmit && npm run lint && npm test && npm run build
```

CI 在每次 PR 与 `main` 推送时运行同样的检查，合并前请本地保持绿色。依赖基础设施的测试须打 `@Tag("integration")`；提交遵循 Conventional Commits（如 `feat(ai): ...`）。

## 🚢 部署

推送 `main` → CI 通过后 GitHub Actions 自动构建前后端镜像（阿里云 ACR）并部署到服务器：内置数据库备份、迁移门禁、健康检查与失败自动回滚，任一步失败即中止。

数据库迁移**不随部署自动执行**：新增 `migration_*.sql` 后须手动同步到服务器数据库，否则发布门禁会拦截。运维细节与应急预案见 [docs/OPS-RUNBOOK.md](docs/OPS-RUNBOOK.md)。

## 📚 更多文档

| 文档 | 内容 |
|---|---|
| [docs/OPS-RUNBOOK.md](docs/OPS-RUNBOOK.md) | 生产运维、容量巡检与应急处理 |
| [DESIGN.md](DESIGN.md) / [DESIGN-ADMIN.md](DESIGN-ADMIN.md) | 学习者端 / 管理端设计系统 |
| [CLAUDE.md](CLAUDE.md) / [AGENTS.md](AGENTS.md) | 模块说明、开发约定与后端不变量 |
| [.env.example](.env.example) | 全部环境变量与功能开关 |
