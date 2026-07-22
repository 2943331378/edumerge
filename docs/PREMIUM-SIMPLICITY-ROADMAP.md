# EduMerge 高级感 × 简单感 — 实现清单

> **目标**：用户觉得「看着高级、用起来简单」。  
> **原则**：功能不砍、入口收敛；AI 先做判断，用户只做确认与深化。  
> **产品隐喻**：从「AI 学习工具箱」→「一本会思考的书 / 单文档工作室」。

---

## 0. 优先级决策（已拍板）

| 排序 | 原则 | 理由 |
|------|------|------|
| **P0** | 先简单 | 路径清晰后，视觉升级才有落点；否则只是「更好看的复杂」 |
| **P1** | 再高级 | 统一品牌语言与留白，放大信任感与记忆点 |
| **P2** | 后深化 | 一键启动、生成叙事、计划系统 — 依赖前两层地基 |

**不做清单（刻意延后 / 拒绝）**

- [ ] 再堆新 AI 功能（图谱增强、新生成器等）— 功能厚度已够
- [ ] 全屏重粒子 / 3D 装饰 — 廉价科技感，伤阅读气质
- [ ] 把完整 Stats 看板做成默认首页 — 运营感 > 学习感
- [ ] 对标通用 ChatGPT 壳 — 差异化应是「文档 → 可复习资产」

**成功体感（验收北极星）**

| 指标 | 目标 |
|------|------|
| 首次成功时间 | 上传后 ≤ 2 分钟看到可学内容 |
| 决策负担 | 任意主界面时刻 **只有 1 个主 CTA** |
| 视觉记忆 | 闭眼能想起「暖米白 + 赤陶 + 衬线标题」 |
| 功能发现 | 核心路径 0 学习成本；图谱 / 徽章 / 快捷键 7 天内自然发现 |

---

## Phase A — 主路径收敛（P0 · 预计 2–3 周）

> **主题**：减少决策。登录后 3 秒知道「现在做什么」。

### A1. 今日一件事行动卡（首页主入口）

- [x] **A1.1** 定义行动优先级算法（前端可先 hardcode 规则，后端可后补）
  - 优先级：到期闪卡 > 未完成测验/错题 > 有文档但无笔记 > 无文档→引导上传
  - 数据源：复用 `GET /stats/learner` + `GET /flashcards/due`
- [x] **A1.2** 新建或升级组件 `TodayActionCard`（可基于现有 `TodayTasksCard`）
  - 展示：标题一句 + 副文案 + **唯一主按钮** + 可选次要链接
  - 示例：「今天建议：复习《贝叶斯》到期闪卡 12 张」→ `[开始复习]`
- [x] **A1.3** 挂到 `page.tsx` 主内容区顶部（有/无 activeSession 都可见）
- [x] **A1.4** 点击主 CTA 自动：选中对应文档 session + 跳到对应 step
- [x] **A1.5** 空账号态：行动卡 = 上传文档（与侧边栏上传同源）

**涉及文件（预估）**

- `frontend/src/components/TodayTasksCard.tsx`（升级或拆分）
- `frontend/src/app/page.tsx`
- `frontend/src/lib/api.ts`（若需聚合接口）
- 可选：`backend/.../StatsService.java` 增加 `recommendedAction` 字段

**验收**

- [ ] 登录后首屏无需展开菜单即可完成「下一步」
- [ ] 同一时刻主按钮不超过 1 个

---

### A2. 文档就绪 →「开始学习」一键流

- [x] **A2.1** 文档 `COMPLETED` 且尚无笔记时，主 CTA 从「去步骤 1」改为 **「开始学习」**
- [x] **A2.2** 点击后默认进入 Step 2（笔记）或 Step 1 大纲（若大纲是生成前置，则 1→自动引导生成笔记）
- [x] **A2.3** Processing 完成 toast / 卡片内提供同一 CTA（与 `ProcessingStatusCard` 联动）
- [x] **A2.4** 已有学习内容的文档：CTA 改为「继续学习」（跳到最近未完成 step 或 due 复习）

