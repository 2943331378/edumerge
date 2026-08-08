-- ===== 讲解文稿适配项目双模式：持久化考试赛道 =====
USE edumerge;

SET @column_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = 'edumerge'
      AND TABLE_NAME = 'lectures'
      AND COLUMN_NAME = 'exam_track'
);

SET @ddl := IF(
    @column_exists = 0,
    'ALTER TABLE lectures ADD COLUMN exam_track VARCHAR(40) DEFAULT NULL COMMENT ''考试赛道'' AFTER tone',
    'SELECT 1'
);

PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
