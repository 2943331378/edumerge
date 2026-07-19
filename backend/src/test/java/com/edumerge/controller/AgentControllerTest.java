package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.AgentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Disabled("Requires full Spring context + DB + JWT security — run manually")
@WebMvcTest(AgentController.class)
class AgentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private AgentService agentService;

    private MockedStatic<SecurityUtils> securityMock;

    @BeforeEach
    void setUp() {
        securityMock = mockStatic(SecurityUtils.class);
        securityMock.when(SecurityUtils::getCurrentUserId).thenReturn(1L);
    }

    @AfterEach
    void tearDown() {
        securityMock.close();
    }

    @Test
    void getRecommendations_returnsSuccess() throws Exception {
        when(agentService.getRecommendations(1L)).thenReturn(List.of(
                Map.of("conceptId", 10, "conceptName", "B+树")));

        mockMvc.perform(get("/agent/recommendations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(agentService).getRecommendations(1L);
    }

    @Test
    void getRecommendations_emptyReturnsSuccess() throws Exception {
        when(agentService.getRecommendations(1L)).thenReturn(List.of());

        mockMvc.perform(get("/agent/recommendations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").isArray());
    }
}
