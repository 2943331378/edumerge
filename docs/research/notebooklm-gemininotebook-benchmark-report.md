# NotebookLM（Gemini Notebook）对标研究报告

> 研究日期：2026-10-25　|　研究对象：Google NotebookLM（2026 年 7 月已更名 Gemini Notebook，域名 notebook.google）
> 对标项目：EduMerge（Spring Boot 后端 + **Next.js 16 / React 19** 前端）
> 报告性质：纯研究与分析文档。本报告不修改任何业务代码、协议或配置。

---

## 1. 执行摘要

本次对标聚焦 NotebookLM 的**资料问答、来源引用与学习资料组织**三条主线，通过官方帮助文档、官方博客、多个独立第三方教程的收敛验证，以及浏览器匿名实地观察（受限，见 §11）收集证据，并逐点核对了 EduMerge 的现有实现。

**最重要的三个发现：**

1. **EduMerge 的引用基础设施比预期完整**——后端 `CitationSources` 已输出 `index/content/score/documentId/chunkIndex/retrievalMode`，前端已有 `CitationChip` 行内渲染、`SourceReader` 全文阅读器、置信度徽章（且正确排除了降级检索的占位分）。真正的差距不在"有没有引用"，而在三处精化：**提示词只要求在回答末尾标注 `[段落N]`**（NotebookLM 是逐句行内引用）、**引用数据缺文档标题**（学习者看引用 chips 时不知道来自哪份资料）、**悬停不显示原文引文**。
2. **NotebookLM 的"上传即引导"是资料组织体验的核心**——来源加载完成后自动生成 Source Guide（摘要 + 建议问题），≥5 份来源自动按主题分类打标；而 EduMerge 文档解析完成后用户面对的是空白状态，需要自己想第一个问题。
3. **拒答机制两边同构**，EduMerge 提示词已含"在该材料中未找到相关内容 + 建议换个角度提问"，与 NotebookLM 的"Information not in sources"拒绝路径一致。此项为现有优势，只需在交互上更显性。

本报告给出 1 项 P0、5 项 P1、3 项 P2 改进建议，并推荐第一批实施组合（全部在现有架构上小步迭代，无需协议级重写）。

---

## 2. 环境与工具能力检查结果

| 检查项 | 结果 | 说明 |
|---|---|---|
| 工作目录与 Git | `E:\EduMerge`，main 分支，工作区干净，跟踪 origin/main | 无未提交改动，纯研究安全 |
| 前端框架事实核查 | `frontend/package.json:28-31` → next 16.2.4 / react 19.2.4 | **任务描述中"Vue 前端"与实际不符，EduMerge 前端是 Next.js 16 / React 19**，本报告按实际代码分析 |
| REA MCP 服务 | 已注册（`~/.zcode/cli/config.json` → `mcp.servers.rea`，v6.7.0，207 个工具），本会话已加载 | `rea doctor`：node/host 健康；Ghidra/IDA/Hopper/JADX/Kuna 五个原生分析引擎未配置 |
| REA 能力边界 | 可用：JS/Electron 应用静态分析、CDP 网页观察、抓包文件解析（HAR/pcap/SAZ）、SQLite、WASM 等；不可用：原生二进制反编译（缺引擎） | 对 SaaS 产品 NotebookLM，二进制逆向本就不适用（见下方原则） |
| 浏览器能力 | ZCode 内置浏览器（IAB）可用：导航、DOM 快照、交互、截图；本机有 Chrome/Edge 可供 CDP | 用于 NotebookLM 落地页观察 |
| 网络调研能力 | WebSearch / WebFetch 可用（该环境并发受限，需串行调用） | 官方文档与第三方教程验证 |
| 公开技术信息途径 | 官方帮助中心（support.google.com/gemininotebook）、官方博客（blog.google）、产品页、第三方教程 | 内部架构无公开资料，见 §5 |

**方法论原则（依任务边界执行）：** 未将 REA 的程序逆向能力用于或试图用于访问 NotebookLM 服务端源码；未尝试绕过登录墙或地区限制；所有 NotebookLM 结论均来自可公开访问的资料与匿名页面观察；所有 EduMerge 结论均来自实际代码阅读并附 `file:line`。

---

