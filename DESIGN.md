# EduMerge Design System

## Brand Identity

EduMerge 的品牌语言是**温润学术感**：米白暖调底 + 赤陶主色 + 衬线标题。
产品隐喻是「一本会思考的书」，视觉应传达安静、专注、可信赖的阅读氛围。

**核心原则：**
- 高级感来自克制与一致性，不来自装饰
- 每个界面的视觉焦点 ≤ 1 个
- 色彩控制在 赤陶 + 暖灰 + 青柠完成 三个主色内
- 品牌衬线仅用于标题级文字（笔记章节、闪卡问题、测验题干、空状态大标题）

## Color Tokens

### Brand Palette

| Token | Value | Usage |
|-------|-------|-------|
| `--brand-terracotta` | `oklch(0.55 0.18 40)` | 主色 — CTA、激活态、链接 |
| `--brand-brown` | `oklch(0.45 0.12 45)` | 深色变体 — hover、渐变终点 |
| `--brand-brown-dark` | `oklch(0.32 0.08 45)` | 最深变体 — 文字级强调 |
| `--brand-gradient` | `135deg, terracotta → brown` | Logo、品牌标记渐变 |

Dark mode: `--primary` 提亮为 `oklch(0.70 0.16 45)` 保证对比度。

### Semantic Colors (shadcn/tailwind mapped)

| Token | Light | Dark | Role |
|-------|-------|------|------|
| `--background` | `oklch(0.975 0.007 75)` | `oklch(0.16 0.015 50)` | 页面底 |
| `--foreground` | `oklch(0.20 0.03 50)` | `oklch(0.94 0.01 65)` | 正文 |
| `--card` | `oklch(0.99 0.004 75)` | `oklch(0.20 0.015 50)` | 卡片面 |
| `--primary` | `= --brand-terracotta` | `oklch(0.70 0.16 45)` | 主交互色 |
| `--secondary` | `oklch(0.94 0.015 70)` | `oklch(0.24 0.02 50)` | 次级底（工具栏、标签页底） |
| `--muted` | `oklch(0.96 0.008 72)` | `oklch(0.22 0.01 55)` | 灰底（比 secondary 更浅更中性，用于 disabled、骨架屏） |
| `--muted-foreground` | `oklch(0.48 0.03 55)` | `oklch(0.65 0.02 55)` | 辅助文字 |
| `--accent` | `oklch(0.92 0.025 55)` | `oklch(0.26 0.03 50)` | 强调底（hover 高亮、选中行） |
| `--destructive` | `oklch(0.55 0.22 25)` | `oklch(0.62 0.20 20)` | 错误/删除 |
| `--border` | `oklch(0.88 0.02 60)` | `oklch(1 0 0 / 10%)` | 默认边框 |
| `--ring` | `= --brand-terracotta` | `oklch(0.70 0.16 45)` | 聚焦环 |

> **注意:** `--secondary` 和 `--muted` 在早期版本中曾使用相同的色值。现已区分为不同亮度层级，
> `--muted` 更浅更中性，用于 disabled 态和骨架屏；`--secondary` 保留暖调，用于工具栏和次级容器。

### Surface Layers (阅读层次)

| Token | Value | Usage |
|-------|-------|-------|
| `--surface-paper` | `oklch(0.97 0.008 75)` | 笔记/导图阅读区 — 纸张感 |
| `--surface-warm` | `oklch(0.93 0.018 70)` | 工具栏/生成控制区 — 暖底卡片 |
| `--surface-inlay` | `oklch(0.91 0.025 65)` | 内嵌高亮区域 |

### Semantic Accent Colors

仅用于需要区分的信息层级（图表、图谱、导图节点）。禁止用于学习步骤标识。

| Token | Value | Role |
|-------|-------|------|
| `--accent-warm` | `oklch(0.55 0.18 40)` | 赤陶 (= primary) |
| `--accent-amber` | `oklch(0.55 0.16 75)` | 琥珀 — 次要暖调 |
| `--accent-teal` | `oklch(0.50 0.14 175)` | 青绿 — 冷调补充 |
| `--accent-rose` | `oklch(0.55 0.18 15)` | 玫瑰 |
| `--accent-purple` | `oklch(0.52 0.18 300)` | 紫罗兰 |
| `--accent-slate` | `oklch(0.55 0.03 260)` | 石板灰 — 末级/关闭态 |

### Step & Phase Colors

学习路径三阶段用色，禁止逐步骤使用高饱和彩虹色：

