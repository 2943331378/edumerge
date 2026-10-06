package com.edumerge.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;

/**
 * MyBatis-Plus 配置类
 * 配置分页插件、乐观锁插件、公共字段填充等
 */
@Configuration
public class MyBatisPlusConfig {

    /**
     * MyBatis-Plus 拦截器配置
     * 分页 + 乐观锁
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        
        // 分页拦截器 - 支持 MySQL
        PaginationInnerInterceptor paginationInterceptor = new PaginationInnerInterceptor(DbType.MYSQL);
        // 设置请求的页面大于最大页后操作: true 回到首页，false 继续请求
        paginationInterceptor.setOverflow(false);
        // 单页最大条数限制，-1 表示没有限制
        paginationInterceptor.setMaxLimit(500L);
        
        interceptor.addInnerInterceptor(paginationInterceptor);

        // 乐观锁拦截器 - 实体加 version 列 + @Version 字段后自动启用
        // 当前无实体使用 @Version（并发写已由状态机原子抢占/唯一键兜底），
        // 注册以提供能力：未来出现并发编辑丢失更新风险时，只需表加 version 列 + 实体加 @Version。
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        
        return interceptor;
    }

    /**
     * 公共字段自动填充 — 使实体上的 @TableField(fill = FieldFill.INSERT_UPDATE) 生效。
     * 此前未注册该 Bean，fill 注解形同虚设，时间戳仅靠数据库 DEFAULT / ON UPDATE CURRENT_TIMESTAMP 维护。
     * strict 填充只作用于声明了 fill 的字段（如 updatedAt），对未标注的实体无影响。
     */
    @Bean
    public MetaObjectHandler metaObjectHandler() {
        return new MetaObjectHandler() {
            @Override
            public void insertFill(MetaObject metaObject) {
                strictInsertFill(metaObject, "updatedAt", LocalDateTime.class, LocalDateTime.now());
            }

            @Override
            public void updateFill(MetaObject metaObject) {
                strictUpdateFill(metaObject, "updatedAt", LocalDateTime.class, LocalDateTime.now());
            }
        };
    }
}
