# EduMerge 全站 UI/UX 审计报告

**日期:** 2026-10-21
**方法:** 源码摸底（19 路由/≈100 组件全量）+ 本地全栈实测（前端 dev 3000 + 后端 8085 + Redis/RabbitMQ/Milvus/MySQL）+ Playwright 基线截图 54 张（1440 明暗 / 375 / 768）+ 交互链路实测截图 ≈30 张（上传→大纲→笔记→闪卡→测验→导师对话）+ 对照 DESIGN.md v2 / DESIGN-ADMIN v2 / 2026-07-27 审计遗留
**存档:** 截图 `screenshots/`（基线）、`phase1/`（交互）；本报告 `design-audit-2026-10-21.md`

---

## 总体判断

设计体系的 **token 层健康**（globals.css 单一真相源、oklch 全覆盖、a11y 基础真实落地），**生成态反馈优秀**（品牌加载动效+阶段叙事+取消入口是全站最一致的体验），但存在三类系统性问题：

1. **承诺与现实脱节**：付费页宣传无入口的功能（F2-001）、首登强制引导与移动端破损（F2-002/004）、「系统正常」与真实故障并存（F2-007）
2. **一致性收敛未完成**：7 月审计提出的三态反馈/弹层/Markdown/语义色收敛只做了一半，新组件继续以旧习语生长（F2-006/009/010/012/013）
3. **规范-代码-文档三向漂移**：DESIGN.md 与 globals.css 互不一致、CLAUDE.md/USER_GUIDE 大面积滞后（F2-005/022）

**发现统计：HIGH 3 / MEDIUM 12 / LOW 7**

---

## HIGH

### F2-001 — /pricing 宣传「演示文稿（多页幻灯片）」PRO 能力，但前端无任何入口
**证据:** `pricing/page.tsx:57-59` HEAVY_FEATURES 并列 lecture+slides；截图 `1440-light-pricing.png`（PRO 卡绿色勾选「演示文稿」）；`migration_026` 套餐 entitlements_json `slides:true`；git `f530df2`（2026-08-08）显式删除 page.tsx 全部 Slide 导入/状态/功能开关、替换为 Lecture 三件套 → slides 系**有意取代**后的遗留
**影响:** 用户为 PRO 付费后无法使用该宣传能力 = 付费承诺落空（商业合规风险）；后端 SlideController 与配额逻辑仍在空转
**修复:** 二选一：A) 从 HEAVY_FEATURES 与 entitlements_json 移除 slides（≈0.5h，推荐先做）；B) 参照 lecture 接线方式重接 Slide 入口到大纲工具栏（≈1d）
**关联:** F2-003

### F2-002 — 375px OnboardingTour 布局破损
**证据:** `375-light-root.png`：第 6 个步骤图标被 × 关闭钮遮挡、图标标签折行（「文档大/纲」）、「上一步」文字竖排、「下一步」按钮裁切出右屏缘
**影响:** 移动端首登第一印象即破损界面；且该遮罩为强制（F2-004）
**修复:** 移动端 tour 改竖排步骤列表/可滑卡片，CTA 固定安全区内，× 独立行；补 375 截图回归（≈0.5d）

### F2-003 — slide/ 组件集整体孤儿化（死代码）
**证据:** SlideGeneratePanel/SlideViewModal/SlideListModal/SlidePageFrame 全库无引用方（grep+codegraph 爆破半径确认）；`DocumentOutlineView.tsx:50` SLIDE 徽标映射无生成入口
**影响:** 维护成本 + 误导后续开发；与 F2-001 同决策
**修复:** 随 F2-001 决策删除或重接（≈0.5d）

---

## MEDIUM

### F2-004 — 首登强制全屏 5 步引导遮罩（7 月 F007 遗留）
**证据:** 新 context 登录 `/` 即弹全屏 overlay（`_check-root.png`、v2/v3 root 首拍）；7 月修复仅延迟 2s+可跳过
**修复:** 默认不自动弹；改为首次上传完成后非阻塞卡片 + 帮助菜单「查看引导」入口（≈0.5d）