| Context | Color | Note |
|---------|-------|------|
| Current/active step | `--primary` (赤陶) | 仅一个激活态 |
| Completed step | `emerald-500` | 统一的完成语义（v2.2 裁决：对齐大众心智） |
| Idle step | `muted-foreground/30-50` | 暖灰待定态 |
| 读懂 phase accent | `--primary` (赤陶) | |
| 记住 phase accent | `--accent-amber` (琥珀) | |
| 沉淀 phase accent | `--accent-teal` (青绿) | |

### Semantic Status Colors

| Status | Color | Animation | Rationale |
|--------|-------|-----------|-----------|
| Success / Done | `emerald-500` | None | v2.2 裁决：对齐「绿=成功」大众心智模型；暖调协调靠低饱和背景（/10）实现 |
| Warning | `amber-500` | None | |
| Error | `--destructive` | None | |
| Info / Processing | `blue-400` | `animate-pulse` | 冷色与暖色系形成对比，loading 态容易被注意到 |

> **关于成功色 (v2.2, 2026-10-22 裁决):** 成功/完成/答对语义统一为 `emerald` 系（取代 v1/v2 的 lime-500）。
> **lime 降级为「高亮/标记」保留色**（如文本 mark、重点标注），不再承载成功语义；管理端语义色仍走 `--accent-positive` 等 token。

### File Type Colors

| Type | Color |
|------|-------|
| PDF | `text-red-400` |
| Excel/CSV | `text-emerald-400` |
| PPT | `text-orange-400` |
| Markdown | `text-sky-400` |
| Other | `text-muted-foreground/60` |

## Typography

### Font Families

| Token | Stack | Usage |
|-------|-------|-------|
| `--font-sans` | system-ui, -apple-system, "Microsoft YaHei", sans-serif | 正文、UI 控件 |
| `--font-mono` | ui-monospace, "Cascadia Code", "Source Code Pro", monospace | 代码块 |
| `.font-brand-heading` | "Playfair Display", "Noto Serif SC", Georgia, serif | **仅** 章节标题、闪卡问题、测验题干、空状态大标题 |

> **关于 system-ui:** 使用系统原生字体栈是有意选择，非"放弃排版"。
> 理由: (1) 零网络加载 — 中文字体文件通常 5-15MB；(2) 平台原生渲染质量最佳，尤其在 CJK 场景；
> (3) 不需要 FOIT/FOUT 处理。品牌个性通过 `.font-brand-heading` (Playfair Display) 在标题处体现，
> 正文使用系统字体保持最佳可读性。如果需要引入 Web 字体，优先考虑思源黑体或阿里巴巴普惠体等 CJK 优化字体。

`.font-brand-heading` 规格：`font-weight: 600; letter-spacing: -0.01em; line-height: 1.3`

### Size Ladder

| Level | Size | Weight | Usage |
|-------|------|--------|-------|
| Landing hero | `text-4xl`–`text-6xl` (36–60px) | `font-bold` + brand | Landing 页主标题 |
| H1 (app page title) | `text-xl` (20px) | `font-bold` + brand | 空状态标题、页面主标题 |
| H2 (section) | `text-lg` (18px) | `font-semibold` | 章节标题 |
| H3 (card title) | `text-base` (16px) | `font-semibold` | 卡片标题 |
| H4 (sub-card title) | `text-sm` (14px) | `font-semibold` | 卡片内子标题、特征区块标题 |
| Body | `text-base` (16px) | `font-normal/medium` | 正文、列表项、段落 |
| Body (dense) | `text-sm` (14px) | `font-normal/medium` | 信息密集区：数据表格行、侧栏列表项、卡片元数据、表单控件（豁免规则见下） |
| Caption | `text-xs` (12px) | `font-normal` | 辅助信息、时间戳 |
| Micro | `text-[11px]` | `font-normal` | 标签、徽章、搜索框 |

> **变更说明 (v2):** Body 从 14px → 16px，新增 H4 和 Landing hero 层级。
> 16px 正文对齐 WCAG 最佳实践和行业标准（Notion/Medium/Apple Notes），
> 学习工具场景下用户长时间阅读，14px 导致阅读疲劳。

> **豁免规则 (v2.1, 2026-10-22 裁决):** Body 16px 适用于**长篇阅读文本**——笔记正文、AI 回答、
> 题干与选项、文章段落（判据：用户是否会连续阅读超过 30 秒）。
> **信息密集区**豁免，允许 `text-sm` (14px)：数据表格行、侧栏文档/会话列表、卡片元数据行、
> 徽章、工具栏按钮文案、管理端全部界面（管理端另遵 DESIGN-ADMIN 密度规范）。
> **Micro 下限全应用 11px：禁止 `text-[10px]`**（学习端与管理端同权）。

**Minimum contrast ratios:**
- Body text (16px): ≥ 4.5:1 (WCAG AA)
- Caption `/60` opacity: ≥ 3:1
- Micro `/50` opacity: decorative only

