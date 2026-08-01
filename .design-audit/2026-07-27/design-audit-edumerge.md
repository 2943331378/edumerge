# EduMerge 设计审查报告

**日期:** 2026-07-27
**分支:** feat/exam-mode-phase1
**方法:** 实时浏览器审计 (Landing + Login + 主工作区) + 3 路源码分析 (globals.css, 所有 page.tsx, 所有 component)
**审查范围:** 9 个页面 / 组件文件 + 设计规范对照

---

## 总体评分

### 综合设计评分: B+ (83/100)

| 类别 | 评分 | 权重 | 问题数 |
|------|------|------|--------|
| 色彩体系 | B+ (85) | 15% | 5 |
| 字体排版 | B+ (85) | 15% | 4 |
| 间距布局 | B (80) | 15% | 3 |
| 交互状态 | B (78) | 10% | 4 |
| 视觉层级 | B (80) | 10% | 3 |
| 动效合规 | B- (75) | 10% | 3 |
| 响应式 | B+ (85) | 10% | 2 |
| 内容质量 | A- (90) | 5% | 1 |
| 性能 | A (95) | 5% | 0 |
| 设计规范合规 | B (80) | 5% | 7 |

### AI Slop 评分: A- (90/100)
10 项 AI Slop 模式中触发 1 项 (Icons in colored circles, OnboardingTour)。Landing hero 的转换管线视觉为原创设计。

---

## 发现汇总: 31 项

| 严重度 | 数量 | 说明 |
|--------|------|------|
| **HIGH** | 12 | 违反 DESIGN.md 核心规范，用户可感知的错误/不一致 |
| **MEDIUM** | 12 | 设计债务，非关键但累积影响体验 |
| **POLISH** | 7 | 打磨项，投入/产出比高 |

---

## HIGH 发现 (12 项)

### F001 — 状态色全应用不一致: Emerald vs Lime-500
**文件:** `page.tsx:142,160,168,178,896` · `app-sidebar.tsx:625` · `learning-path.tsx:98-99,168-169,213,229`
**影响:** 用户看到完成/成功状态在不同区域显示不同颜色（侧边栏 emerald-400、处理卡片 emerald-500/600、学习路径 lime-600），破坏设计系统的单一真相源。
**规范:** DESIGN.md:81 — "Success / Done | lime-500 | None"
**修复:** 全应用替换 emerald → lime-500 (light) / lime-400 (dark)。涉及 ~15 行。

### F002 — Processing 状态色不一致: Amber vs Blue-400
**文件:** `page.tsx:898-901`
**影响:** 文档处理中和上传中的状态点使用 `amber-400`，但规范要求 `blue-400`。同一文档在侧边栏显示蓝色处理中，在大纲视图中显示琥珀色。
**规范:** DESIGN.md:84 — "Info / Processing | blue-400 | animate-pulse"
**修复:** `bg-amber-400` → `bg-blue-400`

### F003 — 侧边栏玻璃拟态违反规范
**文件:** `app-sidebar.tsx:865`
**影响:** 使用 `bg-white/70 dark:bg-slate-900/80 backdrop-blur-xl`，三处偏离规范。硬编码白色破坏暖纸色调，slate-900 不属于暖色系，xl 模糊过重影响性能。
**规范:** DESIGN.md:160-162 — `bg-card/80 dark:bg-card/80 backdrop-blur-md border border-border/50`
**修复:** 替换为 `bg-card/80 dark:bg-card/80 backdrop-blur-md`。1 行改动。

### F004 — 侧边栏折叠按钮违反阴影和缩放规范
**文件:** `app-sidebar.tsx:889-890`
**影响:** 使用 `shadow-lg hover:shadow-xl`（三层阴影，规范只允许两层）+ `hover:scale-110`（明令禁止）。
**规范:** DESIGN.md:146-147 (仅允许 shadow-sm + shadow-lg), DESIGN.md:196 (禁止 scale-110)
**修复:** `hover:shadow-xl` → `hover:shadow-lg`, `hover:scale-110` → `hover:scale-[1.03]`

### F005 — 用户面板使用禁用的 shadow-2xl
**文件:** `page.tsx:1271`
**影响:** 用户菜单滑出面板使用 `shadow-2xl`，超过规范的两级阴影系统。
**规范:** DESIGN.md:146 — "仅允许两个阴影层级（禁止随意堆叠 shadow-2xl）"
**修复:** `shadow-2xl` → `shadow-lg`

