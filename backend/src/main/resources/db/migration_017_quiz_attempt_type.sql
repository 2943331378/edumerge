-- ===== EduMerge quiz_attempts 缺少 attempt_type 修复迁移 =====

USE edumerge;

SET @column_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = 'edumerge'
      AND TABLE_NAME = 'quiz_attempts'
      AND COLUMN_NAME = 'attempt_type'
);

SET @ddl := IF(
    @column_exists = 0,
    'ALTER TABLE quiz_attempts ADD COLUMN attempt_type VARCHAR(16) NOT NULL DEFAULT ''QUIZ'' COMMENT ''QUIZ|REVIEW'' AFTER deck_id',
    'SELECT 1'
);

PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