## 3. 目标产品的用户流程（基于公开资料还原）

### 3.1 NotebookLM 的核心概念模型

**Notebook = 学习空间**（EduMerge 中对应"文档会话/学科"）。流程为：

1. **建笔记本**（单一主题聚焦——官方指南明确提示混入无关材料会稀释回答质量）。
2. **添加来源**：PDF、网站、YouTube、音频、Google Docs/Slides/Sheets、Word、PPT、CSV、TXT、Markdown、ePub、图片、粘贴文本、Play Books 等；单来源上限 50 万词 / 200MB；免费版每笔记本 50 来源、100 个笔记本，付费档最高 600 来源。
3. **来源就绪即有产出**：自动生成 Source Guide（来源摘要 + 建议问题）；来源 ≥5 份时自动按主题打标分类。首次添加来源还可能自动生成一个起步式 artifact。
4. **提问聊天**：回答始终 grounded 于已选来源，行内编号引用；悬停显示原文引文 tooltip，点击打开来源查看器并高亮原文段落。
5. **来源勾选**：可只勾选部分来源缩小回答依据范围。
6. **发现来源（Discover sources / Deep Research）**：在笔记本内搜索网络或 Drive 补充资料，找到后加入笔记本。
7. **Studio 产出**：音频概览（含 Brief/Critique/Debate 三种格式）、视频概览、报告（按来源主题动态建议格式、支持自定义格式）、闪卡、测验、思维导图、信息图、幻灯片、数据表格。
8. **沉淀**：有用的回答可保存为笔记本内笔记，在其基础上继续构建；笔记本可私享或公开链接分享（查看者可提问、浏览生成内容，不能编辑来源）。

### 3.2 拒答与安全（官方帮助文档确认）

回答失败的三种情形：**安全标记**（来源触发敏感内容）、**表述不清**（来源多时先检索最相关信息，建议改得更具体）、**信息不在来源中**（拒绝在来源之外作答）。

### 3.3 学习向功能（官方 2025-09 博客确认）

- **闪卡/测验**：从来源即时生成，可自定义主题与难度；"explain"给出详细解释并**带引用回溯原始来源**；完全 grounded 于用户来源。
- **Learning Guide**：聊天定制模式，开放式提问引导学生参与，不直接给答案，分步拆解（苏格拉底式）。
- **Mind Map**：缩放/平移、展开收起分支、**点击节点在聊天中就节点话题追问**、可下载；移动 App 不支持。
- **教育者集成**：OpenStax 教科书预置笔记本；Gemini LTI 接入 Canvas / Schoology / Google Classroom。

---

## 4. 功能与交互证据清单

> 可信度分级：**A=本会话第一手观察**；**B=官方文档/博客（本会话抓取）**；**C=多来源独立收敛的二手信息**；**U=未能验证**。

