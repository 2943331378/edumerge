package com.edumerge.mapper;

import com.edumerge.entity.AgentRunState;
import com.edumerge.entity.ConceptMastery;
import com.edumerge.entity.KnowledgeConcept;
import com.edumerge.entity.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private KnowledgeConceptMapper knowledgeConceptMapper;

    /**
     * 真实外键：concept_mastery / agent_run_state 都有 user_id → users(id) 的 FK，
     * 不能再用"不存在的 9999"。这里先插一个临时用户，用完删掉。
     */
    private Long userId;
    /** concept_mastery.concept_id → knowledge_concepts(id)，同样需要真实行 */
    private Long conceptId;

    @BeforeEach
    void createFixtureUser() {
        User user = User.builder()
                .username("it_user_" + System.nanoTime())
                .email("it_" + System.nanoTime() + "@example.test")
                .password("x")
                .role("USER")
                .status(1)
                .deleted(0)
                .build();
        userMapper.insert(user);
        userId = user.getId();
        assertNotNull(userId, "测试用户创建失败，无法验证外键关联");

        KnowledgeConcept concept = KnowledgeConcept.builder()
                .userId(userId)
                .name("it_concept_" + System.nanoTime())
                .importanceScore(0.5)
                .documentCount(1)
                .deleted(0)
                .build();
        knowledgeConceptMapper.insert(concept);
        conceptId = concept.getId();
        assertNotNull(conceptId, "测试概念创建失败，无法验证外键关联");
    }

    @AfterEach
    void removeFixtureUser() {
        if (conceptId != null) {
            knowledgeConceptMapper.deleteById(conceptId);
        }
        if (userId != null) {
            userMapper.deleteById(userId);
        }
    }

    @Test
    void conceptMastery_insertAndQuery() {
        ConceptMastery cm = ConceptMastery.builder()
                .userId(userId).conceptId(conceptId)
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
                .userId(userId).runId("test-run-id-" + System.nanoTime())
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