### F006 — Ask AI 按钮使用禁用的 shadow-xl
**文件:** `page.tsx:1200`
**影响:** 浮动 Ask AI 按钮使用 `shadow-lg hover:shadow-xl` + `hover:scale-105`，均违反规范。
**规范:** DESIGN.md:146 (shadow 限制), DESIGN.md:196 (scale 限制)
**修复:** `shadow-xl` → `shadow-lg`, `scale-105` → `active:scale-[0.98]`

### F007 — OnboardingTour 强制 5 步引导
**文件:** `OnboardingTour.tsx`
**影响:** 首次登录必弹出 5 步引导遮罩。善意值追踪显示此步骤消耗 15 点善意（70→55）。用户意图被打断，探索自由被剥夺。
**原则:** Krug 第三定律 + Goodwill Reservoir
**修复:** 延迟 2 秒显示，或在用户上传第一个文档后才触发。添加 "不再显示" 选项。

### F008 — OnboardingTour AI Slop 模式
**文件:** `OnboardingTour.tsx:41-47`
**影响:** FlowDiagram 中的步骤图标放在彩色圆形容器（`rounded-2xl` + `bg-primary/10` + `ring-1`）中 — 精确匹配 AI Slop 模式 #3 "Icons in colored circles as section decoration"。
**原则:** AI Slop 黑名单 #3
**修复:** 移除圆形背景容器，改为纯图标 + 文字标签水平排列。

### F009 — OnboardingTour 违反动效规范
**文件:** `OnboardingTour.tsx:43`
**影响:** `group-hover:scale-110` — 明令禁止的夸张放大效果。
**规范:** DESIGN.md:196 — "禁止 hover scale-110 夸张放大。图标/色点可保留轻微 1.02-1.05"
**修复:** `scale-110` → `scale-[1.03]`

### F010 — 文档大纲视图操作按钮密度过高
**文件:** `DocumentOutlineView.tsx`
**影响:** 每节显示"编辑标题"和"快速生成"两个按钮。25 章全选时 50+ 个按钮同时可见。用户扫描时每个章节条目有 5 个交互点（checkbox + 折叠 + 编辑标题 + 快速生成 + 章节文本本身）。
**原则:** Krug 第一定律 + 视觉噪音
**修复:** 操作按钮仅在 hover/选中时显示，或收入右键菜单/三点更多菜单。

### F011 — Admin page.tsx 缺少 cn 导入
**文件:** `admin/page.tsx:151`
**影响:** 第 151 行调用 `cn()` 但文件未导入。渲染带用户数据的管理员仪表盘时会抛 `ReferenceError`。
**修复:** 添加 `import { cn } from "@/lib/utils";`

### F012 — Admin users 页面硬编码 hex 颜色
**文件:** `admin/users/page.tsx:161`
**影响:** 活动指示点使用 `style={{ background: ... "#6B6560" }}` 硬编码 hex。暗色模式下该灰色在深色背景上几乎不可见。同页面其他地方使用 Tailwind 类正确响应暗色模式。
**修复:** 改为 `className={cn("bg-primary", "bg-muted-foreground")}` 匹配 `admin/page.tsx:152-153` 的模式。

---

## MEDIUM 发现 (12 项)

### F013 — Admin 语义色使用硬编码 Hex 而非 oklch
**文件:** `globals.css:106-109`
**影响:** 管理端语义色 (`--accent-positive/warning/negative/info`) 使用硬编码 hex，而品牌色系全部使用 oklch。破坏色彩体系一致性。
**修复:** 转换为 oklch 等价值：`--accent-positive: oklch(0.72 0.16 165)`, `--accent-warning: oklch(0.72 0.17 82)` 等。

### F014 — Admin 骨架屏无响应式断点
**文件:** `admin/page.tsx:45-49`
**影响:** 加载骨架使用固定 `grid-cols-4`，移动端渲染 4 列极窄卡片。加载完成后真实网格切换为响应式布局，产生可见的布局跳动。
**修复:** 改为 `grid-cols-1 sm:grid-cols-2 lg:grid-cols-4`

### F015 — Admin 布局侧边栏绕过设计 Token
**文件:** `admin/layout.tsx:66`
**影响:** 侧边栏背景使用硬编码 `bg-[#FAF9F6] dark:bg-[#1E1C19]`，而非 `bg-background`。全局调整 CSS 变量时此组件不会响应。
**修复:** 改为 `bg-background` 或 `bg-card`

### F016 — Admin 仪表盘硬编码假数据
**文件:** `admin/page.tsx:115-116`
**影响:** StatCard 显示 `change={{ value: "向量覆盖率 100%", direction: "neutral" }}` — 不是真实计算指标。管理员会误认为这是实时数据。如果覆盖率低于 100%，这个数字是谎言。
**修复:** 从 `stats?.dataAssetMetrics?.vectorCoverageRate` 计算真实值，或移除此 change 指标。

