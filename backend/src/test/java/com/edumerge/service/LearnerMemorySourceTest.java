package com.edumerge.service;

import com.edumerge.common.exception.BusinessException;
import com.edumerge.common.exception.GlobalExceptionHandler;
import com.edumerge.dto.ChatContextResponse;
import com.edumerge.entity.ChatHistory;
import com.edumerge.entity.Flashcard;
import com.edumerge.entity.LearnerMemory;
import com.edumerge.entity.Quiz;
import com.edumerge.entity.QuizAttempt;
import com.edumerge.mapper.ChatHistoryMapper;
import com.edumerge.mapper.FlashcardMapper;
import com.edumerge.mapper.LearnerMemoryMapper;
import com.edumerge.mapper.QuizAttemptMapper;
import com.edumerge.mapper.QuizMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * A2 记忆透明：所有权、非法 evidence、来源删除、软删 404。全部 mock，不依赖数据库。
 */
@ExtendWith(MockitoExtension.class)
class LearnerMemorySourceTest {

    private static final long ME = 1L;
    private static final long OTHER = 2L;

    @Mock private LearnerMemoryMapper memoryMapper;
    @Mock private QuizAttemptMapper quizAttemptMapper;
    @Mock private FlashcardMapper flashcardMapper;
    @Mock private ChatHistoryMapper chatHistoryMapper;
    @Mock private QuizMapper quizMapper;

    private LearnerMemoryService service;

    @BeforeEach
    void setUp() {
        service = new LearnerMemoryService(memoryMapper, new ObjectMapper(),
                quizAttemptMapper, flashcardMapper, chatHistoryMapper, quizMapper);
    }

    private LearnerMemory memory(long id, long owner, String kind, String evidence) {
        return LearnerMemory.builder().id(id).userId(owner).docId(7L).kind(kind)
                .content("记忆").evidence(evidence).deleted(0).build();
    }

    // ═══════ 所有权 ═══════