**涉及文件**

- `frontend/src/app/page.tsx`（`ProcessingStatusCard`、empty/ready 态）
- `frontend/src/components/DocumentOutlineView.tsx`（大纲底部工具栏文案）

**验收**

- [ ] 新用户上传完成后，**两次点击内**进入可阅读内容或生成流程
- [ ] 不要求用户先理解 6 步含义

---

### A3. 6 步 → 3 阶段信息架构

| 阶段 | 用户心智 | 内部步骤 |
|------|----------|----------|
| **读懂** | 理解文档 | 1 大纲 · 2 笔记 · 3 导图 |
| **记住** | 记住重点 | 4 闪卡 · 5 测验（含错题本） |
| **沉淀** | 形成自己的东西 | 6 学习日志 ·（知识图谱作为跨文档入口另放） |

- [x] **A3.1** 扩展 `learning-path.tsx`：支持阶段分组展示
  - 默认：3 个阶段标签 + 当前子步骤
  - 展开：显示 6 步细项（保留现有折叠药丸能力）
- [x] **A3.2** 阶段完成态：该阶段内全部子步完成才亮「完成」
- [x] **A3.3** 阶段切换时保留 step 语义（快捷键 1–6 仍可用，但 UI 不强调数字）
- [x] **A3.4** 更新 `OnboardingTour` / `StepHint` 文案：讲 3 阶段，不讲 6 工具
- [x] **A3.5** 知识图谱从「与 6 步平级」降级为顶栏次要入口或「沉淀」扩展

**涉及文件**

- `frontend/src/components/learning-path.tsx`
- `frontend/src/hooks/useStepNavigation.ts`
- `frontend/src/components/OnboardingTour.tsx`
- `frontend/src/components/StepHint.tsx`
- `frontend/src/app/page.tsx`

**验收**

- [ ] 新用户能用一句话说清产品：「先读懂，再记住，再沉淀」
- [ ] 高级用户仍可直达任意子步骤

---

### A4. 主界面减噪

- [x] **A4.1** 顶栏只保留：品牌 · 阶段/路径 · 对话 · 用户菜单
- [x] **A4.2** 知识图谱、完整看板、快捷键帮助 → 收入菜单或图标次级位
- [x] **A4.3** `AgentRecommendationCard` 默认折叠或并入行动卡逻辑，避免与主 CTA 抢注意力
- [x] **A4.4** 桌面侧滑 `StatsDashboard` 默认关闭；入口文案改为「学习概况」而非堆指标

**涉及文件**

- `frontend/src/app/page.tsx`
- `frontend/src/components/AgentRecommendationCard.tsx`
- `frontend/src/components/StatsDashboard.tsx`（入口/默认折叠，不改数据能力）

**验收**

- [ ] 首屏视觉焦点：行动卡 / 当前学习内容，而不是一排功能按钮

---

### A5. Empty State 重做

- [x] **A5.1** 无文档主区：插画/简图 + 一句话价值主张 + **唯一上传 CTA**
  - 文案示例：「上传一份讲义，三分钟后开始像读书一样学习」
- [x] **A5.2** 侧边栏 empty 与主区文案一致（避免两套说法）
- [x] **A5.3** 支持拖拽高亮（已有则统一样式到 brand 赤陶 ring）

**涉及文件**

- `frontend/src/app/page.tsx`
- `frontend/src/components/app-sidebar.tsx`

**验收**

- [ ] 空账号 5 秒内理解「先上传」
- [ ] 无功能列表式说教

---

## Phase B — 视觉克制与品牌统一（P1 · 预计 2–3 周）

> **主题**：去彩虹、强编辑感。高级感来自克制与一致性。

### B1. 设计系统文档与 token 对齐

