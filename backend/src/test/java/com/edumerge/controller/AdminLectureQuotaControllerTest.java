package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.UpdateLectureQuotaRequest;
import com.edumerge.quota.QuotaAdminService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 管理端额度接口：只负责「转发到 QuotaAdminService」。
 *
 * <p>额度语义已从 v1 的「每天几次讲解」升级为 v2 的「每天多少 credits」，
 * 路径保留 {@code /admin/lectures/quota} 以兼容既有前端。
 */
@ExtendWith(MockitoExtension.class)
class AdminLectureQuotaControllerTest {

    @Mock private QuotaAdminService quotaAdminService;

    @InjectMocks
    private AdminLectureQuotaController controller;

    @Test
    void list_returnsQuotaUsersFromService() {
        List<Map<String, Object>> users = List.of(Map.of(
                "userId", 1L,
                "username", "testuser",
                "planCode", "FREE",
                "limit", 30,
                "used", 12,
                "remaining", 18,
                "todayCostYuan", 0.13));
        when(quotaAdminService.listUserQuotas()).thenReturn(users);

        Result<List<Map<String, Object>>> result = controller.list();

        assertEquals(0, result.getCode());
        assertEquals(users, result.getData());
    }

    @Test
    void update_callsServiceAndReturnsUpdatedList() {
        List<Map<String, Object>> updated = List.of(Map.of(
                "userId", 1L,
                "username", "testuser",
                "planCode", "FREE",
                "limit", 200,
                "used", 12,
                "remaining", 188));
        when(quotaAdminService.listUserQuotas()).thenReturn(updated);

        UpdateLectureQuotaRequest req = new UpdateLectureQuotaRequest();
        req.setLimit(200);
        Result<List<Map<String, Object>>> result = controller.update(1L, req);

        verify(quotaAdminService).updateLimit(1L, 200);
        assertEquals(0, result.getCode());
        assertEquals(updated, result.getData());
    }

    // 说明: limit 非空/类型校验由 UpdateLectureQuotaRequest 的 @NotNull 在 web 层(@Valid)触发，
    // 直调控制器不走该校验路径，Bean Validation 属框架契约不在此单测范围。
}
