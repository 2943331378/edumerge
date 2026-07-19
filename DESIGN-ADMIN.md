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
- **Primary:** `#CC5C3C` (brand-terracotta) — CTA、active states、focus ring
- **Background:** `#F8F7F4` (bg-root)
- **Card surface:** `#FCFBF8` (bg-card)
- **Alt surface:** `#F3F1EC` (bg-surface, 表格斑马纹/表头)
- **Primary text:** `#2D2926` (text-primary)
- **Secondary text:** `#6B6560` (text-secondary)
- **Muted text:** `#99948F` (text-muted)
- **Border:** `#E6E2DC` (border), `#F0EDE8` (border-light)

### Semantic Colors (管理端专有)

| Token | Hex | Usage |
|-------|-----|-------|
| `accent-positive` | `#10B981` | 增长指标、在线状态、成功 |
| `accent-warning` | `#F59E0B` | 警告、新注册用户 |
| `accent-negative` | `#EF4444` | 下降指标、错误、禁用 |
| `accent-info` | `#3B82F6` | 信息提示、链接 |

### Dark Mode

继承学习端 `.dark` 变量，管理员端不需要额外配置。暗色背景 `#1A1816`，主色调整为 `#E07B5A`。

### Chart Colors (管理员端折线图/饼图/热力图)

```
--chart-fill-1: oklch(0.55 0.18 40);   /* 赤陶 = primary */
--chart-fill-2: oklch(0.55 0.16 75);   /* 琥珀 */
--chart-fill-3: oklch(0.50 0.14 175);  /* 青绿 */
--chart-fill-4: oklch(0.55 0.18 15);   /* 玫瑰 */
--chart-fill-5: oklch(0.55 0.03 260);  /* 石板灰 */
```

## Typography

- **UI / Labels:** Geist Sans (现有 `font-sans`，含 `Microsoft YaHei` 中文回退) — 不引入新字体
- **Data / Tables:** Geist Sans + `font-variant-numeric: tabular-nums` — 数字对齐
- **Code:** Geist Mono (现有 `font-mono`)
- **Note:** 管理员端不使用 `font-brand` (Playfair Display)
- **Loading:** 已通过 Tailwind v4 + globals.css 加载，无需额外配置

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
| Nav section | 10px | 400, uppercase | 导航分组标签 |
| Badge | 11px | 500 | 状态标签 |
| Secondary info | 12px | 400 | 辅助信息 |

## Spacing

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

## Shadows

| Usage | Shadow |
|-------|--------|
| Card / panel | `0 1px 2px rgba(0,0,0,0.04)` → `shadow-sm` |
| Dropdown / popover | `0 2px 8px rgba(0,0,0,0.06)` → `shadow-md` |
| Modal / dialog | `0 4px 16px rgba(0,0,0,0.08)` → `shadow-lg` |

轻阴影 — 内部工具不需要浮夸的投影层次。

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

- Desktop: `≥ 1024px` (4-col stat grid, 2-col content layout)
- Tablet: `768px - 1024px` (2-col stat grid, single column content)
- Mobile: `< 768px` (nav hidden, full-width single column)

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

### StatusBadge
Variants: `green` (启用/正常), `yellow` (新注册/警告), `red` (禁用/错误), `slate` (无活动/默认), `brand` (活跃/高亮)
```html
<span class="badge badge-green">启用</span>
```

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

### /admin/users → 用户管理
全宽用户表格：ID, 用户名, 显示名, 邮箱, 注册日期, 文档数, 最近活跃, 状态 (badge)
搜索 + 筛选（按活跃度/注册日期） + 状态切换（启用/禁用）

### /admin/documents → 文档管理
全宽文档表格：文档名, 所属用户, 类型, 大小, 状态, 创建日期
按用户筛选 + 按状态筛选

### /admin/system → 系统监控
Milvus 集合状态、RabbitMQ 队列深度、Redis 连接状态、磁盘用量、后端健康检查

## Implementation Notes

### CSS Variables

管理员端复用学习端的 CSS 变量体系（定义在 `globals.css`）。管理端特有的变量直接使用 Tailwind 自定义值或内联在管理端布局组件中：

```css
/* admin-layout.css — 管理端私有不污染全局 */
.admin-stat-value {
  font-variant-numeric: tabular-nums;
}
```

### 路由隔离

管理员端组件放在 `frontend/src/app/admin/`，使用 Next.js App Router 的文件系统路由：
```
src/app/admin/
  layout.tsx          # 管理端外层布局（sidebar + topbar）
  page.tsx            # Dashboard
  users/page.tsx      # 用户管理
  documents/page.tsx  # 文档管理
  system/page.tsx     # 系统监控
```

### 组件复用

- 复用 shadcn/ui 的 `Table`, `Card`, `Badge`, `Button`, `Dialog` 组件
- 管理端专属组件放在 `frontend/src/components/admin/`：
  - `StatCard.tsx`
  - `AdminSidebar.tsx`
  - `AdminTopbar.tsx`
  - `SystemStatus.tsx`
  - `ActivityTimeline.tsx`
  - `UserTable.tsx`

### 权限控制

- `/admin/*` 路由通过 middleware 检查用户角色
- 后端已有 `users` 表，需添加 `role` 字段（`USER` / `ADMIN`）
- 管理员 API 需要单独的权限注解

## Decisions Log

| Date | Decision | Rationale |
|------|----------|-----------|
| 2026-07-19 | 管理员端初始设计系统 | 基于学习端 DESIGN.md 延伸，去除装饰元素，强化数据密度 |
| 2026-07-19 | 不复用学习端侧边栏 | 学习端的 260px 玻璃拟态侧边栏为学习场景设计；管理员端用 240px 简洁导航 |
| 2026-07-19 | 管理员端嵌入现有前端作为 /admin 路由 | 减少部署复杂度，共享组件库和暗黑模式；独立域名部署增加运维负担 |
| 2026-07-19 | 不引入新字体 | Geist Sans 已支持 tabular-nums，对数据场景足够好 |
| 2026-07-19 | 移动端不优先 | 管理员端预期在桌面端使用，移动端只做基础适配 |