### F2-005 — 正文 16px 迁移未完成 + 10px 低于 ADMIN 底线（7 月 F032 遗留）
**证据:** `text-sm` 361 处 vs `text-base` 43 处；`text-[10px]` 52 处（StatsDashboard、admin 导航分组）< DESIGN-ADMIN v2 的 11px 底线
**修复:** 先裁决（信息密集区是否豁免 16px），再分批迁移 + grep 门禁入 CI（≈1d+裁决）

### F2-006 — 错误呈现三套习语 + traceId 原文外露 + /admin/system 吞错误
**证据:** workspace 红色横幅「会话列表加载失败…」+重试 / dashboard StateBlock 错误块 / admin 粉红横幅「系统异常…（错误编号：b76f6c81…）」三种并存；`admin/system/page.tsx` 各请求 `.catch(()=>null)` 无 error UI
**影响:** 用户无法建立稳定失败心智；错误编号裸展示不友好；admin 监控页自身故障不可见（讽刺）
**修复:** 收敛 StateBlock error variant；traceId 改「复制错误编号」按钮；admin/system 补错误态（≈1d）

### F2-007 — admin Topbar 硬编码「系统正常」绿点 + 服务卡端口陈旧（F017 遗留）
**证据:** `1440-light-admin-users.png`(v2)：内容区 500 横幅与 Topbar 绿点「系统正常」同屏；`1440-light-admin-system.png`：Redis 卡「端口 26739」与任何真实环境不符；「预期配置」标注已加但 Topbar 点与数值未处理
**修复:** Topbar 点接 /health 聚合或移除；端口值读配置（≈0.5d）

### F2-008 — 上传完成后不自动切换到新文档
**证据:** Phase 1：上传 test-doc 后选定文档停留旧文档，「全选→生成笔记」作用于旧文档（`p1-04` 选定行=旧文档）；新会话默认选最新文档 → 行为不一致
**影响:** 用户对旧文档误生成内容（审计脚本与真实用户同踩）
**修复:** 处理 COMPLETED 时自动选中新文档+高亮，或 toast 带「查看」动作（≈0.5d）

### F2-009 — 弹层双轨：14 处手写 fixed inset-0 vs ui/overlay 原语
**证据:** AGENTS.md 明令禁止手写；典型对子 `lecture/LectureListModal.tsx:113`(Overlay) vs `slide/SlideListModal.tsx:92`(手写)；`ui/export-bottom-sheet.tsx` 身在 ui/ 却手写（无焦点陷阱/Esc/滚动锁）
**修复:** 迁移清单分批（先 export-bottom-sheet、LectureGenerateModal×2；slide 清理再减 3 处）（≈1d）

### F2-010 — Markdown 渲染 3 套配置，MessageBubble 同文件双份且无 sanitize
**证据:** `chat/MessageBubble.tsx:219-239 与 323-371`（rehypeHighlight、无 sanitize、zinc 代码皮肤）vs `MathMarkdown`（无高亮、有 sanitize 选项）vs StudyNoteView 自定义；门禁 `markdownPipeline.test.ts` 只锁 katex
**修复:** 统一 MathMarkdown + highlight 选项；门禁扩展到 sanitize/高亮一致性（≈0.5-1d）

### F2-011 — 加载三套习语：44× Loader2 / 手写 pulse / skeleton 仅 2 引用
**证据:** `(main)/loading.tsx` 与 `admin/layout.tsx:68` 手写 animate-pulse；品牌 ThinkingBookLoader 仅 GenerationProgress 使用
**修复:** ui/spinner 共享件 + 路由骨架统一 skeleton（≈0.5d）