| # | 研究问题 | 观察/证据 | 来源 | 可信度 | 未确认部分 |
|---|---|---|---|---|---|
| F1 | 产品现状 | 更名 Gemini Notebook，域名 notebook.google；落地页标题与 FAQ 均确认 | 匿名浏览器观察 notebook.google | A | — |
| F2 | 公开笔记本生态 | 精选公开笔记本 4 个（来源数 17/46/45/267），文案"可提出问题，生成摘要" | 匿名浏览器观察 | A | — |
| F3 | 输出形态全景 | 落地页展示 9 种：音频/视频概览、思维导图、报告、抽认卡、测验、数据表格、信息图、演示文稿 | 匿名浏览器观察 | A | — |
| F4 | 匿名查看限制 | `/notebook/{id}` 匿名访问被重定向至 `?location=unsupported`（当前地区不支持） | 匿名浏览器观察 | A | 受支持地区的完整匿名查看体验 |
| F5 | grounded 回答 | "designed to answer questions based on the information provided in your uploaded sources" | 官方帮助 16164461 | B | — |
| F6 | 拒答三情形 | 安全标记 / 表述不清（先检索最相关信息） / 信息不在来源中 | 官方帮助 16164461 | B | 拒答的具体 UI 呈现文案 |
| F7 | 来源类型 | 官方列 PDF/网站/YouTube/音频/Docs/Slides；第三方补充 Word/PPT/Sheets/CSV/TXT/MD/ePub/图片/粘贴文本 | 官方帮助 + nexploreinfo 指南 | B+C | 各类型的解析深度差异 |
| F8 | 数量限制 | 免费 50 来源/笔记本、100 笔记本；付费最高 600；单来源 50 万词/200MB | 官方 plans 页（经搜索）+ 第三方 | B+C | 各付费档精确差异 |
| F9 | Mind Map 交互 | 缩放/展开收起/点击节点提问/下载；移动 App 不支持；重建需删除笔记 | 官方帮助 16212283 | B | — |
| F10 | 公开分享能力 | 查看者可提问、浏览生成内容；不能编辑来源；个人账户才可公开分享 | 官方博客（2025-06） | B | — |
| F11 | 学习功能矩阵 | 闪卡/测验可自定义主题难度、explain 带引用；Reports 动态建议格式；Learning Guide 苏格拉底式；音频概览三格式；OpenStax/LTI | 官方博客（2025-09-08） | B | — |
| F12 | 引用交互细节 | 行内编号 chips；悬停 tooltip 显示原文引文；点击打开来源查看器并高亮原句 | Stanford KB、Learn Prompting、Monsha、NotebookBloom 等 ≥4 独立来源 | C（收敛一致） | tooltip 具体样式、PDF 内定位机制（页码 vs 偏移） |
| F13 | Source Guide | 上传后自动生成（摘要+建议问题）；≥5 来源自动主题分类 | nexploreinfo 指南 + 多教程一致 | C | 自动分类的具体 UI |
| F14 | 来源勾选 | 可勾选子集缩小回答范围 | nexploreinfo 指南 + Reddit 教程 | C | — |
| F15 | 回答存为笔记 | 核对引用后可保存为笔记本内笔记继续构建 | nexploreinfo 指南 | C | — |
| F16 | Studio 起步 artifact | 首次添加来源可能自动生成起步式 artifact | nexploreinfo 指南 | C | — |
| U1 | 内部检索架构 | 切分参数、排序/重排、引用与 PDF 页码的映射机制 | 无公开资料 | U | — |
| U2 | 流式协议 | SSE/WebSocket 细节、事件结构 | 无公开资料 | U | — |

---

## 5. 技术机制分析及证据可信度

**NotebookLM 侧（推断框架，非确认事实）：**
其"行内编号引用 → 悬停原文 → 点击高亮"体验，技术上必然要求：检索结果带**可定位坐标**（页码或字符偏移）、答案生成时**约束引用编号与检索块对齐**、前端有**来源查看器组件**接收定位参数。这些是基于公开行为的合理推断（推断依据见 F12），内部实现细节未知（U1）。第三方逆向库（如 GitHub 上的 notebooklm-py RPC 文档）佐证了 Discover sources 等功能面的存在，但本报告不依赖其对内部协议的描述作为结论依据。

**EduMerge 侧（本会话代码核实）：**

| 机制 | 实现位置 | 要点 |
|---|---|---|
| 引用序列化 | `backend/.../ai/CitationSources.java:15-34` | `index(1-based)/content/score/documentId/chunkIndex/retrievalMode`；**无页码、无文档标题、无字符偏移**；降级标记保留（`retrievalMode=lexical_fallback`） |
| 检索 | `backend/.../ai/AiRagService.java:120-127, 853-870` | 查询改写多查询、相关度过滤、fast-path（阈值 0.7）、章节约束检索（chunk 范围过滤）、120s 结果缓存 |
| 切分 | `backend/.../service/EmbeddingPipelineService.java:43-46, 113` | 递归切分，chunk 1000 字符 / overlap 100 |
| 提示词 | `backend/.../ai/PedagogyPolicy.java:28-91` | 三模式（讲解/苏格拉底/应试）；**引用规则为"回答末尾标注 `[段落N]`"**（34/44/69/85 行）；无上下文时诚实拒答（20-26 行） |
| SSE 协议 | `backend/.../web/sse/SseStream.java` + `ai/tutor/SseEventWriter.java:18-46` | 单键 JSON 帧：`{token}` / `{activity}` / `{sources}` / `{part}` / `{error}` / `{done:{path,latencyMs}}` + `[DONE]` 哨兵；心跳注释帧 |
| 多文档检索 | `backend/.../controller/TutorChatController.java:126-137` | `subjectId → subjectService.listDocumentUuids(subjectId)`，学科级聊天跨全部资料检索；也支持单文档 `documentId` |
| 前端引用消费 | `frontend/src/components/chat/MessageBubble.tsx:21-29, 136-145, 465-525` | `SourceRef{documentId,chunkIndex,content,score}`；正文内 `[1]`/`[段落N]` 经 `renderWithCitations` 渲染为 `CitationChip`；"参考来源 (N)"折叠区；置信度徽章（**降级检索结果不参与统计**，136 行注释确认） |
| 前端来源阅读 | `frontend/src/components/chat/SourceReader.tsx:16-34` | 引用芯片跳转全文阅读器 |
| 聊天流式 | `frontend/src/lib/api.ts:552-592`、`lib/sse.ts:21-75`、`ChatRoom.tsx:259-313` | fetch stream（非 EventSource）、120s 流超时（token 重置）、rAF 合帧、AbortController + 模块级跨挂载取消注册表 |
| 上传状态机 | `entity/Document.java:31-32`、`service/DocumentService.java:170,305` | UPLOADING/PROCESSING/COMPLETED/FAILED + statusMessage；前端 2s 条件轮询、15 分钟上限（`useSessionState.ts:39-87`） |

