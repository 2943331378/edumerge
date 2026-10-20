package com.edumerge.controller;

import com.edumerge.security.AuthUser;
import com.edumerge.service.ChapterGenerateService;
import com.edumerge.service.DocumentOutlineService;
import com.edumerge.service.DocumentService;
import com.edumerge.service.SectionCoverageService;
import com.edumerge.service.StudyProfileService;
import com.edumerge.service.TodayTaskService;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExamControllerTodayTest {

    @Mock private DocumentService documentService;
    @Mock private StudyProfileService studyProfileService;
    @Mock private SectionCoverageService sectionCoverageService;
    @Mock private ChapterGenerateService chapterGenerateService;
    @Mock private DocumentOutlineService outlineService;
    @Mock private TodayTaskService todayTaskService;

    private ExamController controller;

    @BeforeEach
    void setUp() {
        controller = new ExamController(documentService, studyProfileService, sectionCoverageService,
                chapterGenerateService, outlineService, todayTaskService);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthUser(1L, "testuser", "USER"), null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void getTodayTasks_foreignDocId_rejectedBeforeAnyServiceCall() {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnership(9L);

        assertThrows(ResponseStatusException.class, () -> controller.getTodayTasks(9L));
        verifyNoInteractions(todayTaskService);
    }

    @Test
    void getTodayTasks_withoutDocId_skipsOwnershipAndDelegates() {
        when(todayTaskService.getTodayTasks(null)).thenReturn(Map.of("empty", true));

        var result = controller.getTodayTasks(null);

        verify(documentService, never()).verifyOwnership(any());
        assertEquals(Map.of("empty", true), result.getData());
    }
}
