# Design System — EduMerge 管理员端

> 继承自 [DESIGN.md](DESIGN.md)，专用于 `/admin` 路由下的管理端界面。

## Product Context

- **What this is:** EduMerge 平台超级管理员全局数据看板，面向平台运营者
- **Who it's for:** 平台管理员（1-2 人，查看全局用户活跃度、文档处理量、系统健康状态）
- **Space/industry:** 教育科技 / 内部运营工具
- **Project type:** 数据后台 (data dashboard) — 嵌入现有 Next.js 前端，路由 `/admin/*`

## Design Philosophy

管理员端是"穿上西装的 EduMerge"——同一品牌灵魂（赤陶色 + 米白暖调），但换上更严肃、更高效的外表。

**核心差异（vs 学习端）：**

| 对比维度 | 学习端 | 管理端 |
|----------|--------|--------|
| 背景光晕 (`orb-warm`, `orb-earth`) | ✅ 有 | ❌ 去除 |
| 品牌衬线字体 (`font-brand` Playfair Display) | ✅ 有 | ❌ 去除 |
| 玻璃拟态侧边栏 | ✅ 有 | ❌ 去除，用简洁实色导航 |
| 6 步学习路径 | ✅ 有 | ❌ 无 |
| 全宽数据表格 | ❌ 无 | ✅ 核心交互 |
| 多列指标卡 | ❌ 无 | ✅ 核心交互 |
| 圆角系统 | 8/12/16px | 6/10/14px（更锐利，传达严肃数据气质） |

## Aesthetic Direction

- **Direction:** Refined Minimalist（精炼极简）
- **Decoration level:** minimal — 排版和数据可视化做全部工作
- **Mood:** 清晰、严肃、数据一目了然。内部工具不需要"取悦"用户，需要"高效传达信息"
- **Note:** 管理员端不使用 `font-brand`、`.orb-warm`、`.orb-earth`、玻璃拟态等学习端装饰元素

## Layout

- **Approach:** grid-disciplined — 标准后台布局
- **Structure:**
  ```
  ┌──────────┬─────────────────────────────────────┐
  │          │  Topbar (56px)                       │
  │  Sidebar │  ┌─────────────────────────────────┐ │
  │  (240px) │  │  Content (max 1400px, centered) │ │
  │          │  │  · Stat cards (3-4 cols)        │ │
  │          │  │  · Data tables (full-width)     │ │
  │          │  │  · System status row            │ │
  │          │  └─────────────────────────────────┘ │
  └──────────┴─────────────────────────────────────┘
  ```
- **Nav width:** 240px (fixed, 比学习端 260px 稍窄)
- **Max content width:** 1400px
- **Grid columns:** stat cards 4-col (desktop) → 2-col (tablet) → 1-col (mobile)

## Color

- **Approach:** restrained — 继承学习端品牌色，减少装饰性色彩使用
- **色彩空间:** oklch（与学习端一致，不再使用 hex 定义）
- **Primary:** `var(--brand-terracotta)` = `oklch(0.55 0.18 40)` — CTA、active states、focus ring
- **Background:** `var(--background)` = `oklch(0.975 0.007 75)`
- **Card surface:** `var(--card)` = `oklch(0.99 0.004 75)`
- **Alt surface:** `var(--muted)` = `oklch(0.96 0.008 72)` (表格斑马纹/表头)
- **Primary text:** `var(--foreground)` = `oklch(0.20 0.03 50)`
- **Secondary text:** `var(--muted-foreground)` = `oklch(0.48 0.03 55)`
- **Border:** `var(--border)` = `oklch(0.88 0.02 60)`

> **v2 变更:** 所有颜色改为引用 DESIGN.md 的 CSS 变量，不再使用 hex 硬编码。
> 管理端不定义自己的颜色值，而是映射到学习端已有的 token — 保证品牌色系唯一真相源。

### Semantic Colors (管理端专有 → 品牌衍生)

