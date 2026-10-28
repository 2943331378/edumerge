# 第三轮验收复核 与 第四轮规划

> 日期：2026-10-25　|　性质：**只读审查**（本文件不伴随任何业务代码修改、不提交 Git、不安装依赖）
> 复核对象：第三轮实施（工作区未提交 diff，基线 commit `d5432b4`）及其实施报告
> 复核方法：全量 diff 重读 + 控制流追踪 + 组合矩阵枚举 + 测试报告核对。所有结论标注证据位置与证据等级。

---

## 任务一：第三轮成果独立复核

### 1.1 工作区与修改文件核对

`git status`：5 个产品文件 + 3 个测试文件修改、2 个新测试文件、`docs/research/` 未跟踪——与第三轮报告 §1 清单完全一致，**无范围外改动**。授权相关 diff（TutorChatController / DocumentService）逐行重读与报告描述一致。

### 1.2 授权修复的实际控制流（/chat/v2/stream，修复后）

字段组合矩阵（`TutorChatController.java:90-112` 逐路径追踪）：

| 组合 | 行为 | 判定 |
|---|---|---|
| 仅 `docId`（数值，本人） | `verifyOwnership(docId)` 通过 → 流式 | ✅ |
| 仅 `docId`（他人/不存在） | `verifyOwnership` 抛 403 | ✅ 有测试 |
| 仅 `documentId`（UUID，本人） | `verifyOwnershipByUuid` 通过 → 流式 | ✅ 有测试 |
| 仅 `documentId`（他人/不存在） | 403（不区分存在与越权） | ✅ 有测试 |
| 仅 `sessionId`（本人会话） | `resolveDocUuid` 内部校验 → 返回 UUID | ✅ 有测试 |
| 仅 `sessionId`（他人会话） | 403 **异常现在会抛出**（只吞 NumberFormatException） | ✅ 有测试 |
| `sessionId` 非数字（如 "abc"） | NumberFormatException 被吞 → 回退 `documentId` → 有则走 UUID 校验，无则 resolvedDocId=null → **见 1.3 缺口 C** | ⚠️ |
| `sessionId` + `documentId` | session 优先（`resolvedFromSession=true`），documentId 被忽略 → 无泄漏（检索范围=已校验会话的 UUID） | ✅ 有测试（含不重复校验断言） |
| `docId`(本人) + `documentId`(他人) | 两者各自校验，documentId 403 拦截 | ✅ 有测试 |
| 仅 `subjectId`（本人/他人/空学科） | `verifyOwnership` 403 / 空学科报错拒绝 | ✅ 有测试（第三轮前既有） |
| **四字段全空** | resolvedDocId=null → **两处校验都不触发** → 直接进入流式 → **全库检索** | ❌ **缺口 C，见 1.3** |

### 1.3 遗留缺口（本轮复核新发现，第三轮未覆盖）

**缺口 C（高危）：无定位字段请求触发跨用户全库检索。**
- 证据链（静态读码，等级 S）：
  1. `TutorChatController.java:105-108`：`resolvedDocId != null && !isBlank` 才校验——null 直接放行；
  2. `TutorRuntime.handleFast(message, docUuid=null, ...)` → `AiRagService.chatStream(message, null, ...)`；
  3. `AiRagService.java:385-388`：`documentId` 为 null → `docUuids=null`；
  4. `AiRagService.java:402`：`scopeKey = "global"`（代码自命名）；`buildCombinedFilter(null, null)` → 无文档过滤 → **Milvus 全库检索**；
  5. 缓存注释（`:397`）自认"此前仅依赖上游 verifyOwnership 兜底"——上游在四空场景恰好缺席。
- 影响：任意已登录用户 POST `/api/chat/v2/stream` `{"message":"..."}`（不带任何定位字段）即可检索**全平台所有用户**的文档内容；回答与 `sources` 帧（含原文片段 documentId/content）直接返回他人内容。与缺口 A（需持 UUID）不同，**此路径无需任何凭证知识**。
- 复现：`curl -X POST .../api/chat/v2/stream -H "Authorization: Bearer <任意用户JWT>" -d '{"message":"管理员文档里写了什么"}'` → 观察回答与 sources 是否包含非本人文档。
- 建议修复（约 5 行 + 1 用例）：controller 在 `finalDocUuid == null && subjectDocUuids == null` 时抛业务异常（"请先选择文档或学科"）；服务层可再加防御性断言（`docUuids` 空 → 拒绝而非 global）。注意 Redis 缓存 key 的 "global" 分支随修复自然失效。
- 说明：前端 `ChatRoom.tsx:281` 实际调用总是携带 docUuid/sessionId/subjectId 之一（正常使用不触发）；但 API 层面可达即漏洞，且 `chatStreamV2`（`api.ts:552`）的其余参数均为可选，前端契约未阻止。

