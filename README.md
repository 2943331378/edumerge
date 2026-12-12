<p align="center">
  <img src="frontend/public/logo_converted.svg" alt="EduMerge Logo" width="120" />
</p>

<h1 align="center">智融 EduMerge</h1>

<p align="center">
  <strong>AI 学习伴侣 &mdash; 将碎片化文档转化为系统性知识体系</strong>
</p>

<p align="center">
  <a href="https://spring.io/projects/spring-boot"><img src="https://img.shields.io/badge/Spring%20Boot-3.2.4-6DB33F?style=flat-square&logo=springboot&logoColor=white" alt="Spring Boot" /></a>
  <a href="https://nextjs.org/"><img src="https://img.shields.io/badge/Next.js-16.2.4-000000?style=flat-square&logo=nextdotjs&logoColor=white" alt="Next.js" /></a>
  <a href="https://react.dev/"><img src="https://img.shields.io/badge/React-19.2-61DAFB?style=flat-square&logo=react&logoColor=white" alt="React" /></a>
  <a href="https://milvus.io/"><img src="https://img.shields.io/badge/Milvus-2.4.4-00A1EA?style=flat-square&logo=milvus&logoColor=white" alt="Milvus" /></a>
  <a href="https://docs.langchain4j.dev/"><img src="https://img.shields.io/badge/LangChain4j-1.12.1-00B265?style=flat-square&logo=openai&logoColor=white" alt="LangChain4j" /></a>
  <a href="https://tailwindcss.com/"><img src="https://img.shields.io/badge/Tailwind%20CSS-v4-06B6D4?style=flat-square&logo=tailwindcss&logoColor=white" alt="Tailwind CSS" /></a>
  <a href="https://www.deepseek.com/"><img src="https://img.shields.io/badge/LLM-DeepSeek-536DFE?style=flat-square&logo=openai&logoColor=white" alt="DeepSeek" /></a>
  <a href="https://dashscope.aliyun.com/"><img src="https://img.shields.io/badge/Embedding-DashScope-FF6A00?style=flat-square&logo=alibabacloud&logoColor=white" alt="DashScope" /></a>
  <a href="https://www.rabbitmq.com/"><img src="https://img.shields.io/badge/RabbitMQ-async-FF6600?style=flat-square&logo=rabbitmq&logoColor=white" alt="RabbitMQ" /></a>
  <a href="#开源许可证"><img src="https://img.shields.io/badge/License-MIT-green?style=flat-square" alt="License" /></a>
</p>

---

## 目录

