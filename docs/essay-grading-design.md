# 主观题批改(EssayGrader)设计文档

> 来源: 考研教师视角评估 P0 项 —「简答/论述通用批改」
> 目标: 补上平台最大的教学缺口 — 主观题训练(简答/论述/分析题)
> 范围: 通用批改(采分点核对 + 逐段批注 + 分档评分 + 参考要点), 不区分赛道(后续迭代再赛道化)

## 1. 用户流程

```
错题本旁边点「主观题练习」 → EssayView
  ├─ 列表模式: 历史批改记录(题目 + 分数), 顶部「新建练习」
  └─ 练习模式:
      ① 题目: 自拟(textarea) 或 「AI 生成题目」(基于文档)
      ② 作答: textarea, 显示字数, ≥20 字可提交
      ③ 提交批改: 阶段叙事 loading → 批改报告
      ④ 报告: 评分 / 采分点核对(FULL/PARTIAL/MISSED) / 逐段批注 / 亮点 / 不足 / 建议 / 参考要点
      ⑤ 历史落库, 可再次「新建练习」或删除记录
```

## 2. 数据库(migration_008_essay_grading.sql)

```sql
CREATE TABLE IF NOT EXISTS essay_submissions (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '用户ID',
    doc_id BIGINT NOT NULL COMMENT '关联文档ID',
    question TEXT COMMENT '题目内容',
    answer TEXT COMMENT '学生作答',
    score INT DEFAULT NULL COMMENT '批改评分 0-100',
    feedback_json JSON COMMENT '批改结果JSON',
    source_segment VARCHAR(1000) COMMENT '题目溯源片段',
    section_id VARCHAR(64) DEFAULT NULL COMMENT '大纲节点id',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    deleted TINYINT DEFAULT 0,
    INDEX idx_essay_doc (doc_id),
    INDEX idx_essay_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='主观题批改记录';
```

## 3. API 契约

| 方法 | 路径 | 请求 | 响应 |
|---|---|---|---|
| POST | /essays/generate-question | {docId, docUuid?, sessionId?, sectionContext?, startChunk?, endChunk?} | Result<{question, sourceSegment}> |
| POST | /essays/grade | {docId, docUuid?, sessionId?, question, answer, sectionContext?, startChunk?, endChunk?} | Result<EssayGradeResponse> |
| GET | /essays?docId= | - | Result<EssayGradeResponse[]> (列表, answer 截断 2000 字) |
| DELETE | /essays/{id} | - | Result<Void> |

EssayGradeResponse: `{id, docId, question, answer, score, feedback: EssayFeedback, sourceSegment, sectionId, createdAt}`

EssayFeedback JSON(落库 feedback_json, 前端解析渲染):
```json
{
  "score": 82,
  "pointCheck": [{"point":"...", "status":"FULL|PARTIAL|MISSED", "note":"..."}],
  "paragraphComments": [{"quote":"...", "comment":"..."}],
  "strengths": ["..."],
  "weaknesses": ["..."],
  "suggestions": ["..."],
  "referenceAnswer": "..."
}
```

校验: question 必填 5-500 字; answer 必填 20-8000 字; 所有权校验 documentService.verifyOwnership。

## 4. 后端实现要点

