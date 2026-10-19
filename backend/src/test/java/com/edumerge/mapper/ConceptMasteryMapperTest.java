package com.edumerge.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.ConceptMastery;
import com.edumerge.entity.AgentRunState;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Mapper 集成测试 — 验证 MyBatis-Plus CRUD 正确性
 *
 * <p>需要 Spring 上下文 + 真实数据库/Milvus，因此打 {@code integration} 标签：
 * 默认 {@code mvn test} 不跑，{@code mvn test -Pintegration} 才跑。
 */
@Tag("integration")
@SpringBootTest
class ConceptMasteryMapperTest {

    @Autowired
    private ConceptMasteryMapper conceptMasteryMapper;

    @Autowired
    private AgentRunStateMapper agentRunStateMapper;

    @Test
    void conceptMastery_insertAndQuery() {
        ConceptMastery cm = ConceptMastery.builder()
                .userId(9999L).conceptId(1L)
                .totalAttempts(5).correctCount(3).masteryScore(0.6)
                .lastAttemptAt(LocalDateTime.now())
                .build();

        int rows = conceptMasteryMapper.insert(cm);
        assertTrue(rows > 0);
        assertNotNull(cm.getId());

        ConceptMastery found = conceptMasteryMapper.selectById(cm.getId());
        assertNotNull(found);
        assertEquals(0.6, found.getMasteryScore(), 0.001);

        // clean up
        conceptMasteryMapper.deleteById(cm.getId());
    }

    @Test
    void agentRunState_insertAndUpdate() {
        AgentRunState rs = AgentRunState.builder()
                .userId(9999L).runId("test-run-id")
                .currentStep("DIAGNOSE").status("PROCESSING")
                .build();

        agentRunStateMapper.insert(rs);
        assertNotNull(rs.getId());

        rs.setCurrentStep("DONE");
        rs.setStatus("COMPLETED");
        agentRunStateMapper.updateById(rs);

        AgentRunState updated = agentRunStateMapper.selectById(rs.getId());
        assertEquals("DONE", updated.getCurrentStep());
        assertEquals("COMPLETED", updated.getStatus());

        agentRunStateMapper.deleteById(rs.getId());
    }
}
