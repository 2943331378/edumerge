-- ===== EduMerge 演示文稿生成参数存储 =====
-- slides 增加生成参数列: 支持重新生成/重试时无需前端回传参数
-- 同时支持单页重生成(任意页)

USE edumerge;

ALTER TABLE slides
  ADD COLUMN section_context TEXT NULL COMMENT '生成参数: 章节上下文' AFTER exam_track,
  ADD COLUMN start_chunk INT NULL COMMENT '生成参数: 起始chunk' AFTER section_context,
  ADD COLUMN end_chunk INT NULL COMMENT '生成参数: 结束chunk' AFTER start_chunk;
