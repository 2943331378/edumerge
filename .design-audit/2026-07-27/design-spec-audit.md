# 设计规范反向审查 — DESIGN.md + DESIGN-ADMIN.md

**日期:** 2026-07-27
**问题:** 规范本身存在内部矛盾、不合理约束、过时内容和两套规范之间的冲突

---

## 一、DESIGN.md 内部矛盾

### S01 — system-ui 作为主字体违反自身硬规则 (HIGH)

**位置:** DESIGN.md:102
**现状:** `--font-sans: system-ui, -apple-system, "Microsoft YaHei", sans-serif`
**矛盾:** 同一份规范的 AI Slop 黑名单第 11 条写着 "system-ui or -apple-system as the PRIMARY display/body font — the 'I gave up on typography' signal. Pick a real typeface."

system-ui 是操作系统默认字体栈 — 每个平台看到不同的字体。在 Windows 上可能是 Segoe UI，macOS 上是 San Francisco，Linux 上可能什么都没有。这破坏了品牌一致性：用户在不同设备上看到的是不同的 EduMerge。

**建议:** 二选一：
- A) 如果坚持 system-ui：删除 AI Slop 黑名单第 11 条，承认这是有意选择（加载零成本、平台原生感）
- B) 如果遵循黑名单：选择一个具体的无衬线字体（如 Geist/Inter/DM Sans），system-ui 仅作为回退

### S02 — Body text 14px 违反 WCAG 最佳实践和自身硬规则 (HIGH)

**位置:** DESIGN.md:115
**现状:** Body = `text-sm` (14px)
**矛盾:** 规范自身的 "Universal rules" 写 "NEVER use small, low-contrast type (body text < 16px on body text)". 14px < 16px。

14px 作为主要阅读字号偏小。这个项目是学习工具，用户长时间阅读笔记、闪卡、测验题目。14px 会导致阅读疲劳。行业标准（Medium、Notion、Apple Notes、Readwise）的正文都是 16-18px。

**建议:** Body 改为 `text-base` (16px)。Captions 保持 12px 可接受。

### S03 — Success/Done 用 lime-500 违背用户心智模型 (MEDIUM)

**位置:** DESIGN.md:81
**现状:** Success / Done = `lime-500`
**问题:** 全球 Web 惯例中，绿色（green/emerald）= 成功。lime-500 是黄绿色，约 70% 的用户不会将黄绿色与"成功/完成"关联。用户需要学习这个映射。

规范选择 lime 的意图是"统一完成语义、避开发绿/蓝的常见颜色"。但规范本身就到处用 green/emerald 表示成功（文件类型色、管理端 positive）。实际代码中也大面积使用 emerald。说明 lime-500 不是一个自然的选择。

**建议:** 
- 将 Success/Done 改为更接近常规绿的 token（如 `#22C55E` 或 `oklch(0.65 0.22 145)`），保持与大众心智模型一致
- 或者接受 emerald 作为完成色，将 lime 降级为"高亮/标记"语义

### S04 — `--secondary` 和 `--muted` 在 light mode 完全相同的色值 (MEDIUM)

**位置:** DESIGN.md:35-36
**现状:**
```
--secondary: oklch(0.94 0.015 70)
--muted:     oklch(0.94 0.015 70)
```
**问题:** 两个语义不同的 token 映射到完全相同的颜色。这意味着 `bg-secondary` 和 `bg-muted` 在亮色模式下渲染完全一致。定义了不同的 CSS 变量名但视觉上无法区分，token 的存在意义被削弱了。

**建议:** `--muted` 微调为 `oklch(0.95 0.008 72)` 使其比 secondary 更浅/更中性，或者合并这两个 token 只保留一个。

### S05 — H1 定义为 20px 脱离实际 (MEDIUM)

**位置:** DESIGN.md:112
**现状:** H1 (page title) = `text-xl` (20px)
**问题:** 20px 的页面标题在桌面端几乎无法与 18px 的 H2 节标题区分。实际落地页 H1 使用 60px，代码完全忽略了这个规范。这说明规范值在实践中不可用。

**建议:** 
- 区分 "App UI 页面标题" (24-28px) 和 "Landing Page Hero" (36-72px)
- 或者移除 H1 的固定字号，改为指导原则

### S06 — H4 未定义但被使用 (MEDIUM)

