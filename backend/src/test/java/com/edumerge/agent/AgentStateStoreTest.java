package com.edumerge.agent;

import com.edumerge.entity.AgentRunState;
import com.edumerge.mapper.AgentRunStateMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AgentStateStoreTest {

    @Mock
    private AgentRunStateMapper mapper;

    @InjectMocks
    private AgentStateStore store;

    private AgentState state;
    private AgentRunState runState;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(1L);
        state.setRunId("test-run");
        state.setCurrentStep("DIAGNOSE");

        runState = AgentRunState.builder()
                .id(1L).userId(1L).runId("test-run")
                .currentStep("INIT").status("PROCESSING")
                .updatedAt(LocalDateTime.now())
                .build();
    }

    @Test
    void create_insertsNewRunState() {
        doAnswer(inv -> {
            AgentRunState rs = inv.getArgument(0);
            rs.setId(1L);
            return 1;
        }).when(mapper).insert(any(AgentRunState.class));

        AgentRunState result = store.create(1L);
        assertNotNull(result);
        assertEquals("INIT", result.getCurrentStep());
        assertEquals("PROCESSING", result.getStatus());
        assertNotNull(result.getRunId());
    }

    @Test
    void findActive_returnsActiveWhenProcessing() {
        when(mapper.selectOne(any())).thenReturn(runState);
        AgentRunState result = store.findActive(1L);
        assertNotNull(result);
    }

    @Test
    void findActive_returnsNullWhenStale() {
        runState.setUpdatedAt(LocalDateTime.now().minusMinutes(10));
        when(mapper.selectOne(any())).thenReturn(runState);
        doReturn(1).when(mapper).updateById(any(AgentRunState.class));

        AgentRunState result = store.findActive(1L);
        assertNull(result);
    }

    @Test
    void findActive_returnsNullWhenNone() {
        when(mapper.selectOne(any())).thenReturn(null);
        assertNull(store.findActive(1L));
    }

    @Test
    void save_updatesState() {
        when(mapper.selectOne(any())).thenReturn(runState);
        doReturn(1).when(mapper).updateById(any(AgentRunState.class));

        store.save(state);
        verify(mapper).selectOne(any());
        verify(mapper).updateById(any(AgentRunState.class));
    }

    @Test
    void complete_marksDone() {
        when(mapper.selectOne(any())).thenReturn(runState);
        doReturn(1).when(mapper).updateById(any(AgentRunState.class));

        store.complete(state);
        verify(mapper).updateById(any(AgentRunState.class));
    }

    @Test
    void complete_withError_marksError() {
        state.setError("test error");
        when(mapper.selectOne(any())).thenReturn(runState);
        doReturn(1).when(mapper).updateById(any(AgentRunState.class));

        store.complete(state);
        verify(mapper).updateById(any(AgentRunState.class));
    }

    @Test
    void loadLast_returnsMostRecent() {
        when(mapper.selectOne(any())).thenReturn(runState);
        AgentRunState result = store.loadLast(1L);
        assertNotNull(result);
        assertEquals("test-run", result.getRunId());
    }
}
