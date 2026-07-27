# EduMerge 项目长期记忆

## 用户偏好 / 项目约定
- **禁止修改 `CLAUDE.md`**：用户将其视为自有文件。任何情况下不要重写/覆盖它；确有必要改动前必须先征求同意。（2026-07-24 教训）
- 用户偏好「务实简洁」交付，不爱被追问个人信息；直接给产物即可。

## 重要规划文档（docs/）
- `CHAT-TUTOR-OPTIMIZATION-PLAN.md`：AI 对话升级为「Merge 导师工作台」，双速路径(Fast RAG + Tutor Agent Loop)+5模式+SSE v2。状态：Phase 0–4 全部 P0/P1 完成，Phase 5 为 P2 按需(Hybrid检索/规划模式/语音)。遗留：确认卡片触发问题(DeepSeek 调完只读工具后不主动调生成类工具)。
- `EXAM-MODE-OPTIMIZATION-PLAN.md`：考公/考研应试模式，双模式 UNDERSTAND/EXAM + exam_track 分类 + 章节覆盖生成引擎(按章出 15-30 题)。状态：Phase 1 已实施(32 文件/feat/exam-mode-phase1)，已与 Tutor Agent 对接。下一步 Phase 2(AnswerVerifier + 今日任务 + 限流)。
- 两方案关系：CHAT-TUTOR 的 Agent 工具(generate_quiz/cards/note)调用 EXAM-MODE 的 ChapterGenerateService/SectionCoverageService；章节约束检索复用 startChunk/endChunk。
- 关联附件：`TUTOR-PRODUCT-SPEC.md`(产品稿+线框+评审清单)、`prototypes/merge-tutor-preview.html`(可点原型)。
- ⚠️ 缺失：两方案反复引用的 `docs/Agent_Architecture_Proposal.md` 在 docs/ 下不存在；`docs/ai-prompts.md` 也未创建(EXAM 标 Phase 2)。需确认前者是丢失还是已并入别处。

## 技术踩坑
- **Mermaid 11.x sequenceDiagram 半角分号致命**：消息/Note 文本（`A->>B: 文本`、`Note over A,B: 文本`）里的半角分号 `;` 会触发 "Syntax error in text" 导致渲染崩溃；**双引号/单引号均无法保护**，`&lt;`/`&gt;` HTML 实体反而触发新错误。唯一解法：替换成全角分号 `；`。前端 `MermaidDiagram.tsx` 的 `sanitizeMermaid` 步骤6 已兜底（所有 mermaid 出口统一经过它）。尖括号 `<>`、括号 `()`、裸 `&` 可正常裸用，无需转义。排查 mermaid 渲染失败须用 mermaid.parse 实测定位致命字符，勿凭直觉。