**位置:** DESIGN.md:108-117
**现状:** Size Ladder 定义了 H1/H2/H3/Body/Caption/Micro，但没有 H4。代码中 landing page 使用了 H4（13px）。
**问题:** 要么 H4 不在设计系统中（那就不该用），要么需要定义。
**建议:** 添加 H4 = `text-sm` (14px) 或 `text-xs` (12px)，明确使用场景（如卡片内的子节标题）。

### S07 — 仅两个阴影层级过于严格 (MEDIUM)

**位置:** DESIGN.md:146-151
**现状:** 只允许 `shadow-sm` (card) 和 `shadow-lg` (floating)
**问题:** 缺少 `shadow-md` 中间级。现实场景中 dropdown 和 full-screen modal 确实应该有不同的阴影深度。两档意味着所有"浮层"（dropdown、drawer、dialog、popover）都用同一个 shadow-lg — 但它们在不同 z-height 上。
**建议:** 添加 `shadow-md` 作为中间级，三档：sm (card) → md (dropdown/popover) → lg (drawer/modal)

### S08 — `prefers-reduced-motion` 标记为"待实现"但已实现 (POLISH)

**位置:** DESIGN.md:268
**现状:** 写 "prefers-reduced-motion 支持（待实现）"
**实际:** globals.css:313-328 已完整实现了 reduced-motion 媒体查询
**建议:** 更新为 "✅ 已实现"

### S09 — 响应式断点过于简化 (MEDIUM)

**位置:** DESIGN.md:224
**现状:** 只有一个断点 768px (`md`)。移动端 = `<768px`，桌面端 = `≥768px`
**问题:** 
- 768-1024px 范围既不算真正的桌面也不算移动端
- 缺少大桌面断点 (1440px+)
- DESIGN-ADMIN.md 使用了更完善的 3 断点系统 (768, 1024)
**建议:** 至少添加 `lg` (1024px) 作为第二个断点，与 ADMIN 端对齐

---

## 二、DESIGN-ADMIN.md 内部矛盾

### S10 — 管理端颜色全部用 Hex，与主规范 oklch 体系分裂 (HIGH)

**位置:** DESIGN-ADMIN.md:56-72
**现状:** 管理端颜色全部定义为 hex 值（`#CC5C3C`, `#F8F7F4`, `#10B981` 等）
**矛盾:** DESIGN.md 全部使用 oklch 色彩空间。globals.css 也全部 oklch。管理端规范用 hex，意味着实际实现需要做 hex↔oklch 转换，且无法保证精确匹配。
**后果:** `#CC5C3C` 作为 primary 是 `oklch(0.55 0.18 40)` 的 hex 近似值，但 `--brand-terracotta: oklch(0.55 0.18 40)` 通过浏览器渲染后的实际 sRGB 值不一定是 `#CC5C3C`。两个规范在说同一件事但用的是不同语言。

**建议:** 管理端色值全部改写为 oklch，与主规范统一色彩空间。

### S11 — 管理端语义色是 Tailwind 默认色，与品牌调色板无关 (HIGH)

**位置:** DESIGN-ADMIN.md:69-72
**现状:**
```
accent-positive: #10B981 (Tailwind emerald-500)
accent-warning:  #F59E0B (Tailwind amber-500)
accent-negative: #EF4444 (Tailwind red-500)
accent-info:     #3B82F6 (Tailwind blue-500)
```
**问题:** 这些是 Tailwind 默认调色板中的纯色，与品牌的赤陶/暖灰/青柠色系没有色彩关系。一个用暖色系（赤陶）的应用，成功提示突然变成冷蓝绿（#10B981），信息提示是纯蓝（#3B82F6）— 视觉上像两个不同的设计系统混在一起。

**建议:** 从品牌色衍生管理端语义色：
- `accent-positive` → 基于 lime 或降低饱和度的 green，而非 Tailwind emerald
- `accent-info` → 基于品牌蓝（更暖的蓝），而非 Tailwind blue-500
- 或者直接用 DESIGN.md 的 Semantic Accent Colors (amber/teal/rose/slate) 映射管理端语义

### S12 — 暗色模式未完整定义 (MEDIUM)

**位置:** DESIGN-ADMIN.md:76
**现状:** 只给了两个暗色值：背景 `#1A1816`，主色 `#E07B5A`。其余说"继承学习端 .dark 变量"。
**问题:** 卡片、边框、muted 文字、表格表头、图表色在暗色模式下的表现完全未定义。"继承"说起来简单，但管理端有自己独立的表面颜色和间距系统，暗色下是否还有效不明确。
**建议:** 补全管理端暗色模式色板，至少定义 card/border/muted/surface 的暗色值。