## Spacing

| Context | Value | Tailwind |
|---------|-------|----------|
| Sidebar width (expanded) | 260px | `w-[260px]` |
| Sidebar width (collapsed) | 64px | `w-[64px]` |
| Item horizontal padding | 12px | `px-3` |
| Item vertical padding | 4px desktop / 8px mobile | `py-1 max-md:py-2` |
| Section gap | 8px | `gap-2` |
| Icon-to-text gap | 8px | `gap-2` |

## Border Radius

| Element | Radius | Tailwind |
|---------|--------|----------|
| 小控件 / 徽章 | 6px | `rounded-[6px]` / `rounded-sm` |
| 按钮 / 列表项 | 8–10px | `rounded-md` / `rounded-lg` |
| 卡片 / 上传区 | 14px | `rounded-xl` |
| 大容器 / 弹层 | 18px | `rounded-2xl` |
| 全圆 | 9999px | `rounded-full` |

> 圆角基准 `--radius: 0.625rem`，阶梯 sm/md/lg/xl/2xl = 6/8/10/14/18px（v2.2 更正：与代码实际值对齐）。
> 管理端 (`/admin`) 使用略小的圆角系统 (6/10/14px)，以传达更严肃的数据工具气质。
> 隔离方式为管理端组件内联任意值类（`rounded-[6px]` 等），**不存在父级 CSS scope 机制**（v2.2 更正）。

## Shadows

三级阴影系统（v2 从两级升级）：

| Level | Value | Usage |
|-------|-------|-------|
| Card elevation | `shadow-sm` | 卡片、列表项 |
| Dropdown / popover | `shadow-md` | 下拉菜单、弹出面板、tooltip |
| Floating elevation | `shadow-lg` | 浮层、抽屉、modal、底部工具栏 |

**禁止 `shadow-xl` / `shadow-2xl`** — 三级已覆盖所有场景。

Glow shadows 例外：激活态图标可用 `shadow-[0_0_10px_-3px] shadow-primary/25` 表达当前选中。

## Glass Morphism

侧边栏与浮层使用半透明玻璃效果：

```css
bg-card/80 dark:bg-card/80
backdrop-blur-md
border border-border/50
```

## Touch Targets

- 最小触控区：44px × 44px (`min-w-[44px] min-h-[44px]`)
- 适用所有交互元素：按钮、拖拽手柄、文件夹标题

## Motion

### Duration Scale

| Context | Duration | Easing |
|---------|----------|--------|
| Micro-interaction (hover, toggle) | 150–200ms | `ease-out` |
| Panel open/close | 200–250ms | `ease-out` |
| Page/step transition | 250–300ms | `ease-out` |
| Generation complete reveal | 350ms | `ease-out` |
| Stagger children | 400–500ms | `ease-out both` |

### Keyframes (defined in globals.css)

| Keyframe | Usage |
|----------|-------|
| `fade-in-up` | 步骤切换、面板进入 |
| `card-enter` | 卡片出现 (scale 0.95→1) |
| `artifact-enter` | 知识卡片交错入场 |
| `tab-accent-glow` | 当前步骤标签辉光脉冲 |
| `shimmer` | 加载条流动效果 |
| `pipeline-dash` / `pipeline-particle` | Landing 转换管线专有 |

### Motion Rules

- **禁止** 装饰性 `animate-pulse` 滥用 — 仅用于真实 loading 状态
- **禁止** 无限 `animate-spin` — 仅用于加载指示器
- **禁止** hover `scale-110` 夸张放大 — 图标/色点可保留轻微 1.02–1.05
- 所有 `transition-all` 必须指定 `duration`（默认 200ms）
- `prefers-reduced-motion` ✅ 已实现 — 用户系统设置开启动效减少时，全局禁动画

### Micro-Interaction Tokens

| Token | Class | Timing | Usage |
|-------|-------|--------|-------|
| Button press | `active:scale-[0.98]` | 100ms | 按钮点击反馈 |
| Card hover | `hover:shadow-md transition-shadow duration-200` | 200ms | 卡片悬停抬起 |
| Tab indicator | `animate-tab-glow` | 2s infinite | 当前步骤标签 |
| Loading shimmer | `animate-[shimmer_1.5s_ease-in-out_infinite]` | 1.5s | 内容加载骨架 |
| Stagger list | `animate-artifact-enter` + `animation-delay: ${i*80}ms` | 500ms | 列表项依次入场 |

### Interaction State Transitions

所有交互元素必须有 3 个状态：rest → hover/active → disabled。过渡使用 `transition-all duration-200`：

