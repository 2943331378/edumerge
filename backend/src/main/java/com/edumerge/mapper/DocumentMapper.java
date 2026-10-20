package com.edumerge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.edumerge.entity.Document;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface DocumentMapper extends BaseMapper<Document> {

    /**
     * 找一份“未开始”的文档：当前用户、未删除、已解析完成、未归档，且没有任何未删除测验。
     * 单次有界查询（LIMIT 1），供今日任务兜底使用；不做逐文档查询。
     */
    @Select("SELECT d.id AS id, d.title AS title, d.file_name AS fileName " +
            "FROM documents d " +
            "WHERE d.user_id = #{userId} AND d.deleted = 0 AND d.status = 'COMPLETED' " +
            "AND (d.archived IS NULL OR d.archived = 0) " +
            "AND NOT EXISTS (SELECT 1 FROM quizzes q WHERE q.doc_id = d.id AND q.deleted = 0) " +
            "ORDER BY d.id DESC LIMIT 1")
    Document findFirstUnstartedDoc(@Param("userId") Long userId);
}
