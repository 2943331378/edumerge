package com.edumerge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.edumerge.entity.RedeemCode;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

@Mapper
public interface RedeemCodeMapper extends BaseMapper<RedeemCode> {

    /**
     * 原子占用一次兑换次数。
     *
     * <p>用「条件 UPDATE + 检查影响行数」而不是「先 SELECT 再 UPDATE」：
     * 后者在并发下会超发（两个请求同时读到 used_count=0，都以为还有名额）。
     * 影响行数为 0 即表示码无效/已停用/已过期/已被抢完。
     */
    @Update("""
            UPDATE redeem_codes
               SET used_count = used_count + 1
             WHERE code = #{code}
               AND status = 'ACTIVE'
               AND used_count < max_uses
               AND (expire_at IS NULL OR expire_at > #{now})
            """)
    int tryConsume(@Param("code") String code, @Param("now") LocalDateTime now);

    /** 兑换失败时回补次数（仅在同一事务内、尚未提交前使用） */
    @Update("UPDATE redeem_codes SET used_count = GREATEST(used_count - 1, 0) WHERE code = #{code}")
    int rollbackConsume(@Param("code") String code);
}