### F2-012 — 空态半统一 + 错误渲染成空态
**证据:** StateBlock 11 处 vs StatsDashboard/NotificationBell/MemoryPanel/ErrorBookView/KnowledgeGraphPage/MindMapView/app-sidebar 等 8+ 处手写「暂无」；KnowledgeGraphPage 同一手写块兼作 error/empty
**修复:** 收敛 StateBlock；KG 分离两态（≈1d）

### F2-013 — 语义色两派 + admin 不消费已注册 token
**证据:** 成功色 learning-path lime vs chat/DrillPart emerald；`admin/StatusBadge.tsx`、`admin/StatCard.tsx` 用 Tailwind 原色 emerald/amber/red，而 globals.css 已注册 `--color-accent-positive/negative`
**修复:** 裁决单一成功色后全应用替换；admin 组件切 token（≈0.5d）

### F2-014 — 类目色板三份硬编码互不一致
**证据:** `app-sidebar.tsx:97-119` 文件夹 10 色 hex + 文件类型色同文件双实现（:516-522 Tailwind 类）；subjects 列表 6 色 vs 详情 10 色
**修复:** 注册 token 或统一映射 accent-* 系；文件类型色单实现（≈0.5d）

### F2-015 — 绕过原语：200 处原生 button / 6 处原生 select（无 ui/select）
**证据:** Agent 引用计数；原生 select：FlowNoteView/KnowledgeGraphPage/ModelSettingsDialog/StudyPlanPanel×2/admin billing
**修复:** 新建 ui/select（base-ui）迁移 6 处；原生 button 按缺 disabled/focus-visible 者优先收敛（≈1-2d）

### F2-016 — 对话体验：RAG 空检索回复无引导；首 token >20s 仅骨架
**证据:** `p1-07`「在该材料中未找到相关内容。」单行+保存为笔记；`p1-28` 20s 仍「AI 正在思考…」骨架
**修复:** 空检索回复模板（换问法/确认文档处理状态/切换文档三建议）；流式阶段叙事（检索→组织→书写）（≈0.5d）

---

## LOW

- **F2-017** `/tutor` 空态文案「先准备好学习材料」对已有文档用户事实错误；侧栏「套餐与额度」=营销页 /pricing 复用为应用内入口，上下文切换生硬（NavRail.tsx:54）
- **F2-018** 学科详情 9 Tab 行 1440 已密集，≤768 未验证；需移动 Tab 策略+回归截图
- **F2-019** `/tutor` 全屏 1440 空间利用低（会话列表折顶行、左侧全空）
- **F2-020** 遗留乱码标题（旧中文版 Windows 控制台写入）污染侧栏/横幅/页头/admin 表（`????????`）；需数据清理脚本+写入侧编码护栏
- **F2-021** 测验生成 >150s 仅 4 点+叙事；加预计耗时/阶段条（模型层提速另议）
- **F2-022** 文档漂移：`--muted`==`--secondary`（DESIGN.md:36 声称已区分）、radius 阶梯 6/8/10/14/18≠文档 8/12/16、CLAUDE.md 仍写 ChatDrawer、USER_GUIDE 缺导师/模考/计费章节
- **F2-023** e2e 仅 chromium 桌面单 project；FINDING-001~007 触控修复与 F2-002 均无移动回归护栏

---

## 合规项（做对的事，保留）