### F017 — Admin 系统监控服务状态全硬编码
**文件:** `admin/system/page.tsx:42-47`
**影响:** 6 个服务状态卡片（Spring Boot, MySQL, Redis, RabbitMQ, Milvus, 存储）的版本号和详情全部硬编码。服务版本变更后仪表盘显示过期信息。
**修复:** 添加后端 health-check API，或明确标注 "预期配置" 而非呈现为实时读数。

### F018 — Admin 用户搜索框无响应式
**文件:** `admin/users/page.tsx:122-126`
**影响:** 搜索输入框使用固定 `w-80` (320px)，<340px 视口上溢出或裁剪。
**修复:** 改为 `w-full max-w-80`

### F019 — Admin 数据资产卡片值使用非规范字号
**文件:** `admin/system/page.tsx:81-91`
**影响:** 内嵌统计卡片值使用 `text-xl` (20px) — 不在 DESIGN-ADMIN 定义的字体阶梯中（28/16/15/13/12/11px）。
**修复:** 改为 `text-[15px]`（节标题级）或 `text-base`（16px）

### F020 — StatusBadge 圆角不符合规范
**文件:** `StatusBadge.tsx:17`
**影响:** 使用 `rounded` (4px)，规范要求 `rounded-[6px]`。
**规范:** DESIGN-ADMIN.md:128 — "Buttons / nav items / badges | 6px"
**修复:** `rounded` → `rounded-[6px]`

### F021 — Admin 用户详情弹窗圆角不符合规范
**文件:** `admin/users/page.tsx:215-216`
**影响:** 弹窗使用 `rounded-xl` (12px)，规范要求大容器 `rounded-[14px]`。
**规范:** DESIGN-ADMIN.md:131
**修复:** `rounded-xl` → `rounded-[14px]`

### F022 — Landing 页面阶段色硬编码而非使用 CSS Token
**文件:** `landing/page.tsx:70-73,391,402`
**影响:** 阶段相关色使用 `text-amber-600 dark:text-amber-400` 而非注册 `--accent-amber` 为 Tailwind 工具类。调色调整时需要全文搜索替换，且每处需手动维护 dark/light 双值。
**修复:** 在 globals.css 中注册 `--color-accent-amber: var(--accent-amber)` 等，使用 `text-accent-amber` 工具类。

### F023 — TutorWorkspace 移动端未使用 Bottom Sheet
**文件:** `TutorWorkspace.tsx:127-141`
**影响:** 聊天面板在移动端使用右侧滑入（`slide-in-from-right`, `top-0 bottom-0`），而非规范指定的底部半屏（`rounded-t-2xl`, `max-h-[60vh]`）。
**规范:** DESIGN.md:230 — "Bottom sheet: max-h-[60vh], rounded-t-2xl"
**修复:** 添加 `max-md:` 变体切换为底部半屏模式。

### F024 — ProcessingStatusCard 全琥珀主题与规范冲突
**文件:** `page.tsx:94-216`
**影响:** ProcessingStatusCard 使用暖琥珀/橙色调贯穿（背景、边框、图标、阶段指示器、片段计数），但 DESIGN.md 规定 processing = blue-400。同一文档在侧边栏显示蓝色处理状态，在大纲视图中显示琥珀色。
**修复:** 卡片保持暖调作为容器风格，但状态指示器使用 blue-400；或在 DESIGN.md 中为该卡片添加明确例外说明。

---

## POLISH 发现 (7 项)

### F025 — `--font-heading` 映射为 System-UI 而非品牌字体
**文件:** `globals.css:16`
**影响:** `--font-heading: var(--font-geist-sans)` 导致 shadcn heading 组件使用 system-ui 而非 Playfair Display。
**修复:** 或改为品牌字体，或明确标注此为有意设计（UI 标题 vs 内容标题）。

### F026 — 折叠态学习路径指示点不可见
**文件:** `learning-path.tsx:114-115`
**影响:** 空闲步骤点使用 `bg-muted-foreground/15`，规范要求 30-50% 不透明度。15% 在某些显示器上几乎不可见。
**规范:** DESIGN.md:72 — "Idle step | muted-foreground/30-50"
**修复:** `bg-muted-foreground/40`

### F027 — 折叠态学习路径触控区域过小
**文件:** `learning-path.tsx:112-119`
**影响:** 步骤完成指示点 `h-1.5 w-1.5` (6px) 远低于 44px 最小触控标准。
**规范:** DESIGN.md:168 — "最小触控区：44px × 44px"
**修复:** `h-2 w-2` 或增大父容器可点击区域。

