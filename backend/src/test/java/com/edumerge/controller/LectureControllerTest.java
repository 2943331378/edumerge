package com.edumerge.controller;

import com.edumerge.entity.Lecture;
import com.edumerge.security.AuthUser;
import com.edumerge.service.LectureService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.concurrent.ExecutorService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LectureControllerTest {

    @Mock private LectureService lectureService;
    @Mock private ExecutorService asyncExecutor;

    private LectureController controller;

    @BeforeEach
    void setUp() {
        controller = new LectureController(lectureService, asyncExecutor);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        new AuthUser(1L, "testuser", "USER"), null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void stream_returns429WhenDailyQuotaIsExhausted() {
        Lecture lecture = Lecture.builder().id(1L).docId(10L).build();
        when(lectureService.getById(1L)).thenReturn(lecture);
        when(lectureService.tryBeginGeneration(10L)).thenReturn(true);
        when(lectureService.tryConsumeGenerationQuota(1L)).thenReturn(false);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller.stream(1L, null));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, exception.getStatusCode());
        verify(lectureService).endGeneration(10L);
    }

    @Test
    void stream_returns409WhenAnotherGenerationHoldsTheLock() {
        Lecture lecture = Lecture.builder().id(1L).docId(10L).build();
        when(lectureService.getById(1L)).thenReturn(lecture);
        when(lectureService.tryBeginGeneration(10L)).thenReturn(false);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller.stream(1L, null));

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        verify(lectureService, never()).tryConsumeGenerationQuota(anyLong());
    }
}
