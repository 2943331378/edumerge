package com.edumerge.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.ConceptMastery;
import com.edumerge.entity.LearnerProfile;
import com.edumerge.entity.AgentRunState;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Mapper 集成测试 — 验证 MyBatis-Plus CRUD 正确性
 * 需要 Spring 上下文 + 真实数据库
 */
@Disabled("Requires database — run when DB is available")
@SpringBootTest
class ConceptMasteryMapperTest {

    @Autowired
    private ConceptMasteryMapper conceptMasteryMapper;

    @Autowired
    private LearnerProfileMapper learnerProfileMapper;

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
    void learnerProfile_insertAndQuery() {
        LearnerProfile lp = LearnerProfile.builder()
                .userId(9999L)
                .dailyStudyMinutes(60)
                .preferredTime("evening")
                .attentionSpanMinutes(25)
                .examDate(LocalDate.of(2026, 12, 26))
                .examSubject("408计算机综合")
                .build();

        int rows = learnerProfileMapper.insert(lp);
        assertTrue(rows > 0);

        LearnerProfile found = learnerProfileMapper.selectById(lp.getId());
        assertNotNull(found);
        assertEquals("408计算机综合", found.getExamSubject());

        // verify unique constraint
        LearnerProfile dup = LearnerProfile.builder()
                .userId(9999L).dailyStudyMinutes(30).build();
        assertThrows(Exception.class, () -> learnerProfileMapper.insert(dup));

        learnerProfileMapper.deleteById(lp.getId());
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
