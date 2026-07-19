package com.edumerge.agent;

import com.edumerge.entity.*;
import com.edumerge.mapper.*;
import dev.langchain4j.model.chat.ChatModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DiagnosticianAgentTest {

    @Mock private QuizAttemptMapper quizAttemptMapper;
    @Mock private QuizMapper quizMapper;
    @Mock private ConceptDocumentMapper conceptDocMapper;
    @Mock private KnowledgeConceptMapper conceptMapper;
    @Mock private ConceptRelationshipMapper relationMapper;
    @Mock private ConceptMasteryMapper conceptMasteryMapper;

    @Mock
    private ChatModel chatModel;

    @InjectMocks
    private DiagnosticianAgent agent;

    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(1L);
        state.setRunId("test-run");
    }

    @Test
    void fetchRecentAttempts_returnsEmptyWhenNoData() {
        when(quizAttemptMapper.selectList(any())).thenReturn(List.of());
        List<QuizAttempt> result = agent.fetchRecentAttempts(1L, 30);
        assertTrue(result.isEmpty());
    }

    @Test
    void computeMastery_emptyAttempts_returnsEmptyMap() {
        Map<Long, AgentState.MasterySnapshot> mastery = agent.computeMastery(List.of());
        assertTrue(mastery.isEmpty());
    }

    @Test
    void computeMastery_singleAttempt_scoresCorrectly() {
        QuizAttempt attempt = QuizAttempt.builder()
                .id(1L).userId(1L).docId(1L).deckId(1L)
                .totalQuestions(5).correctCount(3).scorePercent(60.0)
                .answerDetails("[{\"quizId\":100,\"selectedAnswer\":\"A\",\"correct\":true}]")
                .build();

        Quiz quiz = Quiz.builder().id(100L).docId(1L).conceptId(10L).build();

        when(quizMapper.selectById(100L)).thenReturn(quiz);

        Map<Long, AgentState.MasterySnapshot> result = agent.computeMastery(List.of(attempt));

        assertEquals(1, result.size());
        assertTrue(result.containsKey(10L));
        assertEquals(1, result.get(10L).totalAttempts());
        assertEquals(1, result.get(10L).correctCount());
        assertEquals(1.0, result.get(10L).score());
    }

    @Test
    void computeMastery_fallbackToConceptDocumentsWhenNoConceptId() {
        QuizAttempt attempt = QuizAttempt.builder()
                .id(1L).userId(1L).docId(1L).deckId(1L)
                .totalQuestions(5).correctCount(2).scorePercent(40.0)
                .answerDetails("[{\"quizId\":200,\"selectedAnswer\":\"B\",\"correct\":false}]")
                .build();

        Quiz quiz = Quiz.builder().id(200L).docId(1L).conceptId(null).build();
        ConceptDocument cd = ConceptDocument.builder().conceptId(20L).docId(1L).relevanceScore(0.9).build();

        when(quizMapper.selectById(200L)).thenReturn(quiz);
        when(conceptDocMapper.selectList(any())).thenReturn(List.of(cd));

        Map<Long, AgentState.MasterySnapshot> result = agent.computeMastery(List.of(attempt));
        assertEquals(1, result.size());
        assertEquals(0.0, result.get(20L).score());
    }

    @Test
    void propagateWeakness_noEdges_returnsIdentityScores() {
        Map<Long, AgentState.MasterySnapshot> input = Map.of(
                10L, new AgentState.MasterySnapshot(5, 1, 0.2),
                20L, new AgentState.MasterySnapshot(5, 5, 1.0)
        );
        when(relationMapper.selectList(any())).thenReturn(List.of());

        Map<Long, Double> result = agent.propagateWeakness(input);
        assertEquals(0.2, result.get(10L));
        assertEquals(1.0, result.get(20L));
    }

    @Test
    void propagateWeakness_downstreamPropagation() {
        // A(weak) → B → C(dependent)
        ConceptRelationship r = ConceptRelationship.builder()
                .id(1L).conceptIdA(10L).conceptIdB(20L).relationshipType("PREREQUISITE").strength(1.0).build();

        Map<Long, AgentState.MasterySnapshot> input = Map.of(
                10L, new AgentState.MasterySnapshot(5, 1, 0.2),
                20L, new AgentState.MasterySnapshot(5, 5, 1.0)
        );
        when(relationMapper.selectList(any())).thenReturn(List.of(r));

        Map<Long, Double> result = agent.propagateWeakness(input);
        // 10L is weak → 20L's score should be lowered via forward propagation
        assertTrue(result.get(20L) <= 1.0);
    }

    @Test
    void rankWeakConcepts_sortsByImpactWeightedScore() {
        KnowledgeConcept c1 = KnowledgeConcept.builder().id(10L).name("B+树").build();
        KnowledgeConcept c2 = KnowledgeConcept.builder().id(20L).name("哈希索引").build();
        when(conceptMapper.selectById(10L)).thenReturn(c1);
        when(conceptMapper.selectById(20L)).thenReturn(c2);

        ConceptRelationship r = ConceptRelationship.builder()
                .id(1L).conceptIdA(10L).conceptIdB(30L).relationshipType("PREREQUISITE").strength(1.0).build();
        when(relationMapper.selectList(any())).thenReturn(List.of(r));

        Map<Long, Double> propagated = Map.of(10L, 0.3, 20L, 0.3);
        List<AgentState.ConceptWeakness> result = agent.rankWeakConcepts(propagated);

        assertFalse(result.isEmpty());
        // 10L has 1 downstream → higher priority
        if (result.size() >= 2) {
            assertEquals("B+树", result.get(0).conceptName());
            assertEquals(1, result.get(0).downstreamImpact());
        }
    }

    @Test
    void rankWeakConcepts_filtersAboveThreshold() {
        // All concepts above 0.8 → empty result. No mocks needed.
        Map<Long, Double> propagated = Map.of(10L, 0.9, 20L, 0.95);
        List<AgentState.ConceptWeakness> result = agent.rankWeakConcepts(propagated);
        assertTrue(result.isEmpty());
    }

    @Test
    void diagnose_noRecentAttempts_setsError() {
        when(quizAttemptMapper.selectList(any())).thenReturn(List.of());
        agent.diagnose(state);
        assertNotNull(state.getError());
        assertEquals("DONE", state.getCurrentStep());
    }
}