---

## 6. EduMerge 现状分析（亮点与短板并存）

**已是优势（无需改动的对标项）：**
- 三种导师模式中已有**苏格拉底式**（`SOCRATIC_PROMPT` + 前端 `ModeSelector`/`TutorTopBar` 入口），与 NotebookLM Learning Guide 同构。
- 拒答规则已内建（诚实回答"未找到相关内容" + 建议换个角度提问），与 F6 同构。
- 置信度徽章正确处理了降级检索（占位分不参与统计）——这是很多产品都会踩的坑。
- SSE 基础设施规范（`SseStream` 串行化、[DONE] 延迟 complete）、聊天流式取消/超时/合帧完整。
- 闪卡 SM-2 四级自评、测验成绩卡、错题回顾的学习闭环完整；知识图谱用 force-graph 力导向图而非简单渲染。
- 移动端有底部导航、抽屉侧栏（左滑关闭）、44px 触控目标。

**主要短板（对应 §7 差距表）：**
- 引用只做"末尾汇总"，学习者无法把**具体论断**回溯到依据；引用数据无文档标题，多资料场景下 `[段落1]` 无法区分来源。
- 文档就绪后无 Source Guide 式引导（建议问题/摘要卡）。
- 学科聊天无法勾选来源子集（只有"单文档 or 全学科"两极）。
- 思维导图（markmap）为静态展示，节点不可追问。
- 无"回答一键存为笔记"（待验证：需确认 FlowNote 与聊天是否已打通）。

---

## 7. 差距对比表

| 维度 | NotebookLM 可验证行为（证据#） | EduMerge 当前实现（证据位置） | 差距 | 建议方向 |
|---|---|---|---|---|
| 引用标注形态 | 逐句行内编号 chips，论断级回溯（F12） | 提示词仅要求**回答末尾** `[段落N]`（`PedagogyPolicy.java:34,44`）；前端 `renderWithCitations` 其实**已支持**行内 chip 渲染（`citation-utils.tsx:37-57`），但模型很少内联标注 | 提示词与前端能力错位——改提示词即可点亮已有前端能力 | P0 |
| 引用信息密度 | 悬停显示原文引文；来源含标题可辨（F12/F13） | chip 无 hover 预览（未实现）；引用数据无文档标题（`CitationSources.java`） | 学习者判断"来自哪份资料"需点进 SourceReader | P1 |
| 多资料综合问答 | notebook 多来源 + 勾选子集（F14） | 单文档 / 学科全量两极（`TutorChatController.java:126-137`） | 缺来源子集选择 | P1 |
| 上传后引导 | Source Guide 自动摘要 + 建议问题 + 自动分类（F13/F16） | 处理状态卡（`ProcessingStatusCard`）→ 就绪后空白，需手动生成大纲 | 就绪时刻的学习牵引缺失 | P1 |
| 拒答呈现 | 三情形官方定义（F6） | 提示词规则（`PedagogyPolicy.java:20-26,32`） | 同构；缺结构化状态区分（安全 vs 检索失败 vs 超范围），当前统一为一条提示 | P2 |
| 思维导图 | 节点可点击追问（F9） | markmap 静态渲染（`MindMapViewer.tsx:38,127`） | 节点级交互缺失 | P1 |
| 闪卡/测验回溯 | explain 带引用（F11） | 测验已有 `QuizVerifyBadge` 校验徽章（`QuizView.tsx:1510-1532`）；闪卡 explain 引用回溯待验证 | 部分对齐 | P2 |
| 回答沉淀 | 存为笔记本内笔记（F15） | 有 FlowNote/StudyNote 体系；聊天回答→笔记链路**待验证** | 可能已部分打通 | P1（验证后定） |
| 知识组织单元 | Notebook（多来源聚焦单主题） | 文档会话 + 学科（9 Tab 空间）+ 文件夹（`DocumentFolderController`） | 概念对齐良好；缺"来源级标签/自动分类" | P2 |
| 分享 | 公开链接查看+提问（F10） | 平台内资料广场（hub），无匿名公开链接 | 商业形态不同，低优 | P2 |