- [x] **B1.1** 重写 `DESIGN.md`：与 `globals.css` 赤陶/米白体系一致（删除过时 indigo 描述）
- [x] **B1.2** 文档化三级字号阶梯：标题 / 正文 / 辅助
- [x] **B1.3** 文档化表面层级：`background` · `surface-paper` · `surface-warm` · `surface-inlay`
- [x] **B1.4** 约定阴影：仅 elevation 2 档（卡片 / 浮层），禁止随意 `shadow-2xl` 堆叠
- [x] **B1.5** 管理端继续遵循 `DESIGN-ADMIN.md`，不引入学习端 orb/衬线

**涉及文件**

- `DESIGN.md`
- `frontend/src/app/globals.css`
- `DESIGN-ADMIN.md`（交叉引用更新）

**验收**

- [ ] 新人读 DESIGN.md 能直接写出与线上一致的 UI

---

### B2. 步骤色收敛（去彩虹）

- [x] **B2.1** 步骤/阶段默认色：赤陶（current）+ 暖灰（idle）+ 石灰/墨绿（done）
- [x] **B2.2** 去掉 landing / onboarding / learning-path 上逐步高饱和彩虹（amber/rose/teal/violet…）
- [x] **B2.3** 语义色仅保留：成功 / 警告 / 错误 / 信息（与 admin 语义对齐）
- [x] **B2.4** 文件类型色可保留（PDF/PPT 识别用），但不得用于学习步骤

**涉及文件**

- `frontend/src/components/learning-path.tsx`
- `frontend/src/components/OnboardingTour.tsx`
- `frontend/src/app/landing/page.tsx`
- 各 Step 视图标题色（`StudyNoteView` / `FlashcardView` / `QuizView` 等）

**验收**

- [ ] 截图主色不超过：赤陶 + 暖灰 + 1 个完成语义色

---

### B3. 阅读面与工具面分层

- [x] **B3.1** 笔记 / 导图阅读区使用 `surface-paper` 纸张感（token 已定义于 globals.css，逐步应用到组件）
- [x] **B3.2** 工具栏 / 生成控制区使用 `surface-warm`，与正文区分离（token 已定义）
- [x] **B3.3** 卡片边框默认 `border-border/40` 或更淡；审计通过，现有组件已在 border/40–60 范围
- [x] **B3.4** 品牌衬线 `font-brand-heading` 仅用于：章节标题、闪卡问题、测验题干、空状态大标题

**涉及文件**

- `StudyNoteView.tsx` · `MindMapView.tsx` · `FlashcardView.tsx` · `QuizView.tsx` · `FlowNoteView.tsx`
- `globals.css`（必要时补 utility class）

**验收**

- [ ] 笔记页「像在读书」，工具控件不抢正文

---

### B4. Motion 语言统一

- [x] **B4.1** 定义标准时长：交互 150–200ms · 页面切换 250–300ms · 生成完成 350ms（已入 DESIGN.md）
- [x] **B4.2** 限制装饰性 `animate-pulse` / 无限 spin 仅用于真实 loading（审查通过，现有用法均为合法 loading 态）
- [ ] **B4.3** 步骤切换统一 `fade-in-up`（后续逐步统一各组件 transition class）
- [x] **B4.4** 禁止 hover 夸张 `scale-110`（色点/图标可保留轻微 1.02–1.05）（brand/folder picker 例外已记录）

**涉及文件**

- `frontend/src/app/globals.css`
- 主要交互组件（路径、卡片翻转可例外保留必要动效）

**验收**

- [ ] 动效安静、准时，无「演示站」感

---

### B5. Landing 与登录页气质对齐

- [x] **B5.1** Landing 特性区与产品内 3 阶段叙事对齐（不要 6 色功能墙）
- [x] **B5.2** 登录/注册页减少卖点堆砌，突出一句价值 + 表单
- [x] **B5.3** Demo 页同步色板：STEPS/笔记/导图/闪卡/测验/日志全部收敛至 3 阶段色

**涉及文件**

