package com.edumerge.service;

import com.edumerge.ai.AiQuizGenerator;
import com.edumerge.common.exception.PreconditionFailedException;
import com.edumerge.entity.CardDeck;
import com.edumerge.entity.Document;
import com.edumerge.entity.MasteredQuiz;
import com.edumerge.entity.Quiz;
import com.edumerge.entity.QuizAttempt;
import com.edumerge.entity.SectionCoverage;
import com.edumerge.mapper.CardDeckMapper;
import com.edumerge.mapper.MasteredQuizMapper;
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
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 错题变式（B4）服务层单测：全部依赖 mock，不接 AI / 数据库。
 * 覆盖：所有权、错题本与已掌握排除、跨文档/非法选择、章节归属与 chunk 范围、重复题剔除、事务边界。
 */
class QuizVariationServiceTest {

    private static final long USER = 7L;
    private static final long DOC = 1L;

    private QuizMapper quizMapper;
    private QuizAttemptMapper attemptMapper;
    private MasteredQuizMapper masteredMapper;
    private CardDeckMapper deckMapper;
    private AiQuizGenerator ai;
    private DocumentService documentService;
    private SectionCoverageService coverageService;
    private SectionAttributionService sectionAttributionService;
    private PlatformTransactionManager txManager;
    private QuizService service;

    @Test
    void variationUsesStoredOutlineWhenExamCoverageIsMissing() {
        addQuiz(1L, DOC, "s1", "SINGLE", "原题");
        setWrongAnswers(1L);
        when(sectionAttributionService.findScope(DOC, "s1")).thenReturn(
                new SectionAttributionService.SectionScope("s1", "概率", 0, 2));
        var plan = service.prepareVariation(DOC, List.of(1L));
        assertEquals(0, plan.startChunk());
        assertEquals(2, plan.endChunk());
        assertEquals("概率", plan.sectionTitle());
    }

    /** 模拟数据库中的全部测验题（含本文档与他文档） */
    private List<Quiz> db;
    private List<MasteredQuiz> masteredRows;