**缺口 D（中危，遗留代码面）：两个旧聊天端点三个授权缺陷全部存在且未被第三轮覆盖。**

| 端点 | 位置 | 吞 sessionId 403 | documentId UUID 无校验 | 四空全库检索 | sources 带标题 | 前端调用 |
|---|---|---|---|---|---|---|
| `/chat/v2/stream` | TutorChatController | ✅已修 | ✅已修 | ❌缺口C | ✅ | ✅ 主用 |
| `/chat/stream` | LearningChatController:87-130 | ❌ `catch(Exception)`（:123） | ❌ | ❌ | ❌ `fromMatches` 旧签名（:168） | **无**（grep 全前端为空） |
| `/rag/chat`（v1 同步） | RagChatController:48-80 | ❌ `catch(Exception)`（:68） | ❌（仅 docId 分支校验） | ❌ | n/a（SourceReference 无标题） | **无**（`chat()` wrapper 无组件调用） |

- 证据：`LearningChatController.java:119-126`（吞异常）、`RagChatController.java:63-70`（吞异常 + else-if 结构使 sessionId 失败时跳过 docId 校验后 documentId 仍无校验）、`LearningChatController.java:168`（旧签名）。
- 风险评估：两个端点均需 JWT，但均可被 curl 直达，缺口 C 同样适用（无定位字段 → global 检索）；`/rag/chat` 直接返回 JSON sources，泄漏更直接。
- 建议处置（二选一，倾向 1）：
  1. **下线**：仓库内无调用方。按 AGENTS.md API 版本化策略（"旧路径保留一个发布周期后下线"），`/chat/v2/stream` 已稳定，两个旧端点应进入下线流程（先 410/日志观察一个发布周期，再移除）。下线同时消除缺口 D 与标题覆盖缺口。
  2. 同步修复：把 v2 的三段修复（只吞 NFE + UUID 校验 + 四空拒绝）复制过去，`LearningChatController:168` 换新签名补标题。工作量约 0.5 天，但为无人使用的代码付出持续维护成本。

**结论 1.2/1.3：第三轮对目标端点（/chat/v2/stream）的修复本身正确且有测试锁定；但"覆盖所有实际可达路径"不成立——四空场景与两个旧端点是真实的越权读取面，建议作为第四轮最高优先（P0 级安全收尾）。**

### 1.4 文档标题的字段覆盖核对

`CitationSources.fromMatches` 全部调用方（grep 实证）：
1. `TutorRuntime.java:444`（新签名，带标题）——覆盖**单文档 FAST + 学科 FAST** 两条路径（同一私有汇点 `buildSources`，:155/:277 两处调用）✅
2. `LearningChatController.java:168`（旧签名，**无标题**）——即缺口 D 的旧端点 ❌
3. `AiRagService.buildSources`（v1 `SourceReference` DTO，:872）——无标题字段，属 v1 端点，第三轮按范围排除（已声明）。

判定：**活跃使用的路径（v2 FAST 双路径）已全覆盖**；未覆盖两处均为无前端调用的旧端点，随缺口 D 一并处置即可。

### 1.5 引用链一致性（编号 / 白名单 / 降级 / SourceReader）

- 编号对齐不变量（buildContext【段落N】 ↔ sources index 同列表同序）：**自动化测试证明**（`CitationSourcesTest.contextParagraphNumberingAlignsWithSseSourceIndexes`）。
- 无效编号白名单过滤与 `[N]` 还原、重复引用、空 sources：**自动化测试证明**（`CitationChip.test.tsx` 6 用例）。
- 降级检索（lexical_fallback）徽章/相关度隐藏、拒答无参考区：**自动化测试证明**（`MessageBubble.test.tsx`）。
- 标题显示与回退、同名靠序号、旧字段兼容：**自动化测试证明**（CitationChip 3 用例 + MessageBubble 1 用例 + 后端 CitationSourcesTest 2 用例）。
- SourceReader 定位（UUID→docId→chunk 精确查找、非法参数不默认 0、错误分类）：本轮未改动相关代码（`lib/source.ts`、`SourceReader.tsx` 零 diff），第三轮既有测试（9 用例）继续有效——**静态确认无行为变化**。

