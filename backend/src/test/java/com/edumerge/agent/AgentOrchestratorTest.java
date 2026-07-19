package com.edumerge.agent;

import com.edumerge.entity.AgentRunState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AgentOrchestratorTest {

    @Mock
    private DiagnosticianAgent diagnostician;

    @Mock
    private AgentStateStore stateStore;

    @InjectMocks
    private AgentOrchestrator orchestrator;

    private AgentState state;
    private AgentRunState runState;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(1L);
        state.setTrigger("manual");

        runState = AgentRunState.builder()
                .id(1L).userId(1L).runId("orch-test").currentStep("INIT")
                .status("PROCESSING").build();
    }

    @Test
    void run_diagnoseToDone_successPath() {
        when(stateStore.create(1L)).thenReturn(runState);

        doAnswer(inv -> {
            state.setWeaknesses(List.of(
                    new AgentState.ConceptWeakness(10L, "测试概念", 0.4, 3, List.of(), null)));
            state.setCurrentStep("DONE");
            return null;
        }).when(diagnostician).diagnose(any(AgentState.class));

        doNothing().when(stateStore).save(any(AgentState.class));
        doNothing().when(stateStore).complete(any(AgentState.class));

        AgentState result = orchestrator.run(state);

        assertEquals("DONE", result.getCurrentStep());
        verify(diagnostician).diagnose(any(AgentState.class));
        verify(stateStore).complete(any(AgentState.class));
    }

    @Test
    void run_noWeakConcepts_completesAnyway() {
        when(stateStore.create(1L)).thenReturn(runState);

        doAnswer(inv -> {
            state.setCurrentStep("DONE");
            return null;
        }).when(diagnostician).diagnose(any(AgentState.class));

        doNothing().when(stateStore).save(any(AgentState.class));
        doNothing().when(stateStore).complete(any(AgentState.class));

        AgentState result = orchestrator.run(state);

        assertEquals("DONE", result.getCurrentStep());
        verify(diagnostician).diagnose(any(AgentState.class));
    }

    @Test
    void run_diagnosticianException_recoversAndCompletes() {
        when(stateStore.create(1L)).thenReturn(runState);

        doThrow(new RuntimeException("LLM 超时"))
                .when(diagnostician).diagnose(any(AgentState.class));

        doNothing().when(stateStore).complete(any(AgentState.class));

        AgentState result = orchestrator.run(state);

        assertNotNull(result.getError());
        assertEquals("ERROR", result.getCurrentStep());
    }

    @Test
    void run_maxIterationsPreventsInfiniteLoop() {
        when(stateStore.create(1L)).thenReturn(runState);

        doAnswer(inv -> {
            state.setCurrentStep("DONE");
            return null;
        }).when(diagnostician).diagnose(any(AgentState.class));

        doNothing().when(stateStore).save(any(AgentState.class));
        doNothing().when(stateStore).complete(any(AgentState.class));

        AgentState result = orchestrator.run(state);
        assertTrue(result.getIteration() <= AgentState.MAX_ITERATIONS);
    }
}
