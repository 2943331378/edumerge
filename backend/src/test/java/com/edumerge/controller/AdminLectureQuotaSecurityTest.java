package com.edumerge.controller;

import com.edumerge.security.JwtUtils;
import com.edumerge.service.LectureService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AdminLectureQuotaSecurityTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtUtils jwtUtils;

    @MockBean private LectureService lectureService;

    @Test
    void normalUserCannotListLectureQuotaUsers() throws Exception {
        String token = jwtUtils.generateToken(2L, "normal", "USER");

        mockMvc.perform(get("/admin/lectures/quota")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanListLectureQuotaUsers() throws Exception {
        String token = jwtUtils.generateToken(1L, "admin", "ADMIN");
        when(lectureService.listQuotaUsers()).thenReturn(List.of());

        mockMvc.perform(get("/admin/lectures/quota")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void normalUserCannotReadLectureStats() throws Exception {
        String token = jwtUtils.generateToken(2L, "normal", "USER");

        mockMvc.perform(get("/admin/lectures/stats")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanReadLectureStats() throws Exception {
        String token = jwtUtils.generateToken(1L, "admin", "ADMIN");
        when(lectureService.getStats()).thenReturn(Map.of("total", 3L));

        mockMvc.perform(get("/admin/lectures/stats")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(3));
    }
}
