package com.edumerge.service;

import com.edumerge.dto.ChapterMasteryResponse;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.dto.ChapterMasteryResponse.ChapterNode;
import com.edumerge.entity.Document;
import com.edumerge.entity.DocumentOutline;
import com.edumerge.entity.Flashcard;
import com.edumerge.entity.Quiz;
import com.edumerge.entity.QuizAttempt;
import com.edumerge.mapper.FlashcardMapper;
import com.edumerge.mapper.QuizAttemptMapper;
import com.edumerge.mapper.QuizMapper;
import com.edumerge.security.AuthUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChapterMasteryServiceTest {

    private static final long DOC_ID = 7L;
    private static final long USER_ID = 1L;

    @Mock private DocumentService documentService;
    @Mock private DocumentOutlineService outlineService;
    @Mock private QuizMapper quizMapper;
    @Mock private QuizAttemptMapper quizAttemptMapper;
    @Mock private FlashcardMapper flashcardMapper;

    private ChapterMasteryService service;

    /** 大纲：s1(父) → s1-1, s1-2 ；s2 无子节点 */
    private static final String OUTLINE_JSON = """
            {"title":"T","sections":[
              {"id":"s1","title":"第一章","level":1,"children":[
                 {"id":"s1-1","title":"节一","level":2,"children":[]},
                 {"id":"s1-2","title":"节二","level":2,"children":[]}]},
              {"id":"s2","title":"第二章","level":1,"children":[]}
            ]}""";

    /** MyBatis-Plus 的 Lambda 列名解析需要实体表元数据（单元测试中无 SqlSession 时手动初始化） */
    @BeforeAll
    static void initTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        for (Class<?> entity : List.of(Quiz.class, Flashcard.class, QuizAttempt.class)) {
            TableInfoHelper.initTableInfo(assistant, entity);
        }
    }

    @BeforeEach
    void setUp() {
        service = new ChapterMasteryService(documentService, outlineService, quizMapper,
                quizAttemptMapper, flashcardMapper, new ObjectMapper());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthUser(USER_ID, "testuser", "USER"), null, List.of()));
        Document doc = new Document();
        doc.setId(DOC_ID);
        doc.setTitle("操作系统");
        lenient().when(documentService.getById(DOC_ID)).thenReturn(doc);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void outline(String json) {
        when(outlineService.getByDocId(DOC_ID)).thenReturn(
                DocumentOutline.builder().docId(DOC_ID).outlineJson(json).version(1).build());
    }

    private static Quiz quiz(long id, String sectionId) {
        return Quiz.builder().id(id).sectionId(sectionId).build();
    }

    private static Flashcard card(long id, String sectionId, LocalDateTime nextReviewAt) {
        return Flashcard.builder().id(id).sectionId(sectionId).nextReviewAt(nextReviewAt).build();
    }

    private static QuizAttempt attempt(long id, String type, LocalDateTime at, String details) {
        return QuizAttempt.builder().id(id).attemptType(type).createdAt(at).answerDetails(details).build();
    }

    private static ChapterNode find(List<ChapterNode> nodes, String id) {
        for (ChapterNode n : nodes) {
            if (id.equals(n.getSectionId())) return n;
            ChapterNode hit = find(n.getChildren(), id);
            if (hit != null) return hit;
        }
        return null;
    }

    @Test
    void crossUserDocument_isRejectedBeforeAnyQuery() {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnership(DOC_ID);

        assertThrows(ResponseStatusException.class, () -> service.calculate(DOC_ID));
        verifyNoInteractions(outlineService, quizMapper, quizAttemptMapper, flashcardMapper);
    }

    @Test
    void latestAnswerPerQuestion_repeatedAttemptsAreNotDoubleCounted() {
        outline(OUTLINE_JSON);
        when(quizMapper.selectList(any())).thenReturn(List.of(quiz(1L, "s1-1")));
        // 同一题先错后对：最新一次为对，应只计 1 题、正确率 100
        when(quizAttemptMapper.selectList(any())).thenReturn(List.of(
                attempt(2L, "QUIZ", LocalDateTime.of(2026, 1, 2, 10, 0), "[{\"quizId\":1,\"correct\":true}]"),
                attempt(1L, "QUIZ", LocalDateTime.of(2026, 1, 1, 10, 0), "[{\"quizId\":1,\"correct\":false}]")));
        when(flashcardMapper.selectList(any())).thenReturn(List.of());

        ChapterMasteryResponse res = service.calculate(DOC_ID);

        ChapterNode s11 = find(res.getChapters(), "s1-1");
        assertEquals(1, s11.getQuestionCount());
        assertEquals(1, s11.getAnswered());
        assertEquals(0, s11.getWrong());
        assertEquals(100.0, s11.getAccuracy());
        assertEquals("MASTERED", s11.getStatus());
        assertEquals(1, res.getAnsweredQuestions());
    }

    @Test
    void subjectDeckAnswersWithNullDocIdStillCountForTheirRealChapter() {
        outline(OUTLINE_JSON);
        Quiz q = quiz(1L, "s2");
        q.setDeckId(900L);
        when(quizMapper.selectList(any())).thenReturn(List.of(q));
        QuizAttempt subjectAttempt = attempt(1L, "QUIZ", LocalDateTime.of(2026, 1, 1, 10, 0),
                "[{\"quizId\":1,\"correct\":true},{\"quizId\":999,\"correct\":false}]");
        subjectAttempt.setDocId(null);
        subjectAttempt.setSubjectId(10L);
        subjectAttempt.setDeckId(900L);
        when(quizAttemptMapper.selectList(any())).thenAnswer(inv -> {
            String sql = ((LambdaQueryWrapper<?>) inv.getArgument(0)).getSqlSegment();
            assertTrue(sql.contains("deck_id IN"), "学科作答必须通过本文档题目所在卡组纳入查询");
            assertTrue(sql.contains("user_id ="));
            assertTrue(sql.contains("attempt_type ="));
            return List.of(subjectAttempt);
        });
        when(flashcardMapper.selectList(any())).thenReturn(List.of());

        ChapterMasteryResponse result = service.calculate(DOC_ID);

        assertEquals(1, result.getAnsweredQuestions());
        assertEquals(1, find(result.getChapters(), "s2").getAnswered());
        assertEquals(100.0, find(result.getChapters(), "s2").getAccuracy());
        assertEquals(0, find(result.getChapters(), "s2").getWrong());
    }

    @Test
    void reviewAttempts_areExcludedFromMastery() {
        outline(OUTLINE_JSON);
        when(quizMapper.selectList(any())).thenReturn(List.of(quiz(1L, "s2")));
        when(quizAttemptMapper.selectList(any())).thenReturn(List.of(
                attempt(1L, "REVIEW", LocalDateTime.of(2026, 1, 1, 10, 0), "[{\"quizId\":1,\"correct\":true}]")));
        when(flashcardMapper.selectList(any())).thenReturn(List.of());

        ChapterMasteryResponse res = service.calculate(DOC_ID);

        ChapterNode s2 = find(res.getChapters(), "s2");
        assertEquals(0, s2.getAnswered());
        assertNull(s2.getAccuracy());
        assertEquals("NOT_PRACTICED", s2.getStatus());
        assertEquals(0, res.getAnsweredQuestions());
    }

    @Test
    void parentChapter_includesChildrenWithoutDuplicatingQuestions() {
        outline(OUTLINE_JSON);
        when(quizMapper.selectList(any())).thenReturn(List.of(
                quiz(1L, "s1-1"), quiz(2L, "s1-2"), quiz(3L, "s1-2")));
        when(quizAttemptMapper.selectList(any())).thenReturn(List.of(
                attempt(1L, "QUIZ", LocalDateTime.of(2026, 1, 1, 9, 0),
                        "[{\"quizId\":1,\"correct\":true},{\"quizId\":2,\"correct\":false}]")));
        when(flashcardMapper.selectList(any())).thenReturn(List.of(
                card(10L, "s1-1", LocalDateTime.now().minusDays(1)),
                card(11L, "s1-2", LocalDateTime.now().plusDays(3))));

        ChapterMasteryResponse res = service.calculate(DOC_ID);

        ChapterNode parent = find(res.getChapters(), "s1");
        assertEquals(3, parent.getQuestionCount());
        assertEquals(2, parent.getAnswered());
        assertEquals(1, parent.getWrong());
        assertEquals(50.0, parent.getAccuracy());
        assertEquals(2, parent.getCardCount());
        assertEquals(1, parent.getDueCards());
        assertEquals("LEARNING", parent.getStatus());

        ChapterNode s11 = find(res.getChapters(), "s1-1");
        assertEquals(1, s11.getQuestionCount());
        assertEquals(1, s11.getDueCards());
        assertEquals("MASTERED", s11.getStatus());

        ChapterNode s12 = find(res.getChapters(), "s1-2");
        assertEquals(2, s12.getQuestionCount());
        assertEquals(1, s12.getAnswered());
        assertEquals(0, s12.getDueCards());
        assertEquals(1, s12.getWrong());
        assertEquals("LEARNING", s12.getStatus());
    }

    @Test
    void unmappedAndUncoveredItems_areNeverDistributed() {
        outline(OUTLINE_JSON);
        when(quizMapper.selectList(any())).thenReturn(List.of(
                quiz(1L, null), quiz(2L, "ghost-section"), quiz(3L, "s2")));
        when(quizAttemptMapper.selectList(any())).thenReturn(List.of(
                attempt(1L, "QUIZ", LocalDateTime.of(2026, 1, 1, 9, 0),
                        "[{\"quizId\":1,\"correct\":true},{\"quizId\":2,\"correct\":true}]")));
        when(flashcardMapper.selectList(any())).thenReturn(List.of(card(5L, null, null)));

        ChapterMasteryResponse res = service.calculate(DOC_ID);

        assertTrue(res.isHasOutline());
        assertEquals(3, res.getTotalQuestions());
        assertEquals(2, res.getAnsweredQuestions());
        assertEquals(2, res.getUnmappedQuestions());
        assertEquals(1, res.getUnmappedCards());
        ChapterNode s2 = find(res.getChapters(), "s2");
        assertEquals(1, s2.getQuestionCount());
        assertEquals(0, s2.getAnswered());
        assertEquals("NOT_PRACTICED", s2.getStatus());
        ChapterNode s1 = find(res.getChapters(), "s1");
        assertEquals("NO_QUESTIONS", s1.getStatus());
        assertNull(s1.getAccuracy());
    }

    @Test
    void nullOrIllegalOutlineJson_isSafeAndReportsNoOutline() {
        when(quizMapper.selectList(any())).thenReturn(List.of(quiz(1L, "s1")));
        when(quizAttemptMapper.selectList(any())).thenReturn(List.of(
                attempt(1L, "QUIZ", LocalDateTime.of(2026, 1, 1, 9, 0), "not-json[")));
        when(flashcardMapper.selectList(any())).thenReturn(List.of());

        // 无大纲记录
        ChapterMasteryResponse none = service.calculate(DOC_ID);
        assertFalse(none.isHasOutline());
        assertTrue(none.getChapters().isEmpty());
        assertEquals(1, none.getUnmappedQuestions());

        // 非法 JSON
        outline("{broken");
        ChapterMasteryResponse broken = service.calculate(DOC_ID);
        assertFalse(broken.isHasOutline());
        assertTrue(broken.getChapters().isEmpty());
        assertEquals(0, broken.getAnsweredQuestions());
    }

    @Test
    void parseDetails_ignoresMalformedEntries() {
        Map<Long, Boolean> parsed = service.parseDetails(
                "[{\"quizId\":\"3\",\"correct\":\"true\"},{\"correct\":true},{\"quizId\":4,\"correct\":null}]");
        assertEquals(Map.of(3L, true), parsed);
        assertTrue(service.parseDetails(null).isEmpty());
        assertTrue(service.parseDetails("{}").isEmpty());
    }
}