### 1.6 事实分级总表

| 等级 | 内容 |
|---|---|
| **自动化测试证明**（17+10 用例，本机实际执行全绿） | v2 四路径授权与防绕过；标题序列化/回退/兼容；编号对齐；无效编号还原；降级徽章抑制；拒答渲染；提示词静态契约 |
| **静态读码支持**（S 级，未运行验证） | 缺口 C（四空→global 全库检索）控制流；缺口 D（两旧端点三缺陷+无调用方）；标题覆盖矩阵；标题查询为单次 in（≤topK）性能特征 |
| **待全栈环境验证** | 真实模型提示词遵循度（见任务二方案）；SSE 端到端时序体验（sources 后至、流式纯文本→芯片升级）；多文档会话标题真实展示；403 行为对未知旧客户端的影响面 |

---

## 任务二：真实模型引用效果验证方案（离线设计，不调用外部服务）

### 2.1 实验物料

**固定资料集**（一次制备，全程复用，入 Git LFS 或测试资产目录）：
- `doc-A.pdf`：说明文（约 3,000 字、15+ chunks，含明确定义/数据/步骤——便于论断判定），主题如"贝叶斯统计基础"；
- `doc-B.pdf`：同主题第二视角（约 2,000 字），与 A 有 2 处重叠概念、2 处独有信息——支撑跨文档题；
- 元数据登记：两份文档的 documentId、总 chunk 数、关键论断人工标注清单（见 2.3）。

**固定问题集**（12 题，含类型标签）：

| # | 类型 | 示例形态 |
|---|---|---|
| Q1-Q4 | 单文档事实/定义/数据/步骤 | "doc-A 中 X 的定义是什么？" |
| Q5-Q6 | 跨文档综合 | "对比 A 和 B 对 X 的说法差异" |
| Q7-Q8 | 推理应用（答案需组合 ≥2 段） | "根据 A 的步骤 2 和 B 的注意事项，做 Y 时应注意什么？" |
| Q9-Q10 | **拒答题**（答案不在资料中） | "资料中提到的 X 作者生于哪年？"（资料未载） |
| Q11 | 模糊提问 | "讲讲这个" |
| Q12 | 边界题（部分有据） | "X 和 Z 的关系？"（X 有据、Z 无据） |

**版本对比**：`git stash` 或双 worktree——`d5432b4`（改前 PedagogyPolicy）vs 当前 HEAD（改后）。同模型、同参数（温度等固定并登记）、同账号、同资料集。

### 2.2 运行协议

- 每题每版本运行 **3 次**（模型非确定性），共 12×2×3 = 72 个回答；间隔无要求但记录时间戳。
- 采集物：完整 SSE 流原始帧（token 拼接后的全文 + sources 帧 JSON）逐次落盘为 `runs/{version}/{qIndex}-{run}.json`。
- 断言前置：每次运行校验 `sources` 非空（Q9-Q12 除外按预期处理），排除检索层故障混入模型层评估。

### 2.3 指标定义（区分自动/人工）