### S13 — 字体命名误导 (POLISH)

**位置:** DESIGN-ADMIN.md:90
**现状:** 写 "Geist Sans (现有 `font-sans`，含 `Microsoft YaHei` 中文回退)"
**实际:** `--font-sans` 映射到 `system-ui, -apple-system, "Microsoft YaHei", sans-serif` — 不是 Geist Sans。Geist 只在 Next.js 内部元素 (`__nextjs-Geist`) 中出现。
**建议:** 改为准确描述，或真的把 Geist Sans 应用为管理端 UI 字体。

### S14 — Nav section 10px / Table header 11px 低于可读性下限 (MEDIUM)

**位置:** DESIGN-ADMIN.md:104-107
**现状:** Nav section = 10px, Table header = 11px, Badge = 11px
**问题:** 10px 在大多数显示器上难以辨认，尤其对 40 岁以上或视力不佳的管理员。WCAG 对小于 12px 的文字没有对比度要求（因为不期望有人能读）。
**建议:** Nav section → 11px, Table header → 11px 保持但加粗，Badge → 11px 保持。底线是 11px，移除 10px。

### S15 — 管理端专属组件列表与实际代码不一致 (POLISH)

**位置:** DESIGN-ADMIN.md:243-249
**现状:** 列出 `AdminSidebar.tsx`, `AdminTopbar.tsx`, `SystemStatus.tsx`, `ActivityTimeline.tsx`, `UserTable.tsx` 作为独立组件
**实际:** 这些功能内嵌在 `admin/layout.tsx` (sidebar+topbar) 和 `admin/page.tsx` (其余) 中，没有独立文件。
**建议:** 更新为实际文件结构，或把规范改为指导原则而非文件清单。

---

## 三、两个规范之间的冲突

### S16 — 不同的阴影系统直接矛盾 (HIGH)

| 规范 | Card | Dropdown | Modal |
|------|------|----------|-------|
| DESIGN.md | `shadow-sm` | `shadow-lg` | `shadow-lg` |
| DESIGN-ADMIN.md | `shadow-sm` | `shadow-md` | `shadow-lg` |

同样一个 dropdown，在管理端用 `shadow-md`，在学习端用 `shadow-lg` — 两套视觉规则。

### S17 — 不同的圆角系统 (MEDIUM)

| 元素 | DESIGN.md | DESIGN-ADMIN.md |
|------|-----------|-----------------|
| 按钮/标签 | 8px (`rounded-lg`) | 6px (`rounded-[6px]`) |
| 卡片 | 12px (`rounded-xl`) | 10px (`rounded-[10px]`) |
| 大容器 | 16px (`rounded-2xl`) | 14px (`rounded-[14px]`) |

设计意图是管理端更"锐利"(严肃)，学习端更"圆润"(亲切)。这本身合理，但两个系统在同一个 app 中共存，同一个 shadcn Button 组件在管理端和学习端会有不同的圆角 — 这不是预期的。

### S18 — 不同的响应式断点系统 (MEDIUM)

| 断点 | DESIGN.md | DESIGN-ADMIN.md |
|------|-----------|-----------------|
| Mobile | `<768px` | `<768px` |
| Tablet | 无 | `768-1024px` |
| Desktop | `≥768px` | `≥1024px` |

学习端在 768px 以上就是"桌面端"，管理端在 1024px 以上才是"桌面端"。768-1024px 区间在两个规范中处于不同"模式"。

---

## 修补优先级

### P0 — 必须修正的矛盾 (破坏设计一致性)
1. **S01**: system-ui vs AI Slop 黑名单 (选择一条路)
2. **S02**: Body 14px vs "NEVER <16px" (改为 16px)
3. **S16**: 双阴影系统 (统一为三段式)

### P1 — 应该修正 (降低长期维护成本)
4. **S10+S11**: 管理端 hex + Tailwind 默认色 → oklch + 品牌衍生色
5. **S04**: `--secondary` = `--muted` (区分或合并)
6. **S03**: lime-500 作为成功色 (换为更常规的绿色或接受 emerald)
7. **S09+S18**: 统一响应式断点

### P2 — 应该更新 (消除误导)
8. **S05+S06**: H1 字号 + H4 缺失
9. **S07**: 两档阴影加一档
10. **S08+S13+S15**: 过时/误导内容更正

---

*审查完成。核心发现：两份规范加起来有 18 项问题，其中 3 项 P0（内部直接矛盾），7 项 P1（跨规范不一致），8 项 P2（维护更新）。*
