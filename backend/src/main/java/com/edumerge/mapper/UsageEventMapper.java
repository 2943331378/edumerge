package com.edumerge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.edumerge.entity.UsageEvent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 成本流水 Mapper。
 *
 * <p>聚合查询直接落库执行（禁止把 events 全量拉到内存再算）——这是 AGENTS.md
 * 「新增聚合统计必须服务端化，禁止前端全量拉取后自行推导」的后端侧落地。
 */
@Mapper
public interface UsageEventMapper extends BaseMapper<UsageEvent> {

    /** 按品类聚合：调用次数 / 成本 / 权重 */
    @Select("""
            SELECT action        AS action,
                   COUNT(*)      AS calls,
                   SUM(cost_micros) AS costMicros,
                   SUM(credits)  AS credits,
                   SUM(prompt_tokens)     AS promptTokens,
                   SUM(completion_tokens) AS completionTokens
            FROM usage_events
            WHERE created_at >= #{from}
            GROUP BY action
            ORDER BY costMicros DESC
            """)
    List<Map<String, Object>> sumByAction(@Param("from") LocalDateTime from);

    /** 按用户聚合（成本降序），用于定位重度用户 */
    @Select("""
            SELECT e.user_id AS userId,
                   u.username AS username,
                   COUNT(*)     AS calls,
                   SUM(e.cost_micros) AS costMicros
            FROM usage_events e
            LEFT JOIN users u ON u.id = e.user_id
            WHERE e.created_at >= #{from}
            GROUP BY e.user_id, u.username
            ORDER BY costMicros DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> sumByUser(@Param("from") LocalDateTime from, @Param("limit") int limit);

    /** 按自然日聚合（趋势） */
    @Select("""
            SELECT DATE(created_at) AS day,
                   COUNT(*)         AS calls,
                   SUM(cost_micros) AS costMicros
            FROM usage_events
            WHERE created_at >= #{from}
            GROUP BY DATE(created_at)
            ORDER BY day ASC
            """)
    List<Map<String, Object>> sumByDay(@Param("from") LocalDateTime from);

    /** 单用户区间汇总（G1 验收：「这个用户本月花了多少钱」） */
    @Select("""
            SELECT COUNT(*)         AS calls,
                   COALESCE(SUM(cost_micros), 0) AS costMicros,
                   COALESCE(SUM(prompt_tokens), 0)     AS promptTokens,
                   COALESCE(SUM(completion_tokens), 0) AS completionTokens
            FROM usage_events
            WHERE user_id = #{userId} AND created_at >= #{from}
            """)
    Map<String, Object> sumByUserSince(@Param("userId") Long userId, @Param("from") LocalDateTime from);

    /** 全站区间汇总 */
    @Select("""
            SELECT COUNT(*)         AS calls,
                   COALESCE(SUM(cost_micros), 0) AS costMicros
            FROM usage_events
            WHERE created_at >= #{from}
            """)
    Map<String, Object> sumTotalSince(@Param("from") LocalDateTime from);
}