| Token | Value | Source | Usage |
|-------|-------|--------|-------|
| `accent-positive` | `oklch(0.62 0.18 145)` | 品牌暖绿（从 lime 色系衍生） | 增长指标、在线状态、成功 |
| `accent-warning` | `var(--accent-amber)` = `oklch(0.55 0.16 75)` | 品牌琥珀 | 警告、新注册用户 |
| `accent-negative` | `var(--destructive)` = `oklch(0.55 0.22 25)` | 品牌错误色 | 下降指标、错误、禁用 |
| `accent-info` | `oklch(0.55 0.12 240)` | 品牌暖蓝（从 slate 色系衍生） | 信息提示、链接 |

> **v2 变更:** 管理端语义色不再使用 Tailwind 默认色（`#10B981`, `#F59E0B`, `#EF4444`, `#3B82F6`），
> 改为从品牌调色板衍生。这保证了管理端的成功/警告/错误/信息色与学习端视觉一致。

### Dark Mode

| Token | Light | Dark |
|-------|-------|------|
| Background | `oklch(0.975 0.007 75)` | `oklch(0.16 0.015 50)` |
| Card | `oklch(0.99 0.004 75)` | `oklch(0.20 0.015 50)` |
| Muted (alt surface) | `oklch(0.96 0.008 72)` | `oklch(0.22 0.01 55)` |
| Foreground | `oklch(0.20 0.03 50)` | `oklch(0.94 0.01 65)` |
| Muted foreground | `oklch(0.48 0.03 55)` | `oklch(0.65 0.02 55)` |
| Border | `oklch(0.88 0.02 60)` | `oklch(1 0 0 / 10%)` |
| Primary | `oklch(0.55 0.18 40)` | `oklch(0.70 0.16 45)` |
| accent-positive | `oklch(0.62 0.18 145)` | `oklch(0.72 0.16 145)` |
| accent-warning | `oklch(0.55 0.16 75)` | `oklch(0.70 0.14 75)` |
| accent-negative | `oklch(0.55 0.22 25)` | `oklch(0.62 0.20 20)` |
| accent-info | `oklch(0.55 0.12 240)` | `oklch(0.65 0.10 240)` |

> **v2 变更:** 暗色模式补全了之前仅给出的背景和主色。
> 所有值继承自 DESIGN.md 的 `.dark` 变量体系。

### Chart Colors (管理员端折线图/饼图/热力图)

```
--chart-fill-1: oklch(0.55 0.18 40);   /* 赤陶 = primary */
--chart-fill-2: oklch(0.55 0.16 75);   /* 琥珀 */
--chart-fill-3: oklch(0.50 0.14 175);  /* 青绿 */
--chart-fill-4: oklch(0.55 0.18 15);   /* 玫瑰 */
--chart-fill-5: oklch(0.55 0.03 260);  /* 石板灰 */
```

## Typography

- **UI / Labels:** 系统原生字体栈 (`system-ui, -apple-system, "Microsoft YaHei", sans-serif`) — 与学习端一致，确保 CJK 渲染质量
- **Data / Tables:** 同上 + `font-variant-numeric: tabular-nums` — 数字对齐
- **Code:** 等宽字体栈 (`ui-monospace, "Cascadia Code", "Source Code Pro", monospace`)
- **Note:** 管理员端不使用 `.font-brand-heading` (Playfair Display)
- **Note:** 早期版本将系统字体误标为 "Geist Sans"，已更正。管理端字体与学习端 `--font-sans` 一致。

> **v2 变更:** 修正字体描述（原误标为 Geist Sans，实际是系统原生字体栈）。

### Scale

| Level | Size | Weight | Usage |
|-------|------|--------|-------|
| Hero stat | 28px | 700 | 统计卡片数值 |
| Page title | 16px | 600 | Topbar 标题 |
| Section title | 15px | 600 | 内容区段标题 |
| Card label | 12px | 400 | 统计卡片标签 |
| Table header | 11px | 500, uppercase | 表格列头 |
| Table body | 13px | 400 | 表格数据 |
| Nav item | 13px | 400 / 600 | 侧边导航 |
| Nav section | 11px | 400, uppercase | 导航分组标签（原 10px 提升为 11px） |
| Badge | 11px | 500 | 状态标签 |
| Secondary info | 12px | 400 | 辅助信息 |