- 新建 `entity/EssaySubmission.java` + `mapper/EssaySubmissionMapper.java`(仿 Quiz/QuizMapper, @TableLogic deleted)
- 新建 `ai/AiEssayGraderGenerator.java` extends `AiGeneratorBase`:
  - `@Autowired @Qualifier("contentChatModel") ChatModel` (仿 AiQuizGenerator)
  - `generateQuestion(docId, docUuid, sectionContext, startChunk, endChunk)` → Map{question, sourceSegment}:
    - 上下文: startChunk/endChunk 有值 → buildContextFromRange(docId, startChunk, endChunk);否则 retrieveTopChunks(docUuid, 12, "核心概念 定义 原理 论述要点 应用 采分点") + buildContext
    - Prompt: 命题专家出 1 道简答/论述题,要求: 考察深度理解而非记忆; 题干 ≤120 字; 隐含 4-8 个采分点; 返回 JSON {question, points: [...]} (points 仅供内部对齐, 不展示)
    - sourceSegment = 检索结果第一块文本截断 500 字
  - `grade(...)` → EssayFeedback:
    - 上下文同上 (12 块)
    - System prompt(核心):
      ```
      你是「EduMerge 阅卷导师」,一位严苛而公正的研究生入学考试阅卷教师。
      基于参考材料批改学生的简答/论述题。严格基于材料,严禁编造材料外的采分点。

      # 参考材料
      【片段1】...
      【片段N】...

      # 学生作答
      {answer}

      # 批改要求
      1. 采分点核对: 从参考材料中提炼本题应覆盖的采分点(4-8 个), 逐个判断:
         FULL=完整覆盖且准确; PARTIAL=部分覆盖或表述含糊; MISSED=完全未涉及
      2. 逐段批注: 对作答按段落引用原文给出针对性评语(2-5 条)
      3. 评分: 0-100, 以采分点覆盖率为核心, 结构逻辑为次要; 不因字数多给分
      4. 亮点 2-4 条, 不足 2-4 条, 改进建议 2-4 条(可执行、具体)
      5. 参考要点: 基于材料的完整答题要点, 阅卷采分点风格, 300 字以内

      # 输出
      仅输出合法 JSON, 不要 markdown 包裹:
      {"score": 82, "pointCheck": [...], "paragraphComments": [...], "strengths": [...], "weaknesses": [...], "suggestions": [...], "referenceAnswer": "..."}

      # 铁律
      - 材料未覆盖的内容不纳入采分点
      - 学生作答完全跑题 → 评分 ≤30 并明确指出
      - 评分客观, 每档 10 分制递进
      ```
    - UserMessage: 题目 + 作答
    - chatContent(model, messages) 调用; extractJsonObject + objectMapper 解析成 EssayFeedback 类(新建 dto 或 ai 包内 record — 用 `ai/EssayFeedback.java` 简单 POJO)
    - 解析失败: 重试 1 次(不含重试将原样返回);仍失败 → throw IllegalStateException("批改解析失败,请重试")
    - 评分后 persist essay_submissions
  - **禁止** 行内全限定名, import 顺序 com → dev → io → lombok → org → java
- 新建 `controller/EssayController.java`(仿 QuizController, @RequestMapping("/essays")) + `dto/EssayGradeRequest.java` + `dto/EssayQuestionResponse.java` + `dto/EssayGradeResponse.java` + DtoMapper 或直接 in-controller 映射(仿现有风格)
- 所有权: documentService.verifyOwnership(docId); delete 时查 essay 行校验 user_id == SecurityUtils.getCurrentUserId()

## 5. 前端实现要点

- `lib/api.ts`: 新类型 + 4 个函数 (generateEssayQuestion/gradeEssay/listEssays/deleteEssay)
- 新建 `components/EssayView.tsx`(仿 ErrorBookView 的独立全屏视图模式):
  - Props: {docId, docUuid, sessionId, onBack, onContextChange}
  - 视图状态: list | practice
  - list: 顶部返回 + 「新建练习」按钮; 条目: 题目(2行截断) + 分数徽章(色阶: ≥80 绿 / ≥60 琥珀 / 红) + 删除(AlertDialog 确认)
  - practice:
    - 题目卡: textarea(自拟, placeholder "自拟题目,或点击下方按钮由 AI 生成") + 「AI 生成题目」按钮(loading 态); AI 生成后填充 textarea, toast 提示
    - 作答卡: textarea(rows≥8) + 实时字数; 提交按钮 disabled 当 question.trim().length<5 || answer.trim().length<20 || grading
    - 提交后 loading: 复用 GenerationProgress 组件(查其 props: phases/onCancel), 阶段文案 ["提取文档要点","核对采分点","逐段批注","生成参考要点"], AbortController 可取消
    - 报告渲染(只读态):
      - 评分: 大数字 + 色阶(ProgressRing 仿 StatsDashboard 或简单大号数字)
      - 采分点核对: 列表, FULL=绿色✓ / PARTIAL=琥珀△ / MISSED=红色✗, 每项含 note
      - 逐段批注: 卡片列表, 引用原文(quote) + 评语
      - 亮点(green)/不足(red)/建议(amber) 三列小卡
      - 参考要点: 折叠面板(<details> 或状态展开), 阅卷采分点风格
      - 底部: 「再练一题」(清空并回 practice 初始) / 「返回列表」
    - 取消/中断遵循 CLAUDE.md 三重防护模式 (mountedRef + abortRef 一致性检查, cleanup 不 abort)
  - 错误处理: toast.error 显示后端 message
- `components/QuizView.tsx`: 在「错题本」按钮旁新增「主观题练习」按钮(teal 配色), showEssay state, 切换到 `<EssayView .../>`(仿 showErrorBook 模式, line ~430)
- 移动端: 用现有 max-md 响应式即可, 不自创布局

## 6. 验证

- 后端: mvn compile 通过
- 前端: npx tsc --noEmit 通过
- 手工: 上传文档 → 步骤5 → 主观题练习 → AI 生成题目 → 作答 → 批改报告渲染
