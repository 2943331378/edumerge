package com.edumerge.controller;

import com.edumerge.config.SecurityConfig;
import com.edumerge.security.AuthCookieService;
import com.edumerge.security.JwtAuthFilter;
import com.edumerge.security.JwtUtils;
import com.edumerge.security.TokenBlacklistService;
import com.edumerge.quota.QuotaAdminService;
import com.edumerge.service.LectureService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端 RBAC 链路测试 —— 验证 {@code hasRole("ADMIN")} 真正生效。
 *
 * <p>这是安全回归的唯一自动化屏障，因此刻意<b>不</b>用 {@code @SpringBootTest}：
 * 全量上下文需要 Milvus/MySQL，导致这条测试在干净机器上从来没跑通过
 * （等于管理端鉴权长期无覆盖）。这里用 WebMvc 切片 + 真实 SecurityConfig /
 * JwtAuthFilter，只把基础设施（Redis 黑名单、业务 Service）替换为 mock。
 */
@WebMvcTest(controllers = {AdminLectureQuotaController.class, AdminLectureStatsController.class})
@ContextConfiguration(classes = {
        AdminLectureQuotaController.class,
        AdminLectureStatsController.class,
        SecurityConfig.class,
        JwtAuthFilter.class,
        JwtUtils.class,
        AuthCookieService.class
})
class AdminLectureQuotaSecurityTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtUtils jwtUtils;

    @MockBean private LectureService lectureService;
    /** 额度接口已改由 QuotaAdminService 提供（LectureService 仅剩讲解统计用途） */
    @MockBean private QuotaAdminService quotaAdminService;
    /** 令牌黑名单依赖 Redis；单测里恒为「未拉黑」 */
    @MockBean private TokenBlacklistService tokenBlacklistService;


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
        when(quotaAdminService.listUserQuotas()).thenReturn(List.of());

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

    @Test
    void anonymousCannotAccessAdminEndpoints() throws Exception {
        mockMvc.perform(get("/admin/lectures/quota"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshTokenIsNotAcceptedAsAccessToken() throws Exception {
        // 回归：refresh token 与 access token 签名相同，只能靠 type claim 区分。
        // 若不校验类型，7 天的 refresh token 就能当通行证用，access 的 2 小时有效期形同虚设。
        String refreshToken = jwtUtils.generateRefreshToken(1L, "admin", "ADMIN");

        mockMvc.perform(get("/admin/lectures/quota")
                        .header("Authorization", "Bearer " + refreshToken))
                .andExpect(status().isUnauthorized());
    }
}
