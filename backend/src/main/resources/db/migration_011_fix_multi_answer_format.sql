-- migration_011: 选择题答案格式归一化
--
-- 背景: LLM 生成多选题时 correctAnswer 常为纯字母 ("A,C,D") 直接入库，
-- 而全链路判分（前端 QuizView/错题本 + 模考服务端 scoreOne）以完整选项文本为比较单位，
-- 导致多选题永远判错、正确答案无法高亮。AiQuizGenerator.parseAndSave/parseExamQuizzes
-- 已加入入库前归一化；本迁移修正存量数据（逻辑与 normalizeChoiceAnswer 一致）。
--
-- 修复前先预览受影响行数:
--   SELECT id, quiz_type, answer, LEFT(options, 80) FROM quizzes
--   WHERE quiz_type IN ('MULTI','SINGLE') AND answer REGEXP '^[A-Ea-e]\.?(\s*,\s*[A-Ea-e]\.?)*$';

UPDATE quizzes q
JOIN (
    SELECT t.id,
           GROUP_CONCAT(JSON_UNQUOTE(JSON_EXTRACT(t.options, CONCAT('$[', t.pos, ']')))
                        ORDER BY t.seq SEPARATOR ',') AS new_answer
    FROM (
        SELECT q2.id, q2.options,
               jt.seq,
               ASCII(UPPER(SUBSTRING(TRIM(jt.letter), 1, 1))) - 65 AS pos
        FROM quizzes q2
        JOIN JSON_TABLE(
            CONCAT('["', REPLACE(q2.answer, ',', '","'), '"]'),
            '$[*]' COLUMNS (seq FOR ORDINALITY, letter VARCHAR(10) PATH '$')
        ) jt
        WHERE q2.quiz_type IN ('MULTI', 'SINGLE')
          AND q2.answer REGEXP '^[A-Ea-e]\.?(\s*,\s*[A-Ea-e]\.?)*$'
    ) t
    GROUP BY t.id
) x ON x.id = q.id
SET q.answer = x.new_answer;