    /** MyBatis-Plus Lambda 查询需要实体元数据缓存（与 ChapterMasteryServiceTest 同款初始化） */
    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        for (Class<?> entity : List.of(Quiz.class, QuizAttempt.class, CardDeck.class, MasteredQuiz.class)) {
            TableInfoHelper.initTableInfo(assistant, entity);
        }
    }

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthUser(USER, "u" + USER, "USER"), null, List.of()));

        quizMapper = mock(QuizMapper.class);
        attemptMapper = mock(QuizAttemptMapper.class);
        masteredMapper = mock(MasteredQuizMapper.class);
        deckMapper = mock(CardDeckMapper.class);
        ai = mock(AiQuizGenerator.class);
        documentService = mock(DocumentService.class);
        coverageService = mock(SectionCoverageService.class);
        sectionAttributionService = mock(SectionAttributionService.class);
        txManager = mock(PlatformTransactionManager.class);

        service = new QuizService(quizMapper, attemptMapper, masteredMapper, deckMapper,
                mock(CardDeckService.class), ai, mock(SessionService.class), documentService,
                mock(StatsService.class), mock(LearnerMemoryService.class), mock(SubjectService.class),
                new ObjectMapper(), coverageService, new TransactionTemplate(txManager), sectionAttributionService);

        Document doc = new Document();
        doc.setId(DOC);
        doc.setDocumentId("uuid-doc-1");
        doc.setUserId(USER);
        when(documentService.getById(DOC)).thenReturn(doc);

        db = new ArrayList<>();
        masteredRows = new ArrayList<>();
        when(quizMapper.selectList(any())).thenAnswer(inv -> db.stream()
                .filter(q -> q.getDocId().equals(DOC)).collect(Collectors.toList()));
        when(quizMapper.selectBatchIds(anyCollection())).thenAnswer(inv -> {
            Collection<?> ids = inv.getArgument(0);
            return db.stream().filter(q -> ids.contains(q.getId())).collect(Collectors.toList());
        });
        when(masteredMapper.selectList(any())).thenAnswer(inv -> masteredRows);
        doAnswer(inv -> {
            CardDeck d = inv.getArgument(0);
            d.setId(55L);
            return 1;
        }).when(deckMapper).insert(any(CardDeck.class));
        when(coverageService.getByDocAndSection(anyLong(), anyString())).thenReturn(null);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ───────── helpers ─────────

    private Quiz addQuiz(long id, long docId, String sectionId, String type, String question) {
        Quiz q = Quiz.builder().id(id).docId(docId).userId(USER).sectionId(sectionId).quizType(type)
                .question(question).answer("A. 正确项").options("[\"A. 正确项\",\"B. 干扰项\"]")
                .explanation("解析").sourceSegment("原文片段-" + id).status("ACTIVE").build();
        db.add(q);
        return q;
    }

    /** 当前用户在 DOC 的答题记录：指定 quizId 全部判错（可包含他文档题号，模拟伪造） */
    private void setWrongAnswers(Long... quizIds) {
        String details = Arrays.stream(quizIds)
                .map(id -> "{\"quizId\":" + id + ",\"correct\":false}")
                .collect(Collectors.joining(",", "[", "]"));
        QuizAttempt a = new QuizAttempt();
        a.setId(100L);
        a.setDocId(DOC);
        a.setUserId(USER);
        a.setAttemptType("QUIZ");
        a.setAnswerDetails(details);
        when(attemptMapper.selectList(any())).thenReturn(List.of(a));
    }

    private void mastered(Long... quizIds) {
        for (Long id : quizIds) {
            masteredRows.add(MasteredQuiz.builder().userId(USER).quizId(id).build());
        }
    }

    /** AI 桩：每个种子返回一道新题干 "变式-{seedId}" */
    private void aiReturnsFreshVariantForEachSeed() {
        when(ai.generateVariant(anyLong(), anyLong(), any(Quiz.class), any(), any(), any(), anyList()))
                .thenAnswer(inv -> {
                    Quiz seed = inv.getArgument(2);
                    return List.of(variantOf(seed, "变式-" + seed.getId()));
                });
    }

    private Quiz variantOf(Quiz seed, String question) {
        return Quiz.builder().question(question).options(seed.getOptions()).answer(seed.getAnswer())
                .quizType(seed.getQuizType()).explanation("变式解析").difficulty(2).status("ACTIVE")
                .verifyStatus("UNVERIFIED").build();
    }

    // ───────── 所有权 ─────────

    @Test
    void generateVariations_foreignDocument_forbiddenBeforeAnyAiOrDbWrite() {
        addQuiz(1L, DOC, "s1", "SINGLE", "原题");
        setWrongAnswers(1L);
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnership(DOC);

        assertThrows(ResponseStatusException.class, () -> service.generateVariations(DOC, List.of(1L)));

        verifyNoInteractions(ai);
        verify(deckMapper, never()).insert(any(CardDeck.class));
        verify(quizMapper, never()).insert(anyList(), anyInt());
    }

    @Test
    void generateVariations_documentNotReady_rejectedWithoutAi() {
        addQuiz(1L, DOC, "s1", "SINGLE", "原题");
        setWrongAnswers(1L);
        Document notReady = new Document();
        notReady.setId(DOC);
        notReady.setUserId(USER);
        notReady.setDocumentId(null);
        when(documentService.getById(DOC)).thenReturn(notReady);

        assertThrows(PreconditionFailedException.class, () -> service.generateVariations(DOC, List.of(1L)));
        verifyNoInteractions(ai);
    }

    // ───────── 错题本 / 已掌握 / 跨文档 ─────────

    @Test
    void generateVariations_noErrorsInBook_rejectedBeforeAi() {
        addQuiz(1L, DOC, "s1", "SINGLE", "原题");
        setWrongAnswers(); // 错题本为空

        assertThrows(PreconditionFailedException.class, () -> service.generateVariations(DOC, null));
        verifyNoInteractions(ai);
    }

    @Test
    void generateVariations_autoSelection_skipsMasteredErrors() {
        addQuiz(1L, DOC, "s1", "SINGLE", "题一");
        addQuiz(2L, DOC, "s1", "SINGLE", "题二");
        setWrongAnswers(1L, 2L);
        mastered(1L);
        aiReturnsFreshVariantForEachSeed();

        List<Quiz> result = service.generateVariations(DOC, null);

        ArgumentCaptor<Quiz> seed = ArgumentCaptor.forClass(Quiz.class);
        verify(ai, times(1)).generateVariant(eq(DOC), eq(USER), seed.capture(), any(), any(), any(), anyList());
        assertEquals(2L, seed.getValue().getId(), "已掌握的题 1 必须被排除");
        assertEquals(1, result.size());
    }

    @Test
    void generateVariations_allMastered_rejectedForAutoAndExplicit() {
        addQuiz(1L, DOC, "s1", "SINGLE", "题一");
        setWrongAnswers(1L);
        mastered(1L);

        assertThrows(PreconditionFailedException.class, () -> service.generateVariations(DOC, null));
        assertThrows(PreconditionFailedException.class, () -> service.generateVariations(DOC, List.of(1L)));
        verifyNoInteractions(ai);
    }

    @Test
    void generateVariations_seedFromOtherDocument_rejectedEvenIfInForgedAnswerRecord() {
        addQuiz(1L, DOC, "s1", "SINGLE", "本文档错题");
        addQuiz(9L, 2L, "s1", "SINGLE", "他人文档的题");
        // 答题记录被伪造：把他文档的 quizId 写进了本文档的答题明细
        setWrongAnswers(1L, 9L);

        assertThrows(PreconditionFailedException.class, () -> service.generateVariations(DOC, List.of(9L)));
        assertThrows(PreconditionFailedException.class, () -> service.generateVariations(DOC, List.of(1L, 9L)));
        verifyNoInteractions(ai);
    }

    @Test
    void generateVariations_seedNotInErrorBookOrNonexistent_rejected() {
        addQuiz(1L, DOC, "s1", "SINGLE", "原题");
        addQuiz(3L, DOC, "s1", "SINGLE", "答对过的题");
        setWrongAnswers(1L);

        assertThrows(PreconditionFailedException.class, () -> service.generateVariations(DOC, List.of(3L)));
        assertThrows(PreconditionFailedException.class, () -> service.generateVariations(DOC, List.of(404L)));
        verifyNoInteractions(ai);
    }

    @Test
    void generateVariations_invalidSelections_rejectedBeforeAi() {
        addQuiz(1L, DOC, "s1", "SINGLE", "原题");
        setWrongAnswers(1L);

        assertThrows(PreconditionFailedException.class, () -> service.generateVariations(DOC, List.of()));
        assertThrows(PreconditionFailedException.class, () -> service.generateVariations(DOC, Arrays.asList(1L, null)));
        assertThrows(PreconditionFailedException.class, () -> service.generateVariations(DOC, List.of(0L)));
        assertThrows(PreconditionFailedException.class, () -> service.generateVariations(DOC, List.of(-3L)));
        assertThrows(PreconditionFailedException.class, () ->
                service.generateVariations(DOC, List.of(1L, 2L, 3L, 4L, 5L, 6L)));
        verifyNoInteractions(ai);
    }

    @Test
    void generateVariations_mixedSections_rejectedBeforeAi() {
        addQuiz(1L, DOC, "s1", "SINGLE", "第一章题");
        addQuiz(2L, DOC, "s2", "SINGLE", "第二章题");
        setWrongAnswers(1L, 2L);

        assertThrows(PreconditionFailedException.class, () -> service.generateVariations(DOC, List.of(1L, 2L)));
        verifyNoInteractions(ai);
    }

    // ───────── 章节归属与 chunk 范围 ─────────

    @Test
    void generateVariations_sectionCoverage_usesOwnRangeAndInheritsSection() {
        addQuiz(1L, DOC, "s1-2", "MULTI", "原题");
        setWrongAnswers(1L);
        SectionCoverage cov = SectionCoverage.builder().docId(DOC).sectionId("s1-2")
                .sectionTitle("第二章 数据结构").startChunk(3).endChunk(7).build();
        when(coverageService.getByDocAndSection(DOC, "s1-2")).thenReturn(cov);
        aiReturnsFreshVariantForEachSeed();

        List<Quiz> result = service.generateVariations(DOC, List.of(1L));

        ArgumentCaptor<Integer> start = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> end = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<String> title = ArgumentCaptor.forClass(String.class);
        verify(ai).generateVariant(eq(DOC), eq(USER), any(Quiz.class), title.capture(),
                start.capture(), end.capture(), anyList());
        assertEquals(3, start.getValue());
        assertEquals(7, end.getValue());
        assertEquals("第二章 数据结构", title.getValue());

        // 卡组与题目 sectionId 同步，且挂在 QUIZ 卡组下
        ArgumentCaptor<CardDeck> deck = ArgumentCaptor.forClass(CardDeck.class);
        verify(deckMapper).insert(deck.capture());
        assertEquals("s1-2", deck.getValue().getSectionId());
        assertEquals("QUIZ", deck.getValue().getType());
        assertEquals(DOC, deck.getValue().getDocId());

        assertEquals(1, result.size());
        assertEquals("s1-2", result.get(0).getSectionId());
        assertEquals(55L, result.get(0).getDeckId());
    }

    @Test
    void generateVariations_sectionWithoutCoverage_passesNoRangeAndNeverRetrievesAcrossChapters() {
        addQuiz(1L, DOC, "s9", "SINGLE", "原题");
        setWrongAnswers(1L);
        when(coverageService.getByDocAndSection(DOC, "s9")).thenReturn(null);
        aiReturnsFreshVariantForEachSeed();

        List<Quiz> result = service.generateVariations(DOC, List.of(1L));

        ArgumentCaptor<Integer> start = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> end = ArgumentCaptor.forClass(Integer.class);
        verify(ai).generateVariant(eq(DOC), eq(USER), any(Quiz.class), isNull(),
                start.capture(), end.capture(), anyList());
        assertNull(start.getValue(), "无章节覆盖记录时不得臆造 chunk 范围");
        assertNull(end.getValue());
        assertEquals("s9", result.get(0).getSectionId());
    }

    @Test
    void generateVariations_noSectionOnSeed_createsDeckWithoutSection() {
        addQuiz(1L, DOC, null, "SINGLE", "无章节原题");
        setWrongAnswers(1L);
        aiReturnsFreshVariantForEachSeed();

        List<Quiz> result = service.generateVariations(DOC, null);

        verify(coverageService, never()).getByDocAndSection(anyLong(), anyString());
        assertNull(result.get(0).getSectionId());
    }

    // ───────── 重复题剔除 ─────────

    @Test
    void generateVariations_exactDuplicateStem_droppedDeterministically() {
        addQuiz(1L, DOC, "s1", "SINGLE", "下列说法正确的是");
        addQuiz(2L, DOC, "s1", "SINGLE", "B 题");
        addQuiz(3L, DOC, "s1", "SINGLE", "Existing Question");
        setWrongAnswers(1L, 2L);
        // 种子 1 的变式与原题仅空白/大小写不同 → 视为完全相同题干，剔除
        when(ai.generateVariant(anyLong(), anyLong(), argThat(q -> q != null && q.getId() == 1L),
                any(), any(), any(), anyList()))
                .thenAnswer(inv -> List.of(variantOf(inv.getArgument(2), "下列说法 正确的是")));
        // 种子 2 的变式与已有题（题 3，大小写不同）重复 → 剔除；再给一道全新题
        when(ai.generateVariant(anyLong(), anyLong(), argThat(q -> q != null && q.getId() == 2L),
                any(), any(), any(), anyList()))
                .thenAnswer(inv -> List.of(variantOf(inv.getArgument(2), "existing question")));

        assertThrows(IllegalStateException.class, () -> service.generateVariations(DOC, List.of(1L, 2L)));
        verify(deckMapper, never()).insert(any(CardDeck.class));
        verify(quizMapper, never()).insert(anyList(), anyInt());
    }

    @Test
    void generateVariations_partialDuplicates_keepFreshVariantsOnly() {
        addQuiz(1L, DOC, "s1", "SINGLE", "下列说法正确的是");
        addQuiz(2L, DOC, "s1", "SINGLE", "B 题");
        setWrongAnswers(1L, 2L);
        when(ai.generateVariant(anyLong(), anyLong(), argThat(q -> q != null && q.getId() == 1L),
                any(), any(), any(), anyList()))
                .thenAnswer(inv -> List.of(variantOf(inv.getArgument(2), "下列说法正确的是")));
        when(ai.generateVariant(anyLong(), anyLong(), argThat(q -> q != null && q.getId() == 2L),
                any(), any(), any(), anyList()))
                .thenAnswer(inv -> List.of(variantOf(inv.getArgument(2), "全新的变式题干")));

        List<Quiz> result = service.generateVariations(DOC, List.of(1L, 2L));

        assertEquals(1, result.size());
        assertEquals("全新的变式题干", result.get(0).getQuestion());
        verify(quizMapper).insert(argThat((List<Quiz> l) -> l.size() == 1), eq(50));
    }

    @Test
    void generateVariations_passesExistingQuestionsToGeneratorForDedup() {
        addQuiz(1L, DOC, "s1", "SINGLE", "原题");
        addQuiz(5L, DOC, "s1", "SINGLE", "已有的另一题");
        setWrongAnswers(1L);
        aiReturnsFreshVariantForEachSeed();

        service.generateVariations(DOC, List.of(1L));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> existing = ArgumentCaptor.forClass(List.class);
        verify(ai).generateVariant(eq(DOC), eq(USER), any(Quiz.class), any(), any(), any(), existing.capture());
        assertTrue(existing.getValue().contains("原题"));
        assertTrue(existing.getValue().contains("已有的另一题"));
    }

    // ───────── 失败隔离 / 事务边界 / 不污染统计 ─────────

    @Test
    void generateVariations_oneSeedFails_otherSeedsStillPersist() {
        addQuiz(1L, DOC, "s1", "SINGLE", "题一");
        addQuiz(2L, DOC, "s1", "SINGLE", "题二");
        setWrongAnswers(1L, 2L);
        when(ai.generateVariant(anyLong(), anyLong(), argThat(q -> q != null && q.getId() == 1L),
                any(), any(), any(), anyList())).thenThrow(new IllegalStateException("LLM 超时"));
        when(ai.generateVariant(anyLong(), anyLong(), argThat(q -> q != null && q.getId() == 2L),
                any(), any(), any(), anyList()))
                .thenAnswer(inv -> List.of(variantOf(inv.getArgument(2), "题二的变式")));

        List<Quiz> result = service.generateVariations(DOC, List.of(1L, 2L));

        assertEquals(1, result.size());
        assertEquals("题二的变式", result.get(0).getQuestion());
    }

    @Test
    void generateVariations_llmNeverRunsInsideDbTransaction_andWriteIsSingleShortTx() {
        addQuiz(1L, DOC, "s1", "SINGLE", "题一");
        addQuiz(2L, DOC, "s1", "SINGLE", "题二");
        setWrongAnswers(1L, 2L);
        List<Long> txStartsSeenByLlm = new ArrayList<>();
        when(ai.generateVariant(anyLong(), anyLong(), any(Quiz.class), any(), any(), any(), anyList()))
                .thenAnswer(inv -> {
                    txStartsSeenByLlm.add(txStarts());
                    Quiz seed = inv.getArgument(2);
                    return List.of(variantOf(seed, "变式-" + seed.getId()));
                });

        service.generateVariations(DOC, List.of(1L, 2L));

        assertEquals(List.of(0L, 0L), txStartsSeenByLlm, "LLM 调用期间不得持有 DB 事务");
        assertEquals(1L, txStarts(), "仅落库阶段开启一次短事务");
    }

    @Test
    void generateVariations_neverWritesAnswerAttempts() {
        addQuiz(1L, DOC, "s1", "SINGLE", "题一");
        setWrongAnswers(1L);
        aiReturnsFreshVariantForEachSeed();

        service.generateVariations(DOC, List.of(1L));

        verify(attemptMapper, never()).insert(any(QuizAttempt.class));
    }

    private long txStarts() {
        return mockingDetailsCount("getTransaction");
    }

    private long mockingDetailsCount(String method) {
        return org.mockito.Mockito.mockingDetails(txManager).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals(method)).count();
    }
}