- [项目简介](#项目简介)
- [核心功能](#核心功能)
- [架构设计](#架构设计)
- [快速开始](#快速开始)
- [Docker 部署](#docker-部署)
- [API 端点](#api-端点)
- [项目结构](#项目结构)
- [开发与测试](#开发与测试)
- [部署与运维](#部署与运维)
- [开源许可证](#开源许可证)

---

## 项目简介

**信息过载**是每个深度学习者都会遭遇的困境：几十页的论文、上百页的教材、长篇的技术文档 &mdash; 读完就忘，检索低效，知识点始终碎片化。

**智融 EduMerge** 是一款集成了 RAG（检索增强生成）与多 AI 生成器协同的智能学习平台。它不只是一个"文档问答机器人"，而是一套完整的**学习全链路系统**：

- **数据汲取** &mdash; 上传 PDF / Word / PPT / TXT 等文档，异步向量化存入 Milvus；扫描版 PDF 自动回退视觉模型 OCR
- **知识解构** &mdash; AI 自动生成大纲、闪卡、测验、学习笔记、思维导图、知识图谱、讲解文稿与演示文稿
- **结构化记忆** &mdash; 上下文对话与导师 Agent、SM-2 间隔重复、错题本、FlowNote 学习日志、章节掌握度
- **学科组织** &mdash; 按学科空间组织多文档，支持跨文档对话、生成与分享（Hub）
- **可持续运营** &mdash; 按 credits 成本权重的配额体系、兑换码与套餐页、AI 成本计量与管理后台

后端为 Spring Boot 3 + Java 17，前端为 Next.js 16 + React 19 + TypeScript，二者同仓同发布。

---

## 核心功能

### 文档处理与 RAG 对话

基于检索增强生成的智能对话系统，支持 SSE 流式响应：

- **异步向量化管道**：文档上传后经 RabbitMQ 异步触发文本提取 &rarr; 递归分块（1000/100）&rarr; DashScope 嵌入向量化 &rarr; Milvus 持久存储；消息同步 ack + 死信队列 + 中间态自愈，文档处理保证幂等
- **增强检索**：查询改写、多查询变体、相关性过滤与检索缓存（TTL 120s）；Milvus 不可用时走 MySQL 词法兜底并显式标记降级
- **上下文记忆**：基于 MySQL 持久化对话历史，跨会话续接；每个文档独立会话隔离
- **反幻觉与溯源**：系统提示注入"仅基于参考文献回答"约束，回答引用来源标注文档标题
- **OCR 回退**：扫描版 PDF 自动走 Vision 模型（默认 `qwen3-vl-plus`）图片直传识别
- **导师 Agent（`/chat/v2`）**：意图路由 + 工具调用（搜索文档、生成卡片/测验、查看错题与到期复习等），危险操作经确认后执行

> 聊天检索范围必须显式：未指定文档/会话/学科范围的请求会被拒绝，不做"缺省即全库检索"，以保证不同用户文档之间的隔离。

### 学科空间

多文档按学科组织、跨文档学习：

- 学科（Subject）、文件夹（Folder）与文档的归属管理，支持学科下跨文档对话与内容生成
- 文档可加入 Hub 并分享 / 取消发布（经管理员审核上架）
- 学科维度的思维导图、笔记与章节掌握度统计

### AI 内容生成

下列生成器统一继承 `AiGeneratorBase`，具备熔断、指数退避重试、结构化 JSON 输出与成本埋点，且生成时传入已有内容去重：

- **文档大纲**：AI 生成文档结构大纲，支持按章节重新生成
- **SM-2 间隔重复闪卡**：预览审核 &rarr; 翻转学习 &rarr; 4 级自评（快捷键 1-4），`/flashcards/due` 查询到期卡片
- **测验与错题系统**：单选 / 多选 / 判断题，答题记录、错题重做、全局错题本与错题变式、按卡片组统计的薄弱度
- **学习笔记**：结构化笔记版本历史，支持流式生成、公式渲染与打印导出；思维导图（markmap 渲染，支持暗黑模式 PNG 导出）
- **知识图谱**：一次 LLM 调用提取跨文档核心概念与关系，react-force-graph-2d 力导向渲染，点击节点查看来源片段
- **讲解文稿（Lecture）**：按场景流式生成可讲解的文稿，支持单场景重新生成（Free 档能力墙，见[计费与配额](#计费与配额)）
- **演示文稿（Slides）**：生成 HTML 讲解演示文稿，沙箱播放器播放；功能开关默认关闭（`SLIDES_ENABLED` / `APP_SLIDES_ENABLED`，dev 环境开启）
- **作文批改（Essay）**：AI 生成作文题并给出批改反馈（含公式渲染）
- **学习计划（StudyPlan）**：基于掌握度生成阶段学习计划
- **考试模拟（Exam）**：按章节组织题目的模拟考试与独立测验会话（提交、作答记录）

### FlowNote 持续学习日志

记录学习过程中的洞见与想法：手动添加、AI 从对话中提取、分类筛选、复习标记与统计。

### 学习者看板与掌握度

一站式学习数据面板（`/stats/learner`）：今日待办与待复习、今日任务、学习概况、周度趋势、30 天热力图与目标、成就徽章、薄弱知识点、文档进度、章节掌握度。

### 模型选择（可选）

用户可自选模型（开关 `AI_USER_SELECTION_ENABLED` 默认关闭）：DeepSeek（flash 快速 / 思考模式、v4-pro）、通义千问 Plus、智谱 GLM-5.1 / GLM-4.7 等，含视觉模型；模型注册表初始化后以数据库为准，API Key 只存于服务器环境变量。历史偏好接口为 `/me`。

### 计费与配额

- **按 credits 计量**：不同 AI 动作按成本权重扣减（对话 1、闪卡 4、测验 5、笔记 8、知识图谱 12、演示文稿 30、讲解文稿 40 等，见 `app.quota.weights`），不再按调用次数；单请求只扣一次，Lua 脚本原子扣减，超限返回 402 + 40201
- **免费 / Pro 日额度**：默认免费 30 credits/日、Pro 200 credits/日（可通过环境变量调整）；讲解文稿、演示文稿为 Free 档能力墙
- **兑换码与套餐页**：`/pricing` 套餐页、`/billing/redeem` 兑换码通道，购买联系方式在套餐页展示
- **成本计量**：对话、生成等全部 AI 调用（含流式与 Agent 多轮调用）统一埋点落库 `usage_events`，管理端用量看板可按功能归因

### 用户认证与安全

- **JWT 双通道凭证**：`Authorization: Bearer` 头优先、HttpOnly Cookie（`edumerge_token` / `edumerge_refresh`，SameSite=Lax，生产 Secure）兜底；登录 / 注册 / 刷新写 Cookie，登出必须清 Cookie
- **邮箱验证码**：注册验证码、忘记密码 / 重置密码（阿里云 DirectMail，空配置时验证码走控制台打印）
- **fail-fast**：生产环境 `JWT_SECRET` 缺失或长度不足 32 字节直接拒绝启动
- 所有 API 通过 `SecurityUtils.getCurrentUserId()` 做数据隔离；管理端 `/admin/*` 由后端角色校验与前端路由双重保护

### 管理后台

`/admin` 下包含用户、文档、内容 Hub 审核、计费与兑换码、讲义配额与统计、AI 用量与成本、系统信息等页面。列表接口为服务端分页统计，禁止前端全量拉取后推导。

### 体验与移动端

- Landing、登录 / 注册 / 找回密码、定价页、导师页、演示页等独立路由；三态（loading / empty / error）分离的反馈与明确错误出口；AI 长任务生成状态存缓存层、视图卸载不中断，流式实时预览
- 移动端底部半屏对话、学科移动 Tab、触屏可达的悬停操作（≥44px 破坏性操作触控区），全局深 / 浅色主题，统一 Overlay 弹层原语（焦点陷阱、Esc 关闭、滚动锁）
- 新手引导（OnboardingTour）、快捷键帮助、通知中心

### 学科分类

文档上传时自动判断学科类型，生成内容时注入针对性策略：

| 类型 | 说明 |
|---|---|
| `ALGORITHM` | 算法 &mdash; 注重时间 / 空间复杂度分析 |
| `MATH` | 数学 &mdash; 公式推导、定理证明 |
| `PROGRAMMING` | 程序设计 &mdash; 代码示例、API 调用 |
| `SCIENCE` | 自然科学 &mdash; 实验现象、因果链 |
| `THEORY` | 计算机理论 &mdash; 形式化定义、证明 |
| `MEDICAL` | 医学 &mdash; 机制、症状、治疗 |
| `HUMANITIES` | 人文社科 &mdash; 时间线、人物、事件 |
| `GENERAL` | 通用兜底 |

---

## 架构设计

### 整体系统架构

```
┌──────────────────────────────────────────────────────────────┐
│  Frontend (Next.js 16 / React 19)                            │
│  工作区主页面 · 学科空间 · 导师对话 · 管理后台 · 定价页       │
│  Flashcard / Quiz / Exam / Essay / Slides / Lecture 视图      │
└──────────────────────────┬───────────────────────────────────┘
                           │  HTTP/REST + SSE（/api）
┌──────────────────────────┴───────────────────────────────────┐
│  Backend (Spring Boot 3.2.4 / Java 17)                       │
│  Controller（38 个）→ Service → AI 生成器（AiGeneratorBase）  │
│  Security（JWT + Cookie）· MQ · Milvus Store · Config        │
└─────┬──────────────┬───────────────┬──────────────┬──────────┘
      ▼              ▼               ▼              ▼
   MySQL          Redis          RabbitMQ        Milvus
  （关系数据）   （缓存/配额）   （异步向量化）   （向量检索）
      ▲
      └── DeepSeek（对话/生成）· DashScope（嵌入/视觉）
          智谱 GLM 等 OpenAI 兼容模型（可选自选）
```

- REST 统一返回 `Result<T>`，`code=0` 表示成功；业务异常由全局处理器映射真实 HTTP 状态码，不返回 HTTP 200 掩盖错误，5xx 只回通用描述 + traceId
- SSE 统一走 `web/sse/SseStream`（串行化发送、`[DONE]` 收尾、心跳、取消传播）；异步线程显式传播安全上下文，不依赖隐式继承
- 聊天检索与文档向量写入不包数据库事务；删除路径用事务后回调清理向量与文件

### RAG 数据处理管道

```
文档上传（PDF/Word/PPT/TXT，单文件 ≤ 50MB）
  → DocumentService 存储文件
  → EmbeddingProducer 投递 RabbitMQ EMBEDDING_QUEUE
  → DocumentListener 同步消费（处理完成才 ack；失败落库 FAILED + 死信队列）
    → PDFBox 提取文本（文本型）/ Vision 模型 OCR（扫描型回退）
    → SubjectClassifier 学科分类
    → 递归分块（1000/100）
    → text-embedding-v4 向量化（1024 维）
    → Milvus 存储（写入前清理同文档旧切片与旧向量，保证幂等）
  → document.status = COMPLETED（中间态由恢复任务定时兜底）

用户提问（范围必须显式：文档 / 会话 / 学科）
  → 查询改写 + 多查询变体
  → Milvus 检索（阈值 0.35 + Top-K 5）→ 相关性过滤 → 120s 缓存
    （Milvus 不可用时 MySQL 词法兜底，并标记降级来源）
  → 构建反幻觉系统提示（引用标注文档标题）
  → ChatModel（DeepSeek）→ SSE 流式返回
```

### 模型配置

模型均走 OpenAI 兼容接口，可通过环境变量切换（详见 `.env.example` 与 `application.yml`）：

| 用途 | 默认模型 | 提供商 |
|---|---|---|
| RAG 对话 / 导师 | `deepseek-flash`（`LLM_MODEL`） | DeepSeek |
| 内容生成（大纲/闪卡/测验/笔记/讲义/演示等） | `deepseek-flash` | DeepSeek |
| 嵌入向量化 | `text-embedding-v4`（1024 维） | DashScope（阿里云百炼兼容模式） |
| 图像 OCR / 视觉 | `qwen3-vl-plus`（`VISION_MODEL`） | DashScope |
| 可选自选模型 | DeepSeek v4-pro、Qwen Plus、GLM-5.1 / 4.7 等 | 见模型注册表 |

> DeepSeek 已于 2026-07-24 停用 `deepseek-chat` / `deepseek-reasoner`，现行名为 `deepseek-flash` 与 `deepseek-v4-pro`，仓库配置已对齐。

---

## 快速开始

### 环境要求

| 组件 | 版本 | 说明 |
|---|---|---|
| Java | 17 | 后端运行环境 |
| Maven | 3.6+ | 后端构建 |
| Node.js | 20+（CI 使用 22） | 前端开发环境 |
| MySQL | 8.0+ | 关系数据库 |
| Redis | 7.0+ | 缓存与配额计数 |
| RabbitMQ | 3.x | 异步消息队列 |
| Milvus | 2.4+ | 向量数据库（standalone，依赖 etcd + MinIO） |

### 1. 克隆项目

```bash
git clone https://github.com/2943331378/edumerge.git
cd edumerge
```

### 2. 配置环境变量

完整模板见 `.env.example`，复制后填写：

```bash
cp .env.example .env
```

关键变量：

| 变量 | 必填 | 说明 |
|---|---|---|
| `JWT_SECRET` | 生产必填 | 强随机签名密钥（至少 32 字节），如 `openssl rand -base64 48`；缺失时生产启动被拒 |
| `DEEPSEEK_API_KEY` | 是 | DeepSeek API Key（对话与内容生成） |
| `AI_API_KEY` | 是 | DashScope API Key（嵌入与视觉模型） |
| `GLM_API_KEY` | 可选 | 智谱 GLM Key（启用 GLM 自选模型时） |
| `MYSQL_ROOT_PASSWORD` / `MYSQL_DATABASE` | 全栈部署必填 | MySQL 密码与库名 |
| `RABBITMQ_USERNAME` / `RABBITMQ_PASSWORD` | 全栈部署必填 | RabbitMQ 账号与密码 |
| `REDIS_PASSWORD` | 可选 | 为空则无密码连接 |
| `MAIL_*` | 可选 | 验证码邮件（阿里云 DirectMail；为空时验证码打印到后端控制台） |
| `AUTH_COOKIE_SECURE` | 可选 | Cookie Secure 开关，生产 HTTPS 默认 `true` |
| `SLIDES_ENABLED` / `APP_SLIDES_ENABLED` | 可选 | 演示文稿功能开关，默认 `false` |
| `AI_USER_SELECTION_ENABLED` | 可选 | 用户自选模型开关，默认 `false` |

本地开发也可直接用环境变量注入（注意后端 dev 配置含本地专用密钥与数据库默认账号，**切勿带入生产**）：

```bash
export DEEPSEEK_API_KEY="sk-your-deepseek-key"
export AI_API_KEY="sk-your-dashscope-key"
export JWT_SECRET="your-jwt-secret-at-least-32-bytes-long"
```

### 3. 启动中间件

推荐用 Docker Compose 只启动基础设施（不含前后端应用服务）：

```bash
docker compose up -d mysql redis rabbitmq etcd minio milvus-standalone
```

也可以用本地安装的 MySQL / Redis / RabbitMQ，并以 Docker 单独运行 Milvus：

```bash
docker run -d --name milvus-standalone \
  -p 19530:19530 -p 9091:9091 \
  milvusdb/milvus:2.4.4
```

数据库表在后端首次启动时通过 `schema.sql` 自动创建；后续增量迁移位于 `backend/src/main/resources/db/migration_*.sql`，生产部署不会自动执行迁移（见[部署与运维](#部署与运维)），新迁移需手动同步到服务器数据库。

### 4. 启动后端

```bash
cd backend

# 构建（必须分两步 &mdash; Windows 下合并执行会导致资源未正确打包）
mvn clean
mvn package -DskipTests

# 启动（Windows 本地不要用 mvn spring-boot:run，会触发 classpath 长度上限）
java -Dfile.encoding=UTF-8 -jar target/edumerge-backend-1.0.0.jar
```

API 服务地址：`http://localhost:8085/api`，健康检查：`GET /api/health/ping`、`GET /api/actuator/health`。

### 5. 启动前端

```bash
cd frontend
npm install
npm run dev
```

前端地址：`http://localhost:3000`，注册账号后登录即可使用（本地测试账号仅限按开发配置初始化的本地库，见仓库 `AGENTS.md`，请勿在任何共享 / 生产环境使用测试凭据）。

---

## Docker 部署

### 全栈一键启动（本地 / 演示）

`docker-compose.yml` 提供 9 个服务（MySQL、Redis、RabbitMQ、etcd、MinIO、Milvus、后端、前端、Nginx），前后端默认使用 GitHub Container Registry 镜像（`ghcr.io/2943331378/edumerge-backend:latest`、`...-frontend:latest`），也可在 compose 中改为本地 `build`：

```bash
cp .env.example .env   # 填入 API Key、数据库密码与 JWT_SECRET
docker compose up -d
docker compose ps
```

经 Nginx 访问：前端 `http://localhost/`，API 在 `/api` 下。也可以使用宝塔面板部署应用容器，参考 `nginx-baota.conf`；生产服务器实际使用 `docker-compose.prod.yml`（仅 backend + frontend 两个应用容器，MySQL / Redis / RabbitMQ / Milvus / Nginx 由宝塔托管），详见[部署与运维](#部署与运维)。

---

## API 端点

所有接口前缀为 `/api`（`server.servlet.context-path=/api`），统一返回 `Result<T>`（`code=0` 成功）；需要登录的接口支持 `Authorization: Bearer <token>` 或 HttpOnly Cookie。下面为代表性端点（共 186 个映射，全量见各控制器源码）：

### 文档、会话与学科

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/documents/upload` | 上传文档（PDF/Word/PPT/TXT），触发异步向量化 |
| GET | `/documents` | 查询文档列表 |
| DELETE | `/documents/{id}` | 删除文档（级联清理向量、会话与关联内容） |
| POST | `/documents/{id}/retry` | 重试失败的文档处理 |
| GET | `/sessions` | 查询学习会话列表 |
| DELETE | `/sessions/{id}` | 删除会话 |
| GET / POST | `/subjects`、`/subjects/{id}/documents` | 学科空间与学科-文档关联 |
| GET / POST / DELETE | `/folders` | 文档文件夹 |
| POST | `/hub/documents/{docId}/join`、`/share`、`/unpublish` | 内容 Hub 加入、分享、取消发布 |

### 对话

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/rag/chat` | 同步 RAG 对话 |
| POST | `/chat/stream` | 学习对话流式响应（SSE） |
| POST | `/chat/v2/stream` | 导师 Agent 流式响应（SSE，工具调用 + 意图路由） |
| POST | `/chat/v2/actions/confirm` | 确认导师 Agent 的待执行动作 |
| POST | `/agent/plan` | Agent 计划生成（SSE） |
| GET | `/rag/history` | 查询对话历史 |
| GET | `/conversations` | 查询对话线程列表 |

> 对话必须显式指定文档 / 会话 / 学科范围之一，范围为空时返回 400。

### AI 内容生成

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/documents/ai-generate/outline` | AI 生成文档大纲 |
| POST | `/flashcards/generate` | AI 生成闪卡；GET 查询；PUT `/flashcards/{id}/review` SM-2 自评；GET `/flashcards/due` 到期复习 |
| POST | `/quizzes/generate` | AI 生成测验题 |
| POST | `/quizzes/attempts` | 保存答题记录；GET `/quizzes/error-book` 全局错题本；GET `/quizzes/weakness` 薄弱度统计 |
| POST | `/notes/generate`、`/notes/stream` | AI 生成学习笔记（同步 / SSE） |
| POST | `/mindmap/generate`、`/mindmap/stream` | 生成思维导图 |
| POST | `/knowledge-graph/generate` | AI 生成知识图谱 |
| POST | `/lectures/draft`、`/lectures/{id}/stream` | 讲解文稿草稿与流式生成；单场景重生成 `/lectures/{id}/scene/{sceneNo}/regenerate` |
| POST | `/slides/stream` | 演示文稿流式生成（需开启开关） |
| POST | `/essays/generate-question`、`/essays/grade` | 作文题生成与 AI 批改 |
| POST | `/study-plan/generate` | AI 生成学习计划 |
| POST | `/exam/documents/{docId}/sections/init` 等 | 考试模拟章节初始化与出题；`/exam/sessions/{id}/submit` 提交会话 |

### 学习工具与个人

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/flownote` | FlowNote 条目列表；POST `/flownote/extract` AI 提取；POST `/flownote/entries` 手动创建 |
| GET | `/stats/learner` | 学习者个人中心看板 |
| GET | `/stats/documents/{docId}/chapters` | 章节掌握度 |
| GET | `/notifications` | 通知列表 |
| GET/PUT | `/me/model-routing` | 查询 / 设置用户模型偏好（需开启自选模型）；GET `/me/model-options` 可选模型列表 |

### 认证、计费与管理

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/auth/send-register-code` | 发送注册邮箱验证码 |
| POST | `/auth/register`、`/auth/login` | 用户注册 / 登录（JWT + HttpOnly Cookie） |
| POST | `/auth/refresh`、`/auth/logout` | 刷新凭证 / 登出（清 Cookie） |
| POST | `/auth/forgot-password`、`/auth/reset-password` | 找回与重置密码 |
| GET | `/billing/plans` | 套餐列表（定价页数据） |
| POST | `/billing/redeem` | 兑换码兑换 |
| GET | `/quota/me` | 查询当前配额与额度 |
| GET | `/admin/users`、`/admin/documents` | 管理端用户 / 文档列表（支持 `page`/`size` 分页） |
| POST | `/admin/hub/{docId}/review` | 内容 Hub 审核上架 |
| GET | `/admin/usage/summary` | AI 用量与成本看板数据 |
| GET | `/health/ping` | 健康检查 |

---

## 项目结构

```
EduMerge/
├── backend/                          # Spring Boot 后端（Java 17、Maven）
│   └── src/main/java/com/edumerge/
│       ├── controller/               # REST 端点（38 个控制器）
│       ├── service/                  # 业务逻辑（会话/统计/配额/计费等）
│       ├── ai/                       # AI 生成器（12 个，继承 AiGeneratorBase）
│       │   └── agent/                # 导师 Agent：意图路由、工具注册表、执行循环
│       ├── security/                 # JWT + HttpOnly Cookie 认证
│       ├── mq/                       # RabbitMQ 生产者/消费者/死信
│       ├── config/                   # Spring 配置 Bean（模型工厂/线程池等）
│       ├── store/                    # Milvus 向量存储与检索降级
│       ├── entity/                   # MyBatis-Plus 实体
│       ├── mapper/                   # MyBatis-Plus Mapper
│       └── dto/                      # 数据传输对象
│   └── src/main/resources/db/        # schema.sql + 增量迁移 migration_*.sql
├── frontend/                         # Next.js 前端（App Router）
│   └── src/
│       ├── app/                      # 页面路由：工作区主页、dashboard、hub、
│       │                             #   subjects 学科空间、tutor 导师、pricing 定价、
│       │                             #   admin 管理后台、landing/login/register 等
│       └── components/               # 视图组件与 ui/ 基础组件（19 个，含 Overlay 原语）
├── docker-compose.yml                # 全栈 Docker 部署（9 服务）
├── docker-compose.prod.yml           # 生产部署（仅 backend + frontend 容器）
├── nginx.conf / nginx-baota.conf     # Nginx 反向代理（直连 / 宝塔）
├── scripts/                          # 部署与校验脚本（容量/迁移检查、发布脚本）
├── docs/                             # 产品、架构、运维与审计文档（OPS-RUNBOOK 等）
├── DESIGN.md / DESIGN-ADMIN.md       # 学习者端 / 管理员端设计系统
└── AGENTS.md / CLAUDE.md             # 仓库开发指南与后端不变量
```

---

## 开发与测试

CI（`.github/workflows/ci.yml`）在每个 PR 与 `main` 推送时运行：后端 `mvn clean verify`、前端类型检查 + Lint + 单测 + 构建、ops 脚本与 Compose/Nginx 语法检查。合并前请本地同样通过：

```bash
# 后端：默认只跑单元测试（不依赖 MySQL/Milvus/Redis）
cd backend && mvn test
# 集成测试（需本机基础设施，用例标 @Tag("integration")）
mvn test -Pintegration

# 前端
cd frontend
npx tsc --noEmit
npm run lint
npm test
npm run build
npm run test:e2e   # Playwright 端到端测试
```

测试分层约定：新增依赖基础设施的测试必须打 `@Tag("integration")`，保证默认套件在干净机器上为绿；单测不依赖真实 AI 模型或网络，AI / 数据库调用使用 mock。提交请使用 Conventional Commits（`feat(scope): ...`、`fix(scope): ...`）。

---

## 部署与运维

生产部署由 GitHub Actions 自动完成，**CI 成功后才触发构建部署**，不要重复走手动发布流程（`workflow_dispatch` 仅作应急通道）：

1. `main` 的 CI（`.github/workflows/ci.yml`）通过后，Deploy 工作流（`workflow_run`）检出该提交，以 Docker Buildx 构建前后端镜像并推送阿里云 ACR
2. 随后将该提交的迁移 SQL 与部署脚本同步到服务器，执行 `scripts/deploy_prod.sh`：内置 DB 备份、迁移门禁（`scripts/check_migration_status.sh`，缺迁移直接中止）、`:previous` 镜像保留、健康检查与失败自动回滚；任一步失败不继续发布
3. 服务器以 `docker compose -f docker-compose.prod.yml` 运行 `edumerge-backend`（host 网络、内存限额 1g）与 `edumerge-frontend`，基础设施与 Nginx 由宝塔托管；前端镜像构建固定传 `NEXT_PUBLIC_API_BASE=/api`

关键运维约束（细节见 `docs/OPS-RUNBOOK.md` 与 `AGENTS.md`）：

- **数据库迁移不随部署自动执行**：新增 `migration_*.sql` 后必须手动在服务器数据库同步，否则部署前门禁会中止发布
- `JWT_SECRET` 须在 `.env`、服务器 shell 环境与 CI Secret 三者一致（不一致拒绝部署；确认轮换才设 `ALLOW_JWT_ROTATION=1`），缺失时容器直接拒启
- 健康检查走 `http://127.0.0.1:8085/api/actuator/health`（context-path 为 `/api`）；`/api/actuator/prometheus` 仅允许本机抓取，公网由 Nginx 返回 404
- 生产 ECS 内存约 2GB：不要在服务器上执行 `npm ci` / 安装依赖，默认走 CI/CD 镜像发布；上线前可跑 `bash scripts/check_capacity.sh` 巡检容量
- 容器内访问宿主机服务用 `host.docker.internal`（或 prod compose 的 host 网络直连本机端口），不能用 `localhost` 指代宿主机后端

---

## 开源许可证

本项目采用 [MIT License](LICENSE) 开源。

---

<p align="center">
  <sub>Made with ❤️ by <a href="https://github.com/2943331378">EduMerge</a> &mdash; 2026 大数据要素素质大赛参赛作品</sub>
</p>
