package com.edumerge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.edumerge.entity.Flashcard;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 学习卡片 Mapper
 * 继承 MyBatis-Plus BaseMapper, 自动获得 CRUD 方法
 */
@Mapper
public interface FlashcardMapper extends BaseMapper<Flashcard> {

    /** 按文档分组统计到期闪卡数（排除已归档文档） */
    @Select("SELECT f.doc_id AS docId, COUNT(*) AS cnt " +
            "FROM flashcards f " +
            "INNER JOIN documents d ON f.doc_id = d.id AND d.deleted = 0 " +
            "WHERE f.user_id = #{userId} AND f.status = 'ACTIVE' AND f.deleted = 0 " +
            "AND (f.next_review_at <= #{now} OR f.next_review_at IS NULL) " +
            "AND (d.archived IS NULL OR d.archived = 0) " +
            "GROUP BY f.doc_id")
    List<Map<String, Object>> countDueByDoc(@Param("userId") Long userId,
                                             @Param("now") LocalDateTime now);

    /** 按文档分组统计闪卡总数和已复习数（排除已归档文档） */
    @Select("SELECT f.doc_id AS docId, " +
            "COUNT(*) AS total_cards, " +
            "SUM(CASE WHEN f.review_count > 0 THEN 1 ELSE 0 END) AS reviewed_cards " +
            "FROM flashcards f " +
            "INNER JOIN documents d ON f.doc_id = d.id AND d.deleted = 0 " +
            "WHERE f.user_id = #{userId} AND f.deleted = 0 AND f.doc_id IS NOT NULL " +
            "AND (d.archived IS NULL OR d.archived = 0) " +
            "GROUP BY f.doc_id")
    List<Map<String, Object>> countByDoc(@Param("userId") Long userId);

    /** 统计指定文档的到期闪卡数 */
    @Select("SELECT COUNT(*) FROM flashcards f " +
            "INNER JOIN documents d ON f.doc_id = d.id AND d.deleted = 0 " +
            "WHERE f.user_id = #{userId} AND f.doc_id = #{docId} " +
            "AND f.status = 'ACTIVE' AND f.deleted = 0 " +
            "AND (f.next_review_at <= #{now} OR f.next_review_at IS NULL) " +
            "AND (d.archived IS NULL OR d.archived = 0)")
    int countDueForDoc(@Param("userId") Long userId,
                       @Param("docId") Long docId,
                       @Param("now") LocalDateTime now);
}