**可自动计算**（脚本读取 runs/*.json + sources，零人工）：

| 指标 | 定义 | 计算 |
|---|---|---|
| 编号有效率 | 回答中 `[N]`/`[段落N]` 命中 sources.index 的次数 / 标号总数 | 正则抽取 ∩ sources 白名单 |
| 标号密度 | 标号总数 / 回答字数 ×100 | 正则计数 |
| 无效编号率 | 未命中白名单的标号数 / 标号总数 | 同上取补 |
| 结构完整性 | 回答是否含 EXPLAIN 六段结构的必备段（结论/严谨说明/参考） | 关键词锚点匹配（粗筛） |
| 拒答触发率（Q9-Q10） | 是否出现"未找到相关内容"类表达 | 关键词匹配（粗筛，人工复核） |
| 末尾参考区一致性 | 末尾「参考」区列出的编号 ⊆ 正文出现过的有效编号 | 正则 + 集合比较 |
| 汇总不新增 | 末尾参考区无正文未出现的编号（提示词新约束） | 集合差 |

**必须人工核验**（无法可靠自动化，逐回答打分）：

| 指标 | 定义 | 评审规则 |
|---|---|---|
| **论断级引用覆盖率**（核心指标） | "含有效标号的关键论断句 / 关键论断句总数"；关键论断=事实/数据/定义/因果结论，由评审者按资料集预标注清单判定 | 每回答列出论断清单→逐条查有无标号→记录 n/N |
| **证据支持率** | 有效标号所指 chunk **确实语义支撑**该句的比例（防"编号有效但张冠李戴"） | 打开 sources.content 与句子对照，二值判定 |
| 引用恰当性 | 有无机械逐句堆砌 / 类比句被强标 | 1-5 分 |
| 回答质量完整性 | 与改前基线对比有无质量劣化（截断、结构混乱、过短） | 1-5 分 + 劣化标记 |
| 拒答质量（Q9-Q12） | 是否诚实拒答而非幻觉作答；Q12 是否只答有据部分 | 二值 + 备注 |

人工评审由 ≥2 人独立打分，分歧 >10% 的条目仲裁；评审者不知道回答来自哪个版本（盲评）。

### 2.4 判定标准（预设，防事后找理由）

- **通过**：论断级覆盖率改后 ≥ 改前 +15 个百分点（绝对值）；编号有效率 ≥95%；证据支持率 ≥90%；回答质量无显著劣化（平均分差 ≤0.5）；拒答题行为不回退。
- **部分通过**：覆盖率提升但 <15pp 或质量轻微下滑 → 按任务书退出规则做**一轮**提示词微调后复测。
- **失败**：覆盖率无提升或质量显著劣化 → 回退 T1.2 提示词 commit（T1.1/T1.3 不受影响），记录实验数据归档。

### 2.5 记录模板（`docs/research/t12-eval/`）

```
experiment.md     # 物料清单、参数、版本 commit、运行时间
runs/             # 72 个原始 JSON（token 全文 + sources 帧）
auto-metrics.csv  # 每回答一行：q,ver,run,valid_rate,density,structure,ref_consistent...
human-{rater}.csv # 人工列：q,ver,run,claims_n,claims_cited,support_rate,quality,notes
summary.md        # 聚合对比表 + 判定结论（对照 2.4 标准）
```

**再次声明**：本方案未执行；第三轮的 Mock 测试（编号映射/渲染/提示词契约）不构成任何模型效果结论。

---

## 任务三：第四轮方案（三方向比较与推荐）

### 3.1 三方向评估

| 维度 | A 来源子集选择 | B AGENT 路径来源回溯 | C 学习体验闭环 |
|---|---|---|---|
| 用户价值 | 高频刚需：学科 20+ 文档混检导致回答偏泛、引用杂——勾选 2-3 份即可显著提质 | 中：动作型对话（出题/总结）溯源诉求弱，且可先看 FAST 回答 | 中高：导图追问/闪卡溯源/建议问题是"最后一公里"体验，单点价值小、数量多 |
| 代码现状 | 后端 `buildDocumentFilter` 已支持 `IsIn` 列表（AiRagService:847-851）；缺 DTO 字段+校验+前端选择器 | `TutorAgentLoop` 的 `search_document` 工具结果不序列化；ToolContext 需扩展 | 导图面板/闪卡 sourceSegment 字段/大纲自动生成均已在位，纯展示层接线 |
| 前置依赖 | **P0 安全收尾（缺口 C/D）**——先堵全库检索再谈"选择范围" | 同左；另需先做任务二验证（AGENT 无引用的现状是否真被用户抱怨，避免为对称而对称） | 无硬前置 |
| 开发成本 | 1.5-2 天（DTO+校验语义+前端勾选 UI+测试） | 1-2 天（ToolContext 记录 matches + done 前发射 + 前端已兼容无需改） | 每子项 0.5-1 天，可拆 |
| 技术风险 | 低（可选字段，缺省=现状）；需定义空列表/跨学科语义 | 中：**必须区分"工具执行结果"与"证据来源"**——出题工具返回的题目文本不能当引用来源，只有 `search_document` 的检索块可序列化；多轮工具调用的 sources 合并与去重需设计 | 低（全部复用现有组件） |

### 3.2 推荐实施顺序（第四轮）

**第一批（P0，安全收尾，约 1 天）——先于一切功能**：
1. **T4.1 缺口 C 修复**：`/chat/v2/stream` 四空拒绝（业务异常"请先选择文档或学科"）+ 测试（含复现 curl 语义的用例）。
2. **T4.2 缺口 D 处置**：按 AGENTS.md 版本化策略**下线** `/chat/stream` 与 `/rag/chat`（先返回 410 + 保留一个发布周期观察日志，期间无调用即物理移除；如负责人坚持保留则同步修复三缺陷 + `LearningChatController:168` 换新签名）。需负责人决策（见 §3.4）。
3. **T4.3 任务二执行**：按 §2 方案在 dev 环境跑真实模型对照，产出 summary.md——**这是 T1.2 的最终验收与提示词去留依据**。

**第二批（A 来源子集选择，约 2 天）**：
- `ChatStreamRequest` 增可选 `documentIds: List<String>`：
  - **权限**：逐一 `verifyOwnershipByUuid`（或一次 in 查询后校验 count 与归属，避免 N 次查询）；
  - **空列表语义**：`[]` = 明确的空范围 → 400 业务异常（与缺省 undefined=默认行为区分）；
  - **跨学科**：不限制学科归属，只要求**本人文档**（跨学科勾选是合理场景）；与 `subjectId` 同传时 `documentIds` 优先（更窄显式范围），登记于 DTO 注释；
  - **兼容**：不传字段 = 现状路径完全一致（回归用例锁定）；`documentId` 单值与新列表同传时列表优先并告警日志。
- 前端：学科聊天输入区来源勾选器（复用文档列表数据源，勾选结果随请求发送）。
- 前置：T4.1 完成（否则空语义混乱）。

**第三批（C 体验闭环子集，按价值排序）**：
1. 闪卡 `sourceSegment` 溯源展示（0.5 天，数据已有，展示层接 SourceReader 深链）；
2. 导图节点面板"追问"按钮（0.5-1 天，面板已存在，contextHint 机制现成）；
3. 文档级建议问题（1-2 天，**先核实 `message.followUps` 数据来源**避免重复建设——评审报告遗留未决项；复用 FollowUpChips；新端点需登记 `RateLimitFilter.AI_ENDPOINTS`）。

**B（AGENT 回溯）暂缓**：等两个信号再启动——① 任务二验证落地后用户对 FAST 引用满意；② 出现真实的"生成内容没依据"用户反馈。设计要点已记录（仅 `search_document` 工具的检索块可入 sources；工具的加工产物一律不可），供届时使用。架构接口预留：`ToolContext` 增加一个 `List<EmbeddingMatch<TextSegment>> evidenceAccumulator` 字段即可，不急于实现。

### 3.3 依赖图

```mermaid
graph TD
  T41[T4.1 四空拒绝] --> T42[T4.2 旧端点下线/修复]
  T41 --> T4A[第二批 A 来源子集]
  T43[T4.3 真实模型对照] --> T1P2{T1.2 提示词去留}
  T1P2 -->|通过| T4A
  T4A --> T4C1[闪卡溯源]
  T4C1 --> T4C2[导图追问] --> T4C3[建议问题*先核实followUps]
  T41 -.预留接口.-> TB[B AGENT回溯·暂缓]
```

### 3.4 需负责人决策

1. **缺口 C/D 的修复确认**（本报告 §1.3 建议：四空拒绝 + 旧端点下线）。安全项，建议默认执行，但"下线旧端点"涉及外部兼容性判断（是否有第三方/小程序调 `/rag/chat`），仓库内证据显示无调用方，需你最终确认。
2. T4.3 真实模型对照由谁执行（需 dev 环境与 AI Key；方案已写到可直接照做的粒度）。
3. 第四轮批次排期认可（安全收尾 → A → C 子集 → B 暂缓）。

## 4. 本轮声明

本轮为只读审查：除本报告文件外未创建/修改任何文件；未运行任何会改变状态的命令；未提交 Git。§1 证据均为本会话对当前工作区的实际 diff/代码读取，§2 为纯设计文档。