### F028 — Admin 服务状态辉光使用非规范阴影
**文件:** `admin/system/page.tsx:62`
**影响:** 使用 `shadow-[0_0_6px_rgba(16,185,129,0.3)]`，与规范 `shadow-[0_0_10px_-3px] shadow-primary/25` 不同。
**修复:** 统一为规范模式或创建文档化的管理端例外。

### F029 — StatCard 标签多余的 letter-spacing
**文件:** `StatCard.tsx:16`
**影响:** 标签使用 `tracking-wide` (0.025em)，规范未定义。中文字符显示效果差。
**修复:** 移除 `tracking-wide`。

### F030 — Landing 页面 H2 字号不一致
**文件:** `landing/page.tsx`
**影响:** H2 "三步学好一份材料" 24px vs H2 "让 AI 帮你真正学会" 30px。同一页面同一层级字号不统一。
**修复:** 统一为 30px 或按设计层级定义明确的 H2 规范。

### F031 — 欢迎页 Pipeline 粒子动画无 reduced-motion 保护
**文件:** `globals.css:313-328`
**影响:** `prefers-reduced-motion` 媒体查询禁用了 `.animate-tab-glow`、`.animate-pipeline-particle` 等类，但仅覆盖 CSS 类 — 如果 `landing/page.tsx` 中有内联 animation 样式则无法被媒体查询覆盖。
**修复:** 验证 landing 页所有动画均通过 CSS 类应用，确保媒体查询覆盖全面。

---

## 合规项 (值得保留的做对的事)

| 项目 | 位置 | 说明 |
|------|------|------|
| ✅ CSS 变量体系 | `globals.css` | 品牌色、语义色、暗色模式全部通过 oklch 变量管理 |
| ✅ prefers-reduced-motion | `globals.css:313-328` | 正确实现，覆盖动画 + 过渡 + 滚动 |
| ✅ :focus-visible | `globals.css:299-302` | 2px outline + offset，使用 primary 色 |
| ✅ skip-to-content | `globals.css:304-310` | 键盘可直达主内容 |
| ✅ prefers-contrast | `globals.css:331-344` | 高对比度模式下增强边框和文字 |
| ✅ StatCard 组件 | `StatCard.tsx` | 完全对齐 DESIGN-ADMIN: 28px + 12px + tabular-nums + rounded-[10px] |
| ✅ Landing 品牌字体 | `landing/page.tsx:193` | H1 正确使用 font-brand-heading |
| ✅ 三阶段色 | `landing/page.tsx:201` | 读懂(primary) · 记住(amber) · 沉淀(teal) 语义正确 |
| ✅ 转换管线动画 | `landing/page.tsx` | 原创设计，非 AI 模板 |

---

## Quick Wins (投入/产出比最高，每个 <15 分钟)

1. **F003** — `app-sidebar.tsx:865`: 玻璃拟态一行修复 (bg-white/70 → bg-card/80)
2. **F004** — `app-sidebar.tsx:889-890`: 折叠按钮 shadow + scale (2 行)
3. **F005** — `page.tsx:1271`: shadow-2xl → shadow-lg (1 行)
4. **F006** — `page.tsx:1200`: shadow-xl + scale-105 (2 行)
5. **F008+F009** — `OnboardingTour.tsx:41-47`: scale-110 + AI slop (3 行)
6. **F020** — `StatusBadge.tsx:17`: rounded → rounded-[6px] (1 行)
7. **F026** — `learning-path.tsx:114-115`: 不透明度 15% → 40% (1 行)
8. **F011** — `admin/page.tsx`: 添加 cn 导入 (1 行)

**小计: 8 项 / ~12 行改动 / 覆盖 5 个文件**

---

## 修复路线建议

**第一阶段 (1-2 小时): Quick Wins × 8** — 投入最小，立即改善视觉合规性

**第二阶段 (2-3 小时): HIGH 色彩一致性** — F001 (lime-500 统一) + F002 (blue-400 统一) + F013 (oklch 转换)
影响最大：消除全应用色彩割裂，每个完成/处理/错误状态显示一致的颜色。

**第三阶段 (3-4 小时): MEDIUM 管理端修复** — F012, F014-F019, F021
管理员端虽有独立设计规范，但多处绕过 token 或使用硬编码。

**第四阶段 (2-3 小时): 交互改进** — F007 (OnboardingTour 延迟), F010 (大纲降噪), F023 (移动端 Bottom Sheet)

---

*审查完成于 2026-07-27。截图存档于 `.design-audit/2026-07-27/screenshots/`。*
