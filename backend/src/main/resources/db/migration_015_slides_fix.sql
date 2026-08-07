-- ===== EduMerge 演示文稿(Slides) 并发/卡死修复迁移 =====
-- 对应审查方案 P0-1/P0-3: 唯一键防重复页 + 存量卡死收尾 + 逻辑删除残行物理清理
-- 注意: 本迁移为一次性手动执行(与既有 migration_001~014 一致)

USE edumerge;

-- 1) 清理重复页(加唯一键的前置条件): 同 (slide_id, page_index, deleted) 只保留最小 id
DELETE p1 FROM slide_pages p1
JOIN slide_pages p2
  ON p1.slide_id = p2.slide_id AND p1.page_index = p2.page_index
 AND p1.deleted = p2.deleted AND p1.id > p2.id;

-- 2) 物理清理逻辑删除残行(重做页产生的 deleted=1 堆积; upsert 改造后不再产生新残行)
DELETE FROM slide_pages WHERE deleted = 1;

-- 3) 唯一键: deleted 纳入唯一键(逻辑删除值=1, 见 application.yml), 保证活跃行 (slide_id, page_index) 至多一行
ALTER TABLE slide_pages ADD UNIQUE KEY uk_slide_page (slide_id, page_index, deleted);

-- 4) 存量卡死数据修复(P0-1 的历史伤害): 20 分钟前仍 GENERATING 的一律收尾
--    (正常生成全程 ≤10 分钟 + emitter 超时 600s, 20 分钟以上必为卡死)
UPDATE slides s SET s.status =
    IF(EXISTS(SELECT 1 FROM slide_pages p WHERE p.slide_id = s.id AND p.status = 'COMPLETE'),
       'PARTIAL', 'FAILED')
WHERE s.status = 'GENERATING'
  AND s.updated_at < NOW() - INTERVAL 20 MINUTE;