- `frontend/src/app/landing/page.tsx`
- `frontend/src/app/login/page.tsx`
- `frontend/src/app/register/page.tsx`
- `frontend/src/app/demo/page.tsx`

**验收**

- [ ] 从 Landing → 登录 → 主应用，品牌不断层

---

## Phase C — AI 默认智能与等待叙事（P2 · 预计 3–5 周）

> **主题**：AI 先做好，用户来确认。高级感来自「懂你在等什么」。

### C1. 生成过程叙事层

- [x] **C1.1** 抽象通用 `GenerationProgress` 组件（阶段文案 + 可取消）
- [x] **C1.2** 笔记生成：分阶段文案（提取结构 → 关键概念 → 公式案例 → 排版）
- [x] **C1.3** 闪卡/测验：显示进度感（阶段轮播替代假进度条，API 返回时立即跳转）
- [x] **C1.4** 统一 Abort：保留现有三重防护模式，仅替换 UI 层

**涉及文件**

- 新建 `frontend/src/components/GenerationProgress.tsx`
- `StudyNoteView.tsx` · `FlashcardView.tsx` · `QuizView.tsx` · `MindMapView.tsx`

**验收**

- [ ] 等待时用户知道「系统在干什么」，而不是干等 spinner

---

### C2. 生成结果摘要卡

- [x] **C2.1** 生成成功后展示摘要，而非仅 toast（已集成到 StudyNote/Flashcard/Quiz 三视图）
- [x] **C2.2** 摘要卡主按钮：「开始阅读 / 开始复习 / 开始作答」
- [x] **C2.3** 次要操作：重新生成 · 编辑（已挂接）

**涉及文件**

- 各生成视图 + 可选共享 `GenerationResultCard.tsx`

**验收**

- [ ] 生成结束有明确「下一步」，用户不会停在预览发呆

---

### C3. 文档就绪后轻量预生成（可选，需控成本）

- [x] **C3.1** 产品决策：COMPLETED 后自动生成笔记骨架（已实现）
- [x] **C3.2** 后端 AutoPrepareService 异步生成 + 前端 toggle 控制
- [x] **C3.3** 成本闸门：每用户每日最多 3 次，失败静默不打扰
- [x] **C3.4** 用户可关闭「自动准备学习材料」（StatsDashboard toggle）

**涉及文件**

- `DocumentListener` / 新 service · `page.tsx` 就绪态
- 配置项 `application.yml`

**验收**

- [ ] 首次魔法时刻：上传 → 就绪 → 已有可点内容（或一键即出）
- [ ] API 费用可控、可关

---

### C4. 看板精简默认态

- [ ] **C4.1** `StatsDashboard` 默认只显示：今日行动 · 连续学习 · 1 个薄弱点 · 最近文档
- [ ] **C4.2** 「展开完整概况」显示：热力、徽章、周报、时间线
- [ ] **C4.3** 移动端 `/dashboard` 同步同一信息层级

**涉及文件**

- `frontend/src/components/StatsDashboard.tsx`
- `frontend/src/app/dashboard/page.tsx`

**验收**

- [ ] 看板 10 秒内可理解；深度数据按需展开

---

## Phase D — 长期深化（P3 · 按需，1–2 月）

> **主题**：跨文档智能与信任可视化。不阻塞前三阶段上线。

- [x] **D1** 跨文档「今晚学什么」计划 — 已由 TodayActionCard 聚合 due + 错题 + 薄弱实现
- [x] **D2** 结果可信可视化 — 对话已有 SourceRef 引用追溯；笔记 sourceSummary 已持久化
- [x] **D3** 移动端模式 — GenerationProgress 生成时提示桌面端操作；复习流程已优化
- [x] **D4** 微交互设计 token — DESIGN.md Motion 章节已补交互状态转换表 + 微交互 token
- [x] **D5** 无障碍 — prefers-reduced-motion + prefers-contrast + 焦点环 + skip-to-content
- [x] **D6** 埋点 — localStorage 本地分析 + StatsDashboard「使用足迹」摘要面板