> **v2 变更:** Nav section 从 10px 提升为 11px。10px 在多数显示器上难以辨认，
> 违反可读性底线。11px 是管理端最小字号。

### Spacing

- **Base unit:** 4px
- **Density:** comfortable — 数据多但不过度拥挤
- **Scale:**
  - `xs` (4px): badge padding, icon gap
  - `sm` (8px): nav item padding, table cell vertical
  - `md` (16px): card gap, section gap, table cell horizontal
  - `lg` (24px): page padding, section margin
  - `xl` (32px): large section separator
- **Table cell:** `px-4 py-2.5` (16px / 10px)
- **Page padding:** `p-6` (24px)

## Border Radius

| Element | Radius | Tailwind |
|---------|--------|----------|
| Buttons / nav items / badges | 6px | `rounded-[6px]` |
| Cards / panels | 10px | `rounded-[10px]` |
| Stat cards / swatches | 10px | `rounded-[10px]` |
| Large containers | 14px | `rounded-[14px]` |

> 管理端圆角比学习端 (8/12/16px) 小 2px，传达更锐利、严肃的数据气质。
> 同一 shadcn 组件在不同路由下可能显示不同圆角 — 通过父级 CSS scope 隔离。

## Shadows

| Usage | Shadow |
|-------|--------|
| Card / panel | `0 1px 2px rgba(0,0,0,0.04)` → `shadow-sm` |
| Dropdown / popover | `0 2px 8px rgba(0,0,0,0.06)` → `shadow-md` |
| Modal / dialog | `0 4px 16px rgba(0,0,0,0.08)` → `shadow-lg` |

三级阴影系统（与学习端 v2 统一）。

## Motion

- **Approach:** minimal-functional — 只保留辅助理解的功能性过渡
- **Easing:** `ease-out` (enter), `ease-in` (exit)
- **Duration:**
  - Micro (75ms): nav item hover
  - Short (150ms): stat card value update, data refresh
  - Medium (300ms): skeleton loader fade-in
- **Page transitions:** none — 内部工具不需要页面切换动效
- **Loading:** 复用现有 `animate-pulse` 骨架屏

## Responsive Breakpoints

| Breakpoint | Width | Layout |
|------------|-------|--------|
| Desktop | `≥ 1024px` (`lg:`) | 4-col stat grid, 2-col content layout |
| Tablet | `768px – 1024px` (`md:`) | 2-col stat grid, single column content |
| Mobile | `< 768px` (`max-md:`) | nav hidden, full-width single column |

> 与学习端 v2 统一的断点系统。

### Mobile-Specific
- Sidebar: 隐藏（管理员端预期在桌面端使用，移动端不优先支持）
- Stat cards: 单列全宽
- Tables: 水平滚动

## Components

### StatCard
```
┌──────────────────────────┐
│ 注册用户                  │ ← 12px muted
│ 20                       │ ← 28px bold, tabular-nums
│ ↑ 5% 较上月               │ ← 12px green/red/neutral
└──────────────────────────┘
```
Props: `label`, `value`, `change` (percentage + direction)

实现: `frontend/src/components/admin/StatCard.tsx`

### StatusBadge
Variants: `green` (启用/正常), `yellow` (新注册/警告), `red` (禁用/错误), `slate` (无活动/默认), `brand` (活跃/高亮)
```html
<span class="badge badge-green">启用</span>
```

实现: `frontend/src/components/admin/StatusBadge.tsx`

### DataTable
- 表头 11px uppercase, bg-surface 底色
- 行 13px tabular-nums
- hover 时行背景变为 bg-surface
- 斑马条纹可选（用 bg-surface 作为 striping）

### TimelineItem
- 左侧色点 (8px) + 右侧文本
- 色点颜色映射事件类型（复习=terracotta, 上传=info, 测验=warning, 无活动=muted）

### SystemStatus
- 横向排列的状态卡片
- 绿色圆点 + glow shadow = 正常运行
- 黄色圆点 + pulse = 需要关注
- 红色圆点 = 故障

## Page Structure

