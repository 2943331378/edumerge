package com.edumerge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.edumerge.entity.UserEntitlement;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface UserEntitlementMapper extends BaseMapper<UserEntitlement> {

    /**
     * 原子续期：在原到期日（已过期则取当前时间）基础上顺延 N 天。
     *
     * <p><b>为什么不能"读出来 + 加天数 + 写回去"</b>：两个并发续期事务会读到同一个
     * {@code expire_at}，各自算出同一个新值，后写的覆盖先写的——用户少拿一次续期，
     * 且不会报错、不会留日志，属于最难发现的一类资损。
     *
     * <p>{@code TIMESTAMPADD(DAY, ?, x)} 而非 {@code INTERVAL ? DAY}：前者支持占位符。
     *
     * @return 影响行数；0 表示该用户还没有权益记录，调用方需走插入
     */
    @Update("""
            UPDATE user_entitlements
               SET plan_code = #{planCode},
                   expire_at = TIMESTAMPADD(DAY, #{days},
                               GREATEST(COALESCE(expire_at, NOW()), NOW())),
                   source = #{source},
                   updated_at = NOW()
             WHERE user_id = #{userId}
            """)
    int extendExisting(@Param("userId") Long userId,
                       @Param("planCode") String planCode,
                       @Param("days") int days,
                       @Param("source") String source);
}
