package com.edumerge;

import com.edumerge.ai.AiGeneratorBase;
import com.edumerge.ai.model.AiModelRegistry;
import com.edumerge.security.JwtUtils;
import com.edumerge.service.DocumentService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 启动冒烟测试 —— 验证整个 Spring 容器能起来，且关键 Bean 装配正确。
 *
 * <p><b>属于集成测试</b>（{@code @Tag("integration")}）：容器启动需要连 Milvus
 * （{@code MilvusConfig} 在 Bean 创建期即建立连接，连不上会让上下文启动失败），
 * 因此默认 {@code mvn test} 不跑它；要跑请用 {@code mvn test -Pintegration}。
 *
 * <p>历史问题：本类曾是 Spring Initializr 留下的空壳（{@code assertTrue(true)}），
 * 却依然要拉起全量上下文 —— 在干净机器上永远是红的，只污染信号、不提供信息。
 */
@Tag("integration")
@SpringBootTest
@ActiveProfiles("dev")
class EduMergeApplicationTests {

    @Autowired
    private ApplicationContext ctx;

    @Test
    void contextLoads_withCoreBeansWired() {
        assertNotNull(ctx, "容器必须启动成功");

        // 抽查跨层关键装配点，避免"上下文起来了但关键 Bean 缺失"
        assertNotNull(ctx.getBean(DocumentService.class), "文档服务未装配");
        assertNotNull(ctx.getBean(JwtUtils.class), "JWT 组件未装配");
        assertNotNull(ctx.getBean(AiModelRegistry.class), "模型注册表未装配");
        assertFalse(ctx.getBeansOfType(AiGeneratorBase.class).isEmpty(), "AI 生成器家族一个都没装配上");
    }
}