### /admin → Dashboard
首屏核心指标（4 列 stat cards）+ 最近注册用户表（左）+ 活动时间线（右）+ 系统服务状态栏

实现: `frontend/src/app/admin/page.tsx`

### /admin/users → 用户管理
全宽用户表格：ID, 用户名, 显示名, 邮箱, 注册日期, 文档数, 最近活跃, 状态 (badge)
搜索 + 筛选（按活跃度/注册日期） + 状态切换（启用/禁用）

实现: `frontend/src/app/admin/users/page.tsx`

### /admin/documents → 文档管理
全宽文档表格：文档名, 所属用户, 类型, 大小, 状态, 创建日期
按用户筛选 + 按状态筛选

实现: `frontend/src/app/admin/documents/page.tsx`

### /admin/system → 系统监控
Milvus 集合状态、RabbitMQ 队列深度、Redis 连接状态、磁盘用量、后端健康检查

> **注意:** 当前实现中服务状态为静态展示。建议改为通过 health-check API 动态获取，
> 或明确标注为 "Expected / Configured" 以避免误导。

实现: `frontend/src/app/admin/system/page.tsx`

## Implementation Notes

### CSS Variables

管理员端复用学习端的 CSS 变量体系（定义在 `globals.css`）。管理端特有的 token 在 globals.css 的 `@theme inline` 中注册：

```css
--color-accent-positive: var(--accent-positive);
--color-accent-warning: var(--accent-warning);
--color-accent-negative: var(--accent-negative);
--color-accent-info: var(--accent-info);
```

### 路由隔离

管理员端组件放在 `frontend/src/app/admin/`，使用 Next.js App Router 的文件系统路由：
```
src/app/admin/
  layout.tsx          # 管理端外层布局（sidebar + topbar 内嵌）
  page.tsx            # Dashboard（含 stat cards + user table + activity timeline）
  users/page.tsx      # 用户管理
  documents/page.tsx  # 文档管理
  system/page.tsx     # 系统监控（含 service status cards）
```

### 组件复用

- 复用 shadcn/ui 的 `Table`, `Card`, `Badge`, `Button`, `Dialog` 组件
- 管理端专属组件放在 `frontend/src/components/admin/`：
  - `StatCard.tsx` — 指标卡
  - `StatusBadge.tsx` — 状态标签

> **v2 变更:** 更新组件清单以匹配实际代码结构。
> `AdminSidebar` / `AdminTopbar` 内嵌在 `layout.tsx` 中，
> `SystemStatus` / `ActivityTimeline` / `UserTable` 内嵌在对应 `page.tsx` 中，
> 均未拆分为独立组件文件。

### 权限控制

- `/admin/*` 路由通过 middleware 检查用户角色
- 后端 `users` 表含 `role` 字段（`USER` / `ADMIN`）
- 管理员 API 需要 `ROLE_ADMIN` 权限

## Changelog

| Date | Change | Rationale |
|------|--------|-----------|
| 2026-07-27 | 所有颜色 hex → oklch / CSS 变量引用 | 与学习端统一色彩空间，保证品牌色唯一真相源 |
| 2026-07-27 | 语义色从 Tailwind 默认 → 品牌衍生 | `#10B981` 等冷色与品牌暖调不协调 |
| 2026-07-27 | 补全暗色模式色板 | 原仅定义背景和主色，缺少卡片/边框/语义色 |
| 2026-07-27 | Nav section 10px → 11px | 10px 低于可读性底线 |
| 2026-07-27 | 修正字体描述 | 原误标为 Geist Sans，实际为系统原生字体栈 |
| 2026-07-27 | 更新组件清单 | 匹配实际代码结构（内嵌 vs 独立组件） |
| 2026-07-27 | 阴影系统与学习端统一为三级 | sm/md/lg，消除跨规范矛盾 |
| 2026-07-27 | 断点系统与学习端统一 | 768/1024 两级断点，消除跨规范矛盾 |
| 2026-07-19 | 管理员端初始设计系统 | 基于学习端 DESIGN.md 延伸，去除装饰元素，强化数据密度 |
