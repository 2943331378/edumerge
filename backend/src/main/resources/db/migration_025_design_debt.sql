-- ===== EduMerge 迁移 025：设计债清理 =====
-- 1. 清除 document_chunks.milvus_id 死列：向量对齐按 (document_id, chunk_index) 约定，
--    Milvus 集合主键为 autoID，入库后从不回写该列，实体字段亦无任何读取方。
-- 2. 为 006~024 系"无外键、应用层级联"的新表补齐外键，对齐老表 ON DELETE CASCADE 策略，
--    消除应用层级联遗漏导致的孤儿行。
-- 注意：若表中已存在孤儿数据，ADD CONSTRAINT 会失败——先清理孤儿行再重跑本脚本；
-- 通过 Spring sql.init 执行时失败语句由 continue-on-error=true 吞掉。

USE edumerge;

-- ===== 1. 清除 milvus_id 死列 =====
ALTER TABLE document_chunks DROP COLUMN milvus_id;

-- ===== 2. 补齐新表外键 =====
ALTER TABLE section_coverage ADD CONSTRAINT fk_sc_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE learner_memory ADD CONSTRAINT fk_lm_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE learner_memory ADD CONSTRAINT fk_lm_doc FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE;
ALTER TABLE essay_submissions ADD CONSTRAINT fk_essay_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE essay_submissions ADD CONSTRAINT fk_essay_doc FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE;
ALTER TABLE study_plans ADD CONSTRAINT fk_plan_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE study_plan_items ADD CONSTRAINT fk_plan_item FOREIGN KEY (plan_id) REFERENCES study_plans(id) ON DELETE CASCADE;
ALTER TABLE exam_sessions ADD CONSTRAINT fk_exam_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE slides ADD CONSTRAINT fk_slide_doc FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE;
ALTER TABLE slides ADD CONSTRAINT fk_slide_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE slide_pages ADD CONSTRAINT fk_slide_page_slide FOREIGN KEY (slide_id) REFERENCES slides(id) ON DELETE CASCADE;

-- ===== 3. 孤儿行自查（可选执行，找出无法建外键的脏数据） =====
-- SELECT 'learner_memory' AS t, id FROM learner_memory lm
--   LEFT JOIN users u ON lm.user_id = u.id WHERE u.id IS NULL
--   UNION ALL SELECT 'exam_sessions', id FROM exam_sessions es
--   LEFT JOIN users u ON es.user_id = u.id WHERE u.id IS NULL;