---

## 8. 改进方案（按优先级）

### P0-1 逐句行内引用成为默认行为 + 引用补文档标题

1. **用户痛点**：学习者看到一段流畅回答，无法确认哪句有依据、哪句可能是幻觉；多资料学习中 `[段落3]` 不知道来自哪份文档。
2. **研究证据**：F12（NotebookLM 论断级行内引用是其信任机制核心）；F5/F6（grounded + 可验证）。
3. **问题位置**：`backend/.../ai/PedagogyPolicy.java:34,44,69,85`（"回答末尾标注 [段落N]"）；`ai/CitationSources.java:15-34` 与 `AiRagService.buildSources`（872-883 行，无 documentTitle）。
4. **建议交互**：提示词改为"**关键论断句后紧跟 `[段落N]` 标号**，回答末尾仍保留『参考』汇总"；前端 CitationChip 增加 `title` 属性显示文档名 + 悬停引文预览（与 P1-1 合并实现）。
5. **修改模块**：后端 `PedagogyPolicy`（3 段提示词）、`CitationSources`/`buildSources`（查 `DocumentMapper` 补标题，注意 N+1——matches 通常 ≤8 条，一次性批量查）、前端 `MessageBubble.tsx` / `citation-utils.tsx`。
6. **数据/协议变化**：SSE `sources` 帧每项增加可选字段 `documentTitle`（向后兼容，旧前端忽略）。
7. **兼容与回归风险**：提示词变化会改变输出节奏（行内标号增多），需回归流式渲染、`renderWithCitations` 对 `[段落N]` 与 `[N]` 两种形式的匹配、`SourceReader` 跳转；引用 chips 变多可能让正文视觉变密，样式上 chip 需轻量化。
8. **验收标准**：学科多文档提问时，回答中关键论断句尾有可点击 chip；chip 悬停显示该 chunk 原文与文档名；"参考来源(N)"数字与行内 chip 数一致；降级检索时行为不变。
9. **成本与不确定性**：后端 0.5 天 + 前端 0.5 天 + 回归 0.5 天。不确定性：模型对"逐句标注"的遵循度（需 prompt 迭代 2-3 轮）；低。

### P1-1 CitationChip 悬停原文引文预览

1. **痛点**：核对一条引用要离开对话进 SourceReader，成本高打断流。
2. **证据**：F12（悬停 tooltip 显示原文引文，NotebookLM 核心交互）。
3. **位置**：`frontend/src/components/chat/citation-utils.tsx`（CitationChip）、`MessageBubble.tsx:465-525`。
4. **交互**：hover/focus chip 弹出小卡片：文档名 + chunk 原文（content 字段已有，截断 200 字）+ "查看全文"入口。
5. **模块**：仅前端。可复用 `ui/overlay.tsx` 或轻量 popover（非全屏弹层，按 AGENTS.md 锚定式下拉规范补齐 Esc 关闭与进出动画）。
6. **协议变化**：无（content 已在 SourceRef 中）。
7. **风险**：移动端 hover 退化为点击即跳 SourceReader（现状），不回退体验。
8. **验收**：桌面 hover 显示引文；键盘 focus 可达；移动端行为不劣于现状。
9. **成本**：0.5-1 天；不确定性低。