    @Test
    void resolveSource_otherUsersMemory_throwsNotFoundWithoutLookingUpSource() {
        when(memoryMapper.selectById(100L)).thenReturn(memory(100L, OTHER, "WEAK", "quizAttemptId=5"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.resolveSource(ME, 100L));

        assertEquals(404, ex.getCode());
        verifyNoInteractions(quizAttemptMapper, flashcardMapper, chatHistoryMapper, quizMapper);
    }

    @Test
    void resolveSource_softDeletedMemory_throwsNotFound() {
        // @TableLogic 下 selectById 对已软删记录返回 null
        when(memoryMapper.selectById(100L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.resolveSource(ME, 100L));
        assertEquals(404, ex.getCode());
    }

    @Test
    void deleteOwned_softDeletedOrForeignMemory_throws404AndNeverUpdates() {
        when(memoryMapper.selectById(100L)).thenReturn(null);
        when(memoryMapper.selectById(101L)).thenReturn(memory(101L, OTHER, "WEAK", null));

        assertEquals(404, assertThrows(BusinessException.class, () -> service.deleteOwned(ME, 100L)).getCode());
        assertEquals(404, assertThrows(BusinessException.class, () -> service.deleteOwned(ME, 101L)).getCode());
        verify(memoryMapper, never()).deleteById(any(Long.class));
    }

    @Test
    void deleteOwned_ownMemory_softDeletes() {
        LearnerMemory mine = memory(100L, ME, "WEAK", null);
        when(memoryMapper.selectById(100L)).thenReturn(mine);

        service.deleteOwned(ME, 100L);

        verify(memoryMapper).deleteById(100L);
        verify(memoryMapper, never()).updateById(any(LearnerMemory.class));
    }

    @Test
    void notFoundBusinessException_mapsToHttp404NotHttp200() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        var response = handler.handleBusinessException(
                new BusinessException(404, "记忆不存在或已删除"));
        assertEquals(404, response.getStatusCode().value());
    }

    // ═══════ evidence 解析 ═══════

    @Test
    void parseEvidence_acceptsWhitelistedSingleKeyAndIgnoresOtherKeys() {
        var ref = LearnerMemoryService.parseEvidence("quizAttemptId=5, scorePercent=45.0");
        assertNotNull(ref);
        assertEquals("quizAttemptId", ref.key());
        assertEquals(5L, ref.id());
    }

    @Test
    void parseEvidence_rejectsIllegalValues() {
        assertNull(LearnerMemoryService.parseEvidence(null));
        assertNull(LearnerMemoryService.parseEvidence(""));
        assertNull(LearnerMemoryService.parseEvidence("quizAttemptId=abc"));
        assertNull(LearnerMemoryService.parseEvidence("quizAttemptId=0"));
        assertNull(LearnerMemoryService.parseEvidence("quizAttemptId=-3"));
        assertNull(LearnerMemoryService.parseEvidence("quizAttemptId=1; DROP TABLE x"));
        assertNull(LearnerMemoryService.parseEvidence("quizAttemptId=99999999999999999999"));
    }

    @Test
    void parseEvidence_rejectsMultipleWhitelistedKeys() {
        assertNull(LearnerMemoryService.parseEvidence("quizAttemptId=5, flashcardId=3"));
    }

    @Test
    void parseEvidence_ignoresUnknownKeysOnly() {
        assertNull(LearnerMemoryService.parseEvidence("userId=1, scorePercent=45.0"));
    }

    @Test
    void resolveSource_illegalEvidence_returnsNoSourceWithoutAnyLookup() {
        when(memoryMapper.selectById(100L)).thenReturn(memory(100L, ME, "WEAK", "quizAttemptId=abc"));

        ChatContextResponse.MemorySourceResponse res = service.resolveSource(ME, 100L);

        assertEquals("NO_SOURCE", res.getStatus());
        assertNull(res.getSourceType());
        assertTrue(res.getItems().isEmpty());
        verifyNoInteractions(quizAttemptMapper, flashcardMapper, chatHistoryMapper, quizMapper);
    }

    @Test
    void resolveSource_nullEvidence_returnsNoSource() {
        when(memoryMapper.selectById(100L)).thenReturn(memory(100L, ME, "PREF", null));

        assertEquals("NO_SOURCE", service.resolveSource(ME, 100L).getStatus());
    }

    // ═══════ 来源所有权与删除 ═══════

    @Test
    void resolveSource_quizAttemptOwnedByOtherUser_reportsSourceDeletedWithoutContent() {
        when(memoryMapper.selectById(100L)).thenReturn(memory(100L, ME, "WEAK", "quizAttemptId=5"));
        QuizAttempt foreign = QuizAttempt.builder().id(5L).userId(OTHER).answerDetails(
                "[{\"quizId\":9,\"selected\":\"B\",\"correct\":false}]").build();
        when(quizAttemptMapper.selectById(5L)).thenReturn(foreign);

        ChatContextResponse.MemorySourceResponse res = service.resolveSource(ME, 100L);

        assertEquals("SOURCE_DELETED", res.getStatus());
        assertEquals("QUIZ_ATTEMPT", res.getSourceType());
        assertTrue(res.getItems().isEmpty());
        verifyNoInteractions(quizMapper);
    }

    @Test
    void resolveSource_deletedFlashcard_reportsSourceDeleted() {
        when(memoryMapper.selectById(100L)).thenReturn(memory(100L, ME, "WEAK", "flashcardId=3, quality=1"));
        when(flashcardMapper.selectById(3L)).thenReturn(null);

        ChatContextResponse.MemorySourceResponse res = service.resolveSource(ME, 100L);

        assertEquals("SOURCE_DELETED", res.getStatus());
        assertEquals("FLASHCARD", res.getSourceType());
        assertTrue(res.getItems().isEmpty());
    }

    @Test
    void resolveSource_chatHistoryOwnedByOtherUser_reportsSourceDeleted() {
        when(memoryMapper.selectById(100L)).thenReturn(memory(100L, ME, "FACT", "chatHistoryId=8"));
        when(chatHistoryMapper.selectById(8L)).thenReturn(ChatHistory.builder().id(8L).userId(OTHER)
                .query("别人的问题").response("别人的回答").build());

        ChatContextResponse.MemorySourceResponse res = service.resolveSource(ME, 100L);

        assertEquals("SOURCE_DELETED", res.getStatus());
        assertTrue(res.getItems().isEmpty());
    }

    @Test
    void resolveSource_quizWithForeignQuiz_hidesStemAndCapsItemsAtFive() {
        when(memoryMapper.selectById(100L)).thenReturn(memory(100L, ME, "WEAK", "quizAttemptId=5"));
        List<Map<String, Object>> details = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            details.add(Map.of("quizId", (long) i, "selected", "A", "correct", false));
        }
        details.add(Map.of("quizId", 99L, "selected", "C", "correct", true));
        String json;
        try {
            json = new ObjectMapper().writeValueAsString(details);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        when(quizAttemptMapper.selectById(5L)).thenReturn(QuizAttempt.builder().id(5L).userId(ME)
                .docId(7L).scorePercent(12.5).correctCount(1).totalQuestions(8)
                .answerDetails(json).build());
        // 题目 1 属于本人，题目 2 属于他人（应隐藏题干），其余不返回
        when(quizMapper.selectBatchIds(any())).thenReturn(List.of(
                Quiz.builder().id(1L).userId(ME).question("本人题干").answer("B").explanation("解析").build(),
                Quiz.builder().id(2L).userId(OTHER).question("他人题干").answer("C").build()));

        ChatContextResponse.MemorySourceResponse res = service.resolveSource(ME, 100L);

        assertEquals("AVAILABLE", res.getStatus());
        assertEquals(7L, res.getDocId());
        assertEquals(5, res.getItems().size());
        assertEquals("本人题干", res.getItems().get(0).getPrompt());
        assertEquals("（题目已删除或不可访问）", res.getItems().get(1).getPrompt());
        assertNull(res.getItems().get(1).getReference());
        for (ChatContextResponse.SourceItem item : res.getItems()) {
            assertFalse(item.getPrompt().contains("他人题干"));
        }
    }

    @Test
    void resolveSource_ownFlashcard_returnsSelfRatingSummary() {
        when(memoryMapper.selectById(100L)).thenReturn(memory(100L, ME, "WEAK", "flashcardId=3, quality=2"));
        when(flashcardMapper.selectById(3L)).thenReturn(Flashcard.builder().id(3L).userId(ME).docId(7L)
                .question("什么是B+树？").answer("多路平衡搜索树").build());

        ChatContextResponse.MemorySourceResponse res = service.resolveSource(ME, 100L);

        assertEquals("AVAILABLE", res.getStatus());
        assertEquals("卡片自评：模糊", res.getSummary());
        assertEquals("什么是B+树？", res.getItems().get(0).getPrompt());
    }
}