| 项 | 证据 |
|---|---|
| 生成态反馈全站一致 | ThinkingBookLoader 品牌动效+阶段叙事（「正在提取文档结构…」/「正在校验难度与答案…」）+进度点+「取消生成」（p1-04/24/26） |
| 大纲浮动批量工具栏 | 「N 章已选 + 笔记/导图/卡片/测验/讲解」（p1-03） |
| 引用溯源体验 | SourceReader 赤陶描边高亮+「引用段落 #n」+面包屑（1440-light-source） |
| 空态引导文案 | hub「广场还没有资料。可以去『AI 生成』…或分享自己的文档」（1440-light-hub） |
| 到期复习连续性 | 「复习《X》的 5 张到期闪卡 → 去复习」横幅跨步骤常驻；步骤 4 工具栏「到期复习 (5)」 |
| 暗色模式一致性 | 1440-dark 全页无对比度崩坏（root/dashboard/admin 抽查） |
| 确认交互零 window.confirm | useConfirmDialog 23 文件引用 |
| a11y 基础 | reduced-motion/高对比/skip-link/:focus-visible 全局落地（globals.css） |
| admin 数据密度 | 4 列 StatCard+tabular-nums 符合 DESIGN-ADMIN |
| 公式管线端到端 | 闪卡答案与测验题干/选项内 KaTeX 行内渲染正确（p1-42/44） |
| 闪卡自评交互 | 翻转后 4 色自评钮（忘了红/模糊琥珀/记住绿/秒答青）+「快捷键 1-4」提示+进度 1/5+加星（p1-42） |
| 答题屏 affordance | 未选择时「提交答案」禁用态；题号/计时/题型与考点 chip；扩展态学习路径逐步完成勾（p1-44） |

---

## 覆盖率

- **路由**：19/19 源码确认；基线截图 54 张（1440×明暗×17 页 + 375×10 + 768×5 + 深链 2）
- **交互实测**：上传→处理→大纲→全选→笔记生成/完成、闪卡生成/预览卡/翻转/自评、测验生成/模式 Tab/答题屏/选项/提交、导师 overlay+流式、配额入口、学科详情/SourceReader 深链（phase1/ p1-01…p1-45）
- **未实测（留待后续）**：学科 9 Tab 各自内容、hub AI 生成/审核流、模考/作文/讲解生成（AI 成本考量）、知识图谱生成、移动端抽屉/TabBar 交互、暗色移动端全页、错题本/变式重练屏
- **环境注记**：本地 schema 曾落后代码（migration 跳号）已补跑 001-027；旧文档 Milvus 向量失效（检索全空）——对话类验证须用新上传文档；tong 本地角色已按 CLAUDE.md 设为 ADMIN（回滚：`UPDATE users SET role='USER' WHERE username='tong'`）

---

## 修复路线（建议，待确认优先级后执行）

| 批次 | 内容 | 估时 |
|---|---|---|
| **0 Quick wins** | F2-001A 移除 slides 宣传、F2-002 移动 tour、F2-007 Topbar/端口、F2-008 自动切换、F2-016 空检索文案、F2-017 文案 | ≈1d |
| **1 一致性收敛** | F2-006 错误三态、F2-009 弹层、F2-010 Markdown、F2-011 加载、F2-012 空态、F2-013 语义色、F2-014 色板 | ≈3d |
| **2 原语与规范** | F2-015 ui/select+迁移、F2-005 字号裁决+迁移、F2-022 文档同步、F2-020 数据清理 | ≈2d |
| **3 打磨与回归** | F2-004 引导策略、F2-003 死代码清理、F2-018/019/021、F2-023 移动 e2e | ≈2d |

*审计完成于 2026-10-21。所有发现附源码路径或截图证据；「初步怀疑」项均已标注验证状态。*

---

## 裁决与修复执行记录（2026-10-22）

**用户裁决**：① F2-001 走 **B（重接 slides 入口）**；② F2-005 走 **规范豁免信息密集区**（不做 16px 大迁移）。