### P1-2 文档就绪后的 Source Guide（摘要 + 建议问题）

1. **痛点**：解析完成瞬间是"空屋"，用户不知道能问什么、这份资料讲什么。
2. **证据**：F13/F16（上传即有 Source Guide + 建议问题 + 起步 artifact）。
3. **位置**：前端 `WorkspaceDocumentView.tsx`（docStatus 翻转 COMPLETED 的时刻）；后端已有 `AiOutlineGenerator`/`DocumentOutlineService`（大纲能力）与 `AiRagService`（可生成建议问题）。
4. **交互**：文档 COMPLETED 后，工作区顶部展示"来源速览卡"：一句话摘要 + 3-4 个建议问题 chips，点击 chip 直接以该问题发起聊天（复用 contextHint）。
5. **模块**：后端新增一个轻量端点（或扩展现有大纲端点）产出 `{summary, suggestedQuestions[]}`；前端 ProcessingStatusCard → SourceGuideCard 切换。
6. **协议变化**：新增一个 GET 端点（或在大纲响应中扩展字段）；需在 `RateLimitFilter.AI_ENDPOINTS` 登记配额归类（AGENTS.md 硬性要求）。
7. **风险**：生成耗时（需异步或复用已生成的大纲）；缓存策略（同文档幂等）。
8. **验收**：新上传文档就绪后 10 秒内可见速览卡；点击建议问题直接出带引用的回答；失败有重试不阻塞主流程。
9. **成本**：2-3 天；中不确定性（异步生成与幂等需设计）。

### P1-3 学科聊天的来源子集选择

1. **痛点**：学科下 20 份资料全部作为检索域时，回答容易偏泛、引用来自意料之外的文档。
2. **证据**：F14（NotebookLM 来源勾选）；官方指南"混入无关材料会稀释回答"。
3. **位置**：后端 `TutorChatController.java:126-137`（subjectDocUuids 全量）；前端 `ChatRoom.tsx` / `TutorTopBar.tsx`。
4. **交互**：聊天输入区新增"来源范围"选择器（全部/单文档/多选），勾选结果随请求发送。
5. **模块**：`ChatStreamRequest` 增加可选 `documentIds` 列表（服务端校验归属后替代 subjectDocUuids）；前端选择器 UI。
6. **协议变化**：请求体新增可选字段——向后兼容。
7. **风险**：低；需确认 `buildDocumentFilter`（`AiRagService.java:847-851`）已支持列表过滤（已支持 `IsIn`）。
8. **验收**：勾选 2 份文档提问，"参考来源"仅出自这 2 份；不勾选时行为与现状完全一致。
9. **成本**：1-2 天；低不确定性。

### P1-4 思维导图节点追问

1. **痛点**：导图看到某分支想深入，只能回到聊天重新描述"第三章那个部分"。
2. **证据**：F9（点击节点在聊天中就节点话题追问）。
3. **位置**：`frontend/src/components/MindMapViewer.tsx`（markmap）、聊天 `contextHint` 机制已支持活动上下文注入（`AiRagService.buildMessagesWithMemory:792-795` 有现成的 stepContext 设计）。
4. **交互**：点击 markmap 节点 → 将节点路径文本作为 contextHint 发起聊天："针对〈节点路径〉展开讲解"。
5. **模块**：仅前端（markmap 节点点击事件 + 跳转到聊天 Tab）。
6. **协议变化**：无（复用 contextHint）。
7. **风险**：markmap 节点点击事件可用性需验证（若不可行，退化为节点右键复制文本）。
8. **验收**：点击任意节点，聊天面板出现携带该节点上下文的提问并流式回答。
9. **成本**：1 天 + markmap 事件可行性验证；中不确定性。

### P1-5 聊天回答保存为笔记（先验证后立项）

1. **痛点**：好回答散落在会话里，无法进入学习沉淀链。
2. **证据**：F15（NotebookLM 回答→笔记→继续构建）。
3. **位置**：待验证 `ConversationService`/`FlowNoteService` 与聊天前端的打通现状（本次调研未核实，**待验证**，不编造现状）。
4. **交互**：消息操作区"存为笔记"→ 写入 FlowNote/StudyNote，跳转编辑。
5-9. **视验证结果定**；若已有等价能力则降级为入口优化。

