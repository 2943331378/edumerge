# 设计审查发现 — 基于 v2 规范重新评估

**日期:** 2026-07-27
**背景:** DESIGN.md 和 DESIGN-ADMIN.md 已更新为 v2。以下对原 31 项发现按新规范重新打分。

---

## 因规范变更而自动解决 / 降级的发现

| ID | 原发现 | 原严重度 | 新判定 | 原因 |
|----|--------|----------|--------|------|
| F005 | page.tsx shadow-2xl 违规 | HIGH | **降为 MEDIUM** | 新规范仍禁止 shadow-2xl（仅 sm/md/lg），但原来缺失的中间档 shadow-md 现已加入，部分 shadow-lg 可降为 shadow-md |
| F006 | page.tsx shadow-xl 违规 | HIGH | **降为 MEDIUM** | 同上，新规范新增了 shadow-md 档位 |
| F013 | globals.css admin 语义色硬编码 hex | MEDIUM | **已解决** | 新 DESIGN-ADMIN.md 已将所有颜色改为 oklch/CSS 变量引用 |
| F014 | admin 骨架屏 grid-cols-4 无响应式 | MEDIUM | **已解决** | 新规范统一了 768/1024 双断点，代码需要跟进修但规范层面已无矛盾 |
| F015 | admin layout 硬编码 bg hex | MEDIUM | **已解决** | 新规范要求使用 CSS 变量引用，不再鼓励硬编码 |
| F020 | StatusBadge rounded vs spec | POLISH | **维持 POLISH** | 规范未变: 仍要求 rounded-[6px] |
| F022 | landing 硬编码 amber/teal 色 | MEDIUM | **维持 MEDIUM** | 规范未直接解决，但新 semantic accent token 提供了更好的实现方式 |
| F026 | 学习路径点 15% vs 30-50% spec | MEDIUM | **维持 MEDIUM** | 规范未变 |
| F029 | StatCard tracking-wide | POLISH | **维持 POLISH** | 规范未变，且未新增 tracking 规范 |
| F030 | landing H2 字号不一致 | POLISH | **维持 POLISH** | 规范新增了 landing hero 层级，但未解决 H2 一致性问题 |

---

## 因规范变更而新增的发现

新规范引入了一些代码需要跟进的变化：

| ID | 新问题 | 严重度 | 文件 | 说明 |
|----|--------|--------|------|------|
| F032 | Body text 多处使用 text-sm (14px) | **HIGH** | page.tsx, app-sidebar.tsx 等 | 新规范 body = 16px。所有 `text-sm` 用于正文的地方需要改为 `text-base` |
| F033 | `--muted` 色值已变更，代码中 bg-muted 视觉效果会改变 | **MEDIUM** | 全局 | 新 `--muted` = `oklch(0.96 0.008 72)` (更浅)，骨架屏和 disabled 态会更淡。需验证各使用场景 |
| F034 | 需要支持 shadow-md 工具类 | **POLISH** | globals.css | 新规范加入 shadow-md，需确认 Tailwind 配置中 shadow-md 可用 |
| F035 | admin semantic color 变量需更新 | **MEDIUM** | globals.css:106-109 | 原 hex 值 (#10B981 等) 需改为新的品牌衍生 oklch 值 |

---

## 重新评估后的修复清单

### HIGH (8 项 — 必须修)

| ID | 问题 | 文件 |
|----|------|------|
| **F032** ⭐ 新 | Body text-sm → text-base (14→16px) | 全局正文使用处 |
| **F001** | Emerald → lime-500 统一完成色 | page.tsx, app-sidebar.tsx, learning-path.tsx (~15 行) |
| **F002** | Processing amber-400 → blue-400 | page.tsx:898-901 |
| **F003** | 侧边栏玻璃拟态 bg-white/70 → bg-card/80 | app-sidebar.tsx:865 |
| **F004** | 折叠按钮 shadow-xl + scale-110 → shadow-lg + scale-[1.03] | app-sidebar.tsx:889-890 |
| **F008** | OnboardingTour AI slop 图标在彩色圆圈中 | OnboardingTour.tsx:41-47 |
| **F009** | OnboardingTour group-hover:scale-110 → scale-[1.03] | OnboardingTour.tsx:43 |
| **F011** | Admin page.tsx 缺少 cn 导入 | admin/page.tsx:151 |

### MEDIUM (11 项 — 应该修)

| ID | 问题 | 文件 |
|----|------|------|
| **F035** ⭐ 新 | Admin 语义色 oklch 更新 | globals.css:106-109 |
| **F005** | shadow-2xl → shadow-lg | page.tsx:1271 |
| **F006** | shadow-xl + scale-105 → shadow-lg + active:scale-[0.98] | page.tsx:1200 |
| **F007** | OnboardingTour 延迟显示 + "不再显示" | OnboardingTour.tsx |
| **F010** | 大纲按钮密度 — hover 显示 | DocumentOutlineView.tsx |
| **F016** | Admin 假数据 "向量覆盖率 100%" | admin/page.tsx:115-116 |
| **F017** | Admin 服务状态全硬编码 | admin/system/page.tsx:42-47 |
| **F018** | Admin 搜索框 w-80 无响应式 | admin/users/page.tsx:122-126 |
| **F019** | Admin 数据资产卡片值字号不规范 | admin/system/page.tsx:81-91 |
| **F023** | TutorWorkspace 移动端缺 bottom sheet | TutorWorkspace.tsx:127-141 |
| **F024**  | ProcessingStatusCard 琥珀主题 vs blue-400 | page.tsx:94-216 |

### POLISH (7 项 — 可以修)

| ID | 问题 | 文件 |
|----|------|------|
| F004 | 缺 hover 态 (loading button) | login/page.tsx |
| F025 | --font-heading 映射为 system-ui | globals.css:16 |
| F026 | 学习路径点 15% → 40% 不透明度 | learning-path.tsx:114-115 |
| F027 | 步骤指示点 h-1.5 w-1.5 过小 | learning-path.tsx:112-119 |
| F028 | Admin 辉光非规范阴影 | admin/system/page.tsx:62 |
| F029 | StatCard tracking-wide 多余 | StatCard.tsx:16 |
| F031 | pipeline 粒子动画 reduced-motion 覆盖 | globals.css:313-328 |

---

## 汇总对比

| | 原审查 | 重新评估 |
|------|--------|----------|
| HIGH | 12 | **8** (4 项降级 + 1 项新增) |
| MEDIUM | 12 | **11** (3 项解决 + 1 项新增 + 1 项从 HIGH 降级) |
| POLISH | 7 | **7** |
| 总计 | 31 | **26** |

规范变更解决了 3 项 MEDIUM 发现（F013/F014/F015），降级了 2 项 HIGH（F005/F006），新增了 2 项（F032 body 16px 迁移、F035 admin 语义色更新）。

---

*下一步: 按新清单开始修复代码。建议从 F032 (body 16px) 和 F001 (lime-500 统一) 开始 — 影响面最大。*
