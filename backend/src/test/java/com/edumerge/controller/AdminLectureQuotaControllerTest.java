package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.service.LectureService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminLectureQuotaControllerTest {

    @Mock private LectureService lectureService;

    @InjectMocks
    private AdminLectureQuotaController controller;

    @Test
    void list_returnsQuotaUsersFromService() {
        List<Map<String, Object>> users = List.of(Map.of(
                "userId", 1L,
                "username", "testuser",
                "limit", 5,
                "used", 3L,
                "remaining", 2L));
        when(lectureService.listQuotaUsers()).thenReturn(users);

        Result<List<Map<String, Object>>> result = controller.list();

        assertEquals(0, result.getCode());
        assertEquals(users, result.getData());
    }

    @Test
    void update_callsServiceAndReturnsUpdatedList() {
        List<Map<String, Object>> updated = List.of(Map.of(
                "userId", 1L,
                "username", "testuser",
                "limit", 8,
                "used", 3L,
                "remaining", 5L));
        when(lectureService.listQuotaUsers()).thenReturn(updated);

        Result<List<Map<String, Object>>> result = controller.update(1L, Map.of("limit", 8));

        verify(lectureService).updateQuotaLimit(1L, 8);
        assertEquals(0, result.getCode());
        assertEquals(updated, result.getData());
    }

    @Test
    void update_rejectsNonNumericLimit() {
        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller.update(1L, Map.of("limit", "8")));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
    }
}