### 批次 0 + 裁决落地（已完成；前端 tsc --noEmit 与 eslint --max-warnings=0 通过，后端 mvn compile 通过）
- **F2-001 B 重接 slides**：新增 `workspace/WorkspaceSlideModals.tsx`（dynamic 三件套，镜像 WorkspaceLectureModals）；`page.tsx` 增 slideGenerateOpen/slideViewId/slideListOpen/slidesEnabled 状态 + `/slides/feature` 开关 effect + handleOutlineGenerate slides 分支（携带章节上下文/切块范围）；`DocumentOutlineView` 的 OutlineGenerateType 扩 `slides`、底部浮动工具栏与章节快速菜单加「演示」入口（MonitorPlay 图标、teal hover）、OutlineNode 递归透传 slidesEnabled；`WorkspaceDocumentView` 头部加「我的演示文稿」列表按钮；`lib/slideGenerate.ts` 增 `getSlidesFeature()`。**商业安全已核验**：RateLimitFilter 对 `/slides/stream` 与 retry 挂 SLIDE_GEN(30) 权重，PlanSnapshot `hasFeature("slides")` 闸门 → FREE 触发 40201 全局付费墙。入口显隐仍受后端 `app.slides.enabled`（默认 false）控制——**上线需运维置 `APP_SLIDES_ENABLED=true`**
- **F2-005 规范豁免**：DESIGN.md v2.1 增「Body (dense) 14px」层级与豁免规则（长篇阅读文本判据：连续阅读 >30s；Micro 下限 11px 全应用、禁 10px）+ changelog；代码侧 25 文件 `text-[10px]`→`text-[11px]` 清零
- **F2-002 移动 tour**：FlowDiagram/PathIllustration 移动端换行、连接线 `hidden md:block`、标签 nowrap；步骤圆点 `hidden sm:flex`（44px 圆点挤爆 375 底栏的根因；箭头+跳过足够导航）
- **F2-007**：admin Topbar 绿点改真实 `/health/ping` 探针（60s 轮询；三态文案 后端正常/后端连接失败/检测中；色用 `bg-accent-positive` token）；顺带清 F015 遗留：sidebar hex 底色→`bg-background`；system 页 Redis 标注「宿主端口 26739」（生产 compose 实证，属预期配置非笔误）
- **F2-008**：上传完成自动切新文档；**保留** useUploadState「不打断当前任务」原则——旧文档有生成任务进行中时不抢占，改 toast 提示；`useSessionState.loadSessions` 改返回新列表、`useUploadState` 入参类型放宽为 `Promise<unknown>`
- **F2-016**：`AiRagService` 空检索回退扩写为三条行动引导（换问法 / 确认文档处理完成 / 切换文档）
- **F2-017**：ChatRoom 空态改「先选定一份学习材料」+ 覆盖「有文档未选中」与「无文档」双事实的副文案

### 待执行
批次 1 剩余：F2-009 弹层迁移、F2-012 其余手写空态收敛（KG 已完成）→ 批次 2 → 批次 3。

### 批次 2+3 完成（2026-10-22，commit 9751464 / 036bf09）
- **F2-015**：新增 `ui/select.tsx`（原生 select + ui/input 同级交互态保证），6 处裸 select 全部迁移
- **F2-022**：CLAUDE.md（ChatDrawer→TutorPanels/TutorWorkspace、补 12 类新组件/页面）、USER_GUIDE.md（导师/讲解演示/模考作文/学科广场/套餐额度 5 章）、DESIGN.md（圆角表对齐实际 6/8/10/14/18、scope 隔离更正、--muted 代码值对齐文档意图）
- **F2-020**：本地 dev 库乱码标题按切片内容重建（根因旧控制台伪影；生产写入已 UTF-8 护栏）
- **F2-004**：引导改为「首次上传完成」触发 + 快捷键面板手动入口（不再登录即全屏遮罩）
- **F2-018**：学科 Tab 补激活项 scrollIntoView + 移动 44px 触控
- **F2-021**：GenerationProgress 增 `etaHint` 槽，测验/闪卡展示预计耗时+后台继续提示
- **F2-023**：新增移动 e2e（390×844）：引导卡视口内+无图标遮挡回归、TabBar 四入口+无遮罩回归；Playwright 8/8 全过
- **F2-019（/tutor 全屏空间利用）**：LOW，本轮**文档化延后**（改动涉及全屏布局重排，收益低，建议随下次导师工作台迭代处理）
- **验证总账**：tsc clean；eslint --max-warnings=0；vitest 31 文件 188 测试；Playwright 8/8（含新增移动 2 用例）；mvn compile 通过