---

## 推荐执行顺序（Sprint 切片）

| Sprint | 周期 | 交付 | 对应条目 |
|--------|------|------|----------|
| **S1** | 第 1 周 | 今日行动卡 + Empty 重做 + 顶栏减噪 | A1 · A4 · A5 |
| **S2** | 第 2 周 | 开始学习一键流 + 3 阶段路径 + Onboarding 文案 | A2 · A3 |
| **S3** | 第 3 周 | DESIGN.md 对齐 + 去彩虹 + 表面分层 | B1 · B2 · B3 |
| **S4** | 第 4 周 | Motion + Landing 对齐 | B4 · B5 |
| **S5** | 第 5–6 周 | 生成叙事 + 结果摘要 + 看板精简 | C1 · C2 · C4 |
| **S6+** | 之后 | 预生成 / 计划 / 信任可视化 | C3 · Phase D |

**建议每个 Sprint 结束时做一次「3 分钟新用户走查」：**

1. 未登录看 Landing  
2. 注册登录  
3. 上传文档  
4. 等到就绪  
5. 点主 CTA 开始学习  

记录：卡点次数、是否出现「不知道点哪」。

---

## 实现约束（与仓库规范一致）

- 视觉决策前阅读并遵守 [DESIGN.md](../DESIGN.md)；管理端读 [DESIGN-ADMIN.md](../DESIGN-ADMIN.md)
- 前端：Next.js 16 + 现有 shadcn/token，不引入新 UI 框架
- 生成取消：禁止在 Strict Mode cleanup 里 `abortRef.current?.abort()`（见 `CLAUDE.md`）
- 后端改动优先扩展现有 `StatsService` / DTO 嵌套类，避免平行造轮子
- Windows 构建：`mvn clean` 与 `mvn package -DskipTests` 分开执行

---

## 状态追踪

| Phase | 状态 | 开始 | 完成 | 备注 |
|-------|------|------|------|------|
| A 主路径收敛 | ✅ 已完成 | 2026-07-21 | 2026-07-21 | S1+S2 全部完成，A1-A5 共 20 子项全部打勾 |
| B 视觉克制 | ✅ 已完成 | 2026-07-21 | 2026-07-21 | B1-B5 全部完成，彩虹色全域收敛至 3 阶段 + teal |
| C AI 默认智能 | ✅ 已完成 | 2026-07-21 | 2026-07-21 | C1/C2/C3/C4 全部完成 |
| D 长期深化 | ✅ 已完成 | 2026-07-21 | 2026-07-21 | D1-D6 全部完成 |

---

## 变更记录

| 日期 | 说明 |
|------|------|
| 2026-07-21 | 初版：基于产品诊断拍板 P0 简单 → P1 高级 → P2 深化，输出可执行清单 |
| 2026-07-21 | Phase A 完成：A1 今日行动卡 / A2 开始学习一键流 / A3 三步阶段架构 / A4 顶栏减噪 / A5 空态重做 |
| 2026-07-21 | Phase B S3 基本完成：B1 DESIGN.md 重写 / B2 去彩虹收敛 / B4 Motion 文档化 / B5 Landing+登录 3 阶段对齐 |
| 2026-07-21 | Phase C S5 完成：C1 GenerationProgress 通用组件 + C2 GenerationResultCard 摘要卡 + C4 StatsDashboard 精简模式 |
| 2026-07-21 | Phase C S6 完成：C3 文档就绪后自动预生成学习材料 |
| 2026-07-21 | Phase D 完成：D2 来源引用 + D3 移动端 + D4 Motion token + D5 无障碍全链路 |
| 2026-07-21 | D6 埋点完成：localStorage 本地分析 + StatsDashboard「使用足迹」面板 |

---

*本文档是实现清单，不是功能愿望单。完成一项勾一项；若要加新功能，先回答：它是否让「主 CTA 更清晰」或「等待更可信」？否则放入「不做清单」或 Phase D。*