```
Rest:      bg-card border-border/50
Hover:     bg-card border-primary/30 shadow-sm
Active:    bg-card scale-[0.98] border-primary/30
Disabled:  opacity-30 cursor-not-allowed
```

## Responsive Breakpoints

| Breakpoint | Width | Tailwind | Usage |
|------------|-------|----------|-------|
| Mobile | `< 768px` | `max-md:` | 单列，侧边栏 overlay，底部半屏 |
| Tablet | `768px – 1024px` | `md:` | 双列，侧边栏可展开 |
| Desktop | `≥ 1024px` | `lg:` | 全布局，侧边栏常驻 |

### Mobile Patterns
- Sidebar: overlay + backdrop blur，左滑关闭
- Document actions: 常显（无 hover 依赖）
- Bottom sheet: `max-h-[60vh]`, `rounded-t-2xl`
- Touch targets: 44px minimum

## Component Patterns

### 3-Phase Learning Path

学习路径使用三阶段架构，不用 6 步独立色：

| Phase | Steps | Accent |
|-------|-------|--------|
| 读懂 | 1 大纲 · 2 笔记 · 3 导图 | primary (赤陶) |
| 记住 | 4 闪卡 · 5 测验 | accent-amber (琥珀) |
| 沉淀 | 6 学习日志 | accent-teal (青绿) |

折叠态：3 阶段标签 + 子步骤完成点。
展开态：6 步细项按阶段分组。

### Single-CTA Principle

任意主界面时刻只有 **1 个主 CTA**：
- 空账号 → 上传文档
- 到期闪卡 → 开始复习
- 错题/薄弱 → 做测验
- 就绪无笔记 → 开始学习

### Empty States

- 主区：一句话价值主张 + 唯一上传入口 + 拖拽区
- 侧边栏：与主区文案一致
- 禁止功能列表式说教

### Onboarding

- 引导流程应为**可选**，非强制 — 用户首次进入后 2 秒弹出，或在上传第一个文档后触发
- 必须提供 "跳过" 和 "不再显示" 选项
- 步骤控制在 3–5 步，每步一个核心概念

## Accessibility

- `:focus-visible`: `outline-2 outline-offset-2 outline-primary`
- `.skip-to-content`: 键盘直达主内容
- 触控最小 44px
- 对比度 ≥ WCAG AA (4.5:1)
- `prefers-reduced-motion` ✅ 已实现

---

## 管理端延伸

管理员端 (`/admin/*`) 使用独立设计系统，详见 **[DESIGN-ADMIN.md](DESIGN-ADMIN.md)**。

核心差异：
- 去除背景光晕、Playfair Display 品牌字体、玻璃拟态侧边栏
- 240px 简洁导航 + 全宽数据表格 + 多列指标卡
- 同品牌色（赤陶 + 米白暖调），视觉更克制严肃
- `font-variant-numeric: tabular-nums` 数字对齐
- 移动端不优先（预期桌面使用）
- 圆角系统略小（6/10/14px vs 8/12/16px），传达数据工具体质

## Changelog

| Date | Change | Rationale |
|------|--------|-----------|
| 2026-10-22 | Body 16px 增加信息密集区豁免（14px）；Micro 下限 11px 全应用 | 裁决：表格/列表/元数据非长篇阅读场景；10px 低于可读性下限 |
| 2026-10-22 | 圆角表与代码实际阶梯对齐（6/8/10/14/18）；更正「父级 scope 隔离」为内联任意值类；`--muted` 代码值对齐文档（0.96 0.008 72） | 审计 F2-022：消除文档-代码三向漂移 |
| 2026-07-27 | Body 14px → 16px | WCAG 最佳实践，学习场景阅读舒适度 |
| 2026-07-27 | 新增 H4 定义 (14px) | 卡片内子标题使用场景 |
| 2026-07-27 | 区分 H1 (app) 与 Landing hero | 原 20px H1 不适用于 landing |
| 2026-07-27 | `--muted` 与 `--secondary` 区分色值 | 两个 token 原为同色 |
| 2026-07-27 | 阴影两档 → 三档 (新增 shadow-md) | dropdown/modal 需不同深度 |
| 2026-07-27 | 响应式断点新增 tablet (768-1024px) | 原仅 mobile/desktop 过于简化 |
| 2026-07-27 | prefers-reduced-motion 状态更新 | 已实现，移除"待实现"标记 |
| 2026-07-27 | 新增 Onboarding 设计原则 | 引导应为可选，非强制 |
| 2026-07-27 | system-ui 使用说明 | 添加 CJK 性能理由，非"放弃排版" |
| 2026-10-22 | 成功色 lime-500 → emerald-500 全应用统一；lime 降级为高亮保留色 | 裁决（S03/F2-013）：绿=成功的大众心智优先于暖调实验 |