### 交付状态
- 分支 `fix/uiux-audit-batch-0-1`：`e6eb131`（批次 0+1）→ `9751464`（批次 2）→ `036bf09`（批次 3）
- 上线前待办：① 合并/推送决策（推送 main 触发 CI/CD 部署）；② 生产启用演示文稿需运维置 `APP_SLIDES_ENABLED=true`；③ 建议合并后补一轮 375/1440 明暗截图抽查（视觉回归）

### 批次 1 进度（2026-10-22，tsc + vitest 188 测试全过）
- **F2-006**：`splitApiError`（lib/api.ts）+ StateBlock 增 `traceId` 复制槽与 `children` CTA 槽；admin 仪表盘错误改 StateBlock；`/admin/system` 主数据全空时可见错误态+重试（不再静默吞）；后端「错误编号」安全边界经核验为刻意设计（GlobalExceptionHandler 注释+测试断言），保留不动
- **F2-010**：MathMarkdown 增 `highlight` 选项（插件序 sanitize→highlight→katex）；MessageBubble 两处独立 ReactMarkdown 配置全部替换为 MathMarkdown sanitize+highlight（引用渲染 components 保留）；门禁测试升级为「直接 ReactMarkdown 仅允许存在于 MathMarkdown 内」+ MathMarkdown 必含 sanitize/highlight
- **F2-011**：新增 `ui/spinner.tsx`；`(main)/loading.tsx` 全切 Skeleton 原语；admin layout 加载态改 Spinner
- **F2-012（部分）**：KnowledgeGraphPage 错误/空分离改 StateBlock（error=destructive 语义+重试 / empty=生成 CTA 经 children 槽）
- **F2-013**：**裁决=统一 emerald（改规范）**。DESIGN.md v2.2：Success/Done 与完成步改 emerald-500、lime 降级为高亮保留色+changelog；代码 20 文件 lime→emerald 机械统一；admin StatusBadge/StatCard 改消费 accent-positive/warning/negative token
- **F2-014**：新增 `lib/categoryColors.ts` 单一真相源（FOLDER_COLORS 10 / SUBJECT_COLORS 10 / FILE_TYPE_COLORS hex 单实现 + fileTypeColor()）；app-sidebar 删除双实现改 hex 单源；subjects 列表 6 色与详情 10 色统一为共享 10 色
- **F2-009（5/14 处）**：`ui/export-bottom-sheet`、`slide/SlideListModal`、`slide/SlideGeneratePanel`（生成面板+SlideViewModal）迁移到 ui/overlay（焦点陷阱/Esc/滚动锁/焦点还原免费获得；生成面板 closeOnBackdrop=false 防误触取消）；剩余 9 处（LectureGenerateModal×2 等）留待下轮
- **验证**：tsc --noEmit  clean；vitest 31 文件 188 测试全过（串行）；门禁测试升级后 4/4
- **F2-009 完成（重分类后）**：对话框级双轨实为 6 个对话框（export-sheet/SlideList/SlideGenerate/SlideView/LectureGenerate/LectureView），**已全部迁移 ui/overlay**；其余 `fixed inset-0` 经重分类为合法用法（dropdown click-outside 层×3、移动侧栏/面板 backdrop×3、全屏模考/landing 菜单/tour 遮罩等整屏形态、alert-dialog/sheet 原语自身），不再视为违规
- **F2-012 完成（含例外声明）**：ErrorBookView/MindMapView 图标块空态收敛 StateBlock（icon+children CTA）；NotificationBell 空态收敛 StateBlock compact；**例外保留**：DocumentOutlineView 琥珀书插画空态（有意品牌化差异）、表格/下拉内单行「暂无」文本（受限容器不复制图标语言）——两者记为文档化例外
- **批次 1 收官验证**：tsc clean；vitest 31 文件 188 测试全过
视觉回归验证待服务重启后补拍 375 tour / admin topbar / 大纲工具栏 slides 入口三组截图。