### P2（摘要）

- **P2-1 拒答状态结构化**：SSE error 帧区分 `not_in_sources / retrieval_failed / safety`，前端差异化文案与出口（当前统一一条提示）。
- **P2-2 闪卡 explain 引用回溯**：对齐 F11，把来源 chunk 引用接入闪卡解析。
- **P2-3 学习包公开链接**：匿名可查看+提问的分享链接（对齐 F10；涉及计费与安全模型，需单独评审）。

---

## 9. 推荐的第一批实施任务

| 序 | 任务 | 为什么先进 |
|---|---|---|
| 1 | **P0-1 行内引用 + 文档标题** | 唯一 P0；点亮已有前端能力，改动集中；是后续所有引用类改进的地基 |
| 2 | **P1-1 引用悬停预览** | 与任务 1 同主题同文件，合并交付；零协议变化 |
| 3 | **P1-3 来源子集选择** | 协议变化最小（一个可选字段），直接提升多资料问答质量 |
| 4 | **P1-5 验证项** | 半天验证"回答存笔记"现状，决定第 4 项立项与否 |

建议合并为一个主题迭代："**可信的、可回溯的多资料问答**"。预计 4-6 天（含回归）。

## 10. 第一批任务验收标准汇总

- 多文档提问：回答含行内可点击引用；悬停见文档名+原文；点击进 SourceReader 定位正确 chunk。
- 引用数量一致性：行内 chips ⊆ "参考来源(N)" 列表；降级检索时徽章不因占位分虚高（回归 `overallConfidence`）。
- 来源子集：勾选后回答仅引用所选文档；默认行为与现网完全一致（请求不传新字段时零差异）。
- 回归清单：`mvn test`、`npm test`、`npm run lint`、`npx tsc --noEmit` 全绿；流式聊天手动回归（含取消、120s 超时、切会话恢复）。

## 11. 未能验证的问题及原因

| 未验证项 | 原因 | 替代调查方法 |
|---|---|---|
| NotebookLM 笔记本内部 UI 的第一手交互（引用 tooltip 样式、来源面板细节、Studio 操作） | 本地区域被 `location=unsupported` 重定向（F4）；匿名查看受地区访问控制限制，不做绕过 | 在受支持地区/网络环境下人工使用（如你个人有可用 Google 账号，可补做一轮人工截图比对）；或参考 YouTube 官方演示视频的逐帧描述 |
| NotebookLM 内部检索架构（切分/排序/重排） | 无公开技术资料（U1），SaaS 无源码可查 | 不可验证；借鉴其**行为**而非实现 |
| 引用→PDF 页码定位机制 | 同上 | 观察式：若能进入 UI，上传带页码 PDF 验证 |
| EduMerge"聊天回答存为笔记"现状 | 本次调研未覆盖 FlowNote 与聊天的链路 | 半天代码核实（已列入第一批任务 4） |
| EduMerge 闪卡 explain 是否已带引用 | 前端代理报告未覆盖此细节 | 按上文位置核实 |
| NotebookLM 各付费档精确配额差异 | 官方 plans 页区域差异，第三方数字互有出入（F8 标 C 级） | 以用户实际登录后的 Usage 面板为准 |

---

## 附录：主要引用来源

- 官方帮助：Chat with your notebook（support.google.com/gemininotebook/answer/16164461）、Mind Maps（answer/16212283）
- 官方博客：public notebooks（2025-06-03）、student features：flashcards/quizzes/reports/Learning Guide（2025-09-08）
- 产品页：notebook.google（匿名观察）、notebook.google/plans
- 第三方（C 级，多来源收敛）：nexploreinfo《How to Use NotebookLM 2026》、Stanford KB00020817、Learn Prompting、Monsha、NotebookBloom
- EduMerge 代码：全部结论附 `file:line`，见 §4/§5；前端调研由 Explore 代理完成（关键结论已由主会话抽查核实：置信度徽章、ChatStreamRequest、SOCRATIC 入口、CitationSources）
