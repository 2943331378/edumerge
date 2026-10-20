package com.edumerge.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.edumerge.ai.AiQuizGenerator;
import com.edumerge.dto.ChapterMasteryResponse;
import com.edumerge.dto.ChapterMasteryResponse.ChapterNode;
import com.edumerge.dto.LearnerDashboardResponse;
import com.edumerge.entity.Document;
import com.edumerge.entity.MasteredQuiz;
import com.edumerge.entity.Quiz;
import com.edumerge.entity.QuizAttempt;
import com.edumerge.mapper.CardDeckMapper;
import com.edumerge.mapper.DocumentMapper;
import com.edumerge.mapper.MasteredQuizMapper;
import com.edumerge.mapper.QuizAttemptMapper;
import com.edumerge.mapper.QuizMapper;
import com.edumerge.security.AuthUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

/**
 * 今日任务服务测试：使用真实 QuizService（仅 mock 其 mapper / 外部依赖），
 * 错题来源走 QuizService.listUnmasteredErrors 的真实聚合路径。
 */
@ExtendWith(MockitoExtension.class)
class TodayTaskServiceTest {

    private static final long USER_ID = 1L;
    private static final long OTHER_USER_ID = 99L;

    @Mock private LearnerDashboardService dashboardService;
    @Mock private ChapterMasteryService chapterMasteryService;
    @Mock private DocumentMapper documentMapper;
    @Mock private QuizMapper quizMapper;
    @Mock private QuizAttemptMapper quizAttemptMapper;
    @Mock private MasteredQuizMapper masteredQuizMapper;

    private final List<Quiz> quizzes = new ArrayList<>();
    private final List<QuizAttempt> attempts = new ArrayList<>();
    private final List<MasteredQuiz> masteredRows = new ArrayList<>();
    private long nextAttemptId = 1L;

    private TodayTaskService service;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        for (Class<?> entity : List.of(Quiz.class, QuizAttempt.class, MasteredQuiz.class)) {
            TableInfoHelper.initTableInfo(assistant, entity);
        }
    }

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthUser(USER_ID, "testuser", "USER"), null, List.of()));

        QuizService quizService = new QuizService(quizMapper, quizAttemptMapper, masteredQuizMapper,
                mock(CardDeckMapper.class), mock(CardDeckService.class), mock(AiQuizGenerator.class),
                mock(SessionService.class), mock(DocumentService.class), mock(StatsService.class),
                mock(LearnerMemoryService.class), mock(SubjectService.class), new ObjectMapper(),
                mock(SectionCoverageService.class), new TransactionTemplate(mock(PlatformTransactionManager.class)),
                mock(SectionAttributionService.class));
        service = new TodayTaskService(dashboardService, chapterMasteryService, quizService, documentMapper);

        // 模拟 SQL 过滤：当前用户 + attempt_type=QUIZ
        lenient().when(quizAttemptMapper.selectList(any())).thenAnswer(inv -> attempts.stream()
                .filter(a -> a.getUserId() == USER_ID && "QUIZ".equals(a.getAttemptType()))
                .collect(Collectors.toList()));
        // 模拟 selectBatchIds：按 id 返回（不做归属过滤，交由 QuizService 自行校验）
        lenient().when(quizMapper.selectBatchIds(anyCollection())).thenAnswer(inv -> {
            Collection<?> ids = inv.getArgument(0);
            return quizzes.stream().filter(q -> ids.contains(q.getId())).collect(Collectors.toList());
        });
        lenient().when(masteredQuizMapper.selectList(any())).thenAnswer(inv -> masteredRows);
        lenient().when(documentMapper.selectBatchIds(anyCollection())).thenAnswer(inv -> {
            Collection<?> ids = inv.getArgument(0);
            return ids.stream().map(id -> Document.builder().id((Long) id).title("doc" + id).build())
                    .collect(Collectors.toList());
        });
        lenient().when(documentMapper.findFirstUnstartedDoc(any())).thenReturn(null);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ───────── fixtures ─────────

    private static LearnerDashboardResponse dashboard(List<LearnerDashboardResponse.DocDueInfo> due,
                                                      List<LearnerDashboardResponse.DocProgress> progress) {
        return LearnerDashboardResponse.builder()
                .dueDocs(due).topErrors(List.of()).docProgress(progress).build();
    }

    private static LearnerDashboardResponse.DocDueInfo due(long docId, long cnt) {
        return LearnerDashboardResponse.DocDueInfo.builder().docId(docId).docName("doc" + docId).dueCount(cnt).build();
    }

    private static LearnerDashboardResponse.DocProgress progress(long docId, long cards, long quizTotal) {
        return LearnerDashboardResponse.DocProgress.builder().docId(docId).docName("doc" + docId)
                .totalCards(cards).quizTotal(quizTotal).quizAccuracy(-1).build();
    }

    /** 题目归属：docId 为题目所属文档，ownerId 为题目创建者 */
    private void quiz(long id, long docId, long ownerId, boolean deleted) {
        quizzes.add(Quiz.builder().id(id).docId(docId).userId(ownerId).question("q" + id)
                .answer("A").explanation("解析").quizType("SINGLE").deleted(deleted ? 1 : 0).build());
    }

    private void quiz(long id, long docId) {
        quiz(id, docId, USER_ID, false);
    }

    /** 记录一次作答，quizIds 全部判错 */
    private void wrongAttempt(String type, long userId, Long attemptDocId, long... quizIds) {
        String details = Arrays.stream(quizIds)
                .mapToObj(id -> "{\"quizId\":" + id + ",\"correct\":false}")
                .collect(Collectors.joining(",", "[", "]"));
        attempts.add(QuizAttempt.builder().id(nextAttemptId++).userId(userId).docId(attemptDocId)
                .attemptType(type).answerDetails(details).deleted(0).build());
    }

    /** 当前用户正式测验中判错一次 */
    private void wrong(long quizId, long docId) {
        quiz(quizId, docId);
        wrongAttempt("QUIZ", USER_ID, docId, quizId);
    }

    /** 当前用户正式测验中判错 times 次 */
    private void wrongTimes(long quizId, long docId, int times) {
        quiz(quizId, docId);
        for (int i = 0; i < times; i++) wrongAttempt("QUIZ", USER_ID, docId, quizId);
    }

    private void mastered(long... quizIds) {
        for (long id : quizIds) {
            masteredRows.add(MasteredQuiz.builder().userId(USER_ID).quizId(id).build());
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> suggested(Map<String, Object> result) {
        return (List<Map<String, Object>>) result.get("suggested");
    }

    @SuppressWarnings("unchecked")
    private static List<Long> wrongQuizIds(Map<String, Object> result) {
        return ((List<Map<String, Object>>) result.get("wrongQuestions")).stream()
                .map(m -> (Long) m.get("quizId")).toList();
    }

    // ───────── 既有行为 ─────────

    @Test
    void getTodayTasks_ordersDueCardsBeforeWrongQuestionsBeforeUnpracticedDoc() {
        wrong(10, 5);
        when(dashboardService.calculate()).thenReturn(dashboard(
                List.of(due(2, 3)),
                List.of(progress(9, 4, 0))));

        Map<String, Object> result = service.getTodayTasks(null);

        List<Map<String, Object>> s = suggested(result);
        assertEquals(List.of("DUE_CARDS", "WRONG_QUESTIONS", "UNPRACTICED_DOC"),
                s.stream().map(m -> m.get("type")).toList());
        assertEquals(3L, result.get("dueCards"));
        assertEquals(4, s.get(0).get("step"));
        assertEquals("/?doc=2&step=4", s.get(0).get("href"));
        assertEquals(3L, s.get(0).get("count"));
        assertEquals(false, result.get("empty"));
        verify(chapterMasteryService, never()).calculate(any());
    }

    @Test
    void getTodayTasks_excludesMasteredWrongQuestions() {
        wrongTimes(10, 5, 2);
        wrongTimes(11, 5, 4);
        mastered(11);

        List<Map<String, Object>> s = suggested(service.getTodayTasks(null));

        assertEquals(1, s.size());
        assertEquals("WRONG_QUESTIONS", s.get(0).get("type"));
        assertEquals(5L, s.get(0).get("docId"));
        assertEquals(2L, s.get(0).get("count"));
    }

    @Test
    void getTodayTasks_capsSuggestionsAtFive() {
        when(dashboardService.calculate()).thenReturn(dashboard(
                List.of(due(1, 1), due(2, 2), due(3, 3), due(4, 4), due(5, 5), due(6, 6), due(7, 7)),
                List.of()));

        Map<String, Object> result = service.getTodayTasks(null);

        assertEquals(TodayTaskService.MAX_SUGGESTIONS, suggested(result).size());
        assertEquals(28L, result.get("dueCards"));
    }

    @Test
    void getTodayTasks_withDocId_usesWeakAndUnpracticedSections() {
        ChapterNode unpracticed = ChapterNode.builder().sectionId("s1-2").title("节二")
                .questionCount(4).answered(0).status("NOT_PRACTICED").children(List.of()).build();
        ChapterNode weak = ChapterNode.builder().sectionId("s1-1").title("节一")
                .questionCount(5).answered(4).wrong(3).accuracy(25.0).status("LEARNING").children(List.of()).build();
        ChapterNode parent = ChapterNode.builder().sectionId("s1").title("第一章")
                .questionCount(9).answered(4).status("LEARNING").children(List.of(weak, unpracticed)).build();
        when(dashboardService.calculate()).thenReturn(dashboard(List.of(), List.of(progress(7, 2, 0))));
        when(chapterMasteryService.calculate(7L)).thenReturn(ChapterMasteryResponse.builder()
                .docId(7L).docName("操作系统").chapters(List.of(parent)).build());

        Map<String, Object> result = service.getTodayTasks(7L);

        verify(chapterMasteryService).calculate(7L);
        assertEquals(7L, result.get("docId"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> weakSections = (List<Map<String, Object>>) result.get("weakSections");
        assertEquals(1, weakSections.size());
        assertEquals("s1-1", weakSections.get(0).get("sectionId"));
        List<Map<String, Object>> s = suggested(result);
        // 未练习章节优先于未练习文档兜底
        assertEquals(List.of("UNPRACTICED_SECTION"), s.stream().map(m -> m.get("type")).toList());
        assertEquals("s1-2", s.get(0).get("sectionId"));
    }

    @Test
    void getTodayTasks_noData_returnsEmptyStateWithoutSuggestions() {
        when(dashboardService.calculate()).thenReturn(dashboard(List.of(), List.of()));

        Map<String, Object> result = service.getTodayTasks(null);

        assertEquals(true, result.get("empty"));
        assertTrue(suggested(result).isEmpty());
        assertEquals(0L, result.get("dueCards"));
    }

    @Test
    void getTodayTasks_withDocId_scopesDueErrorsAndDocFallbackToThatDoc() {
        wrong(10, 2);
        when(dashboardService.calculate()).thenReturn(dashboard(
                List.of(due(2, 3)),
                List.of(progress(2, 3, 0))));
        when(chapterMasteryService.calculate(7L)).thenReturn(ChapterMasteryResponse.builder()
                .docId(7L).docName("线代").chapters(List.of()).build());

        Map<String, Object> result = service.getTodayTasks(7L);

        // A 文档(2)的到期卡与错题不得出现在 7 号文档的今日任务里
        assertEquals(0L, result.get("dueCards"));
        assertTrue(suggested(result).isEmpty());
        assertTrue(wrongQuizIds(result).isEmpty());
        assertEquals(true, result.get("empty"));
    }

    @Test
    void getTodayTasks_withDocId_docFallbackOnlyUsesThatDoc() {
        when(dashboardService.calculate()).thenReturn(dashboard(
                List.of(), List.of(progress(2, 3, 0))));
        when(chapterMasteryService.calculate(7L)).thenReturn(ChapterMasteryResponse.builder()
                .docId(7L).docName("线代").chapters(List.of()).build());

        List<Map<String, Object>> s = suggested(service.getTodayTasks(7L));

        assertTrue(s.isEmpty(), "docId=7 不应推荐 docId=2 的未练习文档");
    }

    @Test
    void getTodayTasks_withDocId_zeroQuestionSectionRecommendsOutlineStep() {
        ChapterNode zero = ChapterNode.builder().sectionId("s2").title("第二章")
                .questionCount(0).answered(0).status("NO_QUESTIONS").children(List.of()).build();
        when(dashboardService.calculate()).thenReturn(dashboard(List.of(), List.of()));
        when(chapterMasteryService.calculate(7L)).thenReturn(ChapterMasteryResponse.builder()
                .docId(7L).docName("操作系统").chapters(List.of(zero)).build());

        List<Map<String, Object>> s = suggested(service.getTodayTasks(7L));

        assertEquals(List.of("NO_QUESTIONS_SECTION"), s.stream().map(m -> m.get("type")).toList());
        assertEquals(1, s.get(0).get("step"));
        assertEquals("/?doc=7&step=1", s.get(0).get("href"));
        assertEquals("s2", s.get(0).get("sectionId"));
        assertTrue(String.valueOf(s.get(0).get("label")).contains("还没有测验题"));
    }

    @Test
    void getTodayTasks_withDocId_unansweredSectionOutranksZeroQuestionSection() {
        ChapterNode zero = ChapterNode.builder().sectionId("s2").title("第二章")
                .questionCount(0).answered(0).status("NO_QUESTIONS").children(List.of()).build();
        ChapterNode unpracticed = ChapterNode.builder().sectionId("s1").title("第一章")
                .questionCount(3).answered(0).status("NOT_PRACTICED").children(List.of()).build();
        when(dashboardService.calculate()).thenReturn(dashboard(List.of(), List.of()));
        when(chapterMasteryService.calculate(7L)).thenReturn(ChapterMasteryResponse.builder()
                .docId(7L).docName("操作系统").chapters(List.of(unpracticed, zero)).build());

        List<Map<String, Object>> s = suggested(service.getTodayTasks(7L));

        assertEquals(List.of("UNPRACTICED_SECTION", "NO_QUESTIONS_SECTION"),
                s.stream().map(m -> m.get("type")).toList());
        assertEquals(5, s.get(0).get("step"));
    }

    @Test
    void getTodayTasks_wrongQuestionsLinkToErrorBook() {
        wrong(10, 5);
        when(dashboardService.calculate()).thenReturn(dashboard(List.of(), List.of()));

        List<Map<String, Object>> s = suggested(service.getTodayTasks(null));

        assertEquals("/?doc=5&step=5&errorBook=1", s.get(0).get("href"));
        assertEquals("doc5", s.get(0).get("docName"));
    }

    @Test
    void getTodayTasks_noDueNoErrorsNoProgress_recommendsUnstartedUploadedDoc() {
        when(dashboardService.calculate()).thenReturn(dashboard(List.of(), List.of()));
        when(documentMapper.findFirstUnstartedDoc(USER_ID)).thenReturn(
                Document.builder().id(12L).title("线性代数").fileName("la.pdf").build());

        Map<String, Object> result = service.getTodayTasks(null);

        List<Map<String, Object>> s = suggested(result);
        assertEquals(List.of("UNSTARTED_DOC"), s.stream().map(m -> m.get("type")).toList());
        assertEquals(12L, s.get(0).get("docId"));
        assertEquals("/?doc=12&step=1", s.get(0).get("href"));
        assertEquals(false, result.get("empty"));
    }

    @Test
    void getTodayTasks_unstartedDocQueryNotUsedWhenDocProgressFallbackExists() {
        when(dashboardService.calculate()).thenReturn(dashboard(
                List.of(), List.of(progress(9, 4, 0))));

        List<Map<String, Object>> s = suggested(service.getTodayTasks(null));

        assertEquals("UNPRACTICED_DOC", s.get(0).get("type"));
        verify(documentMapper, never()).findFirstUnstartedDoc(any());
    }

    @Test
    void getTodayTasks_withDocId_neverRunsUnstartedDocLookup() {
        when(dashboardService.calculate()).thenReturn(dashboard(List.of(), List.of()));
        when(chapterMasteryService.calculate(7L)).thenReturn(ChapterMasteryResponse.builder()
                .docId(7L).docName("x").chapters(List.of()).build());

        service.getTodayTasks(7L);

        verify(documentMapper, never()).findFirstUnstartedDoc(any());
    }

    @Test
    void getTodayTasks_weakSectionsOnlyIncludeSectionsWithRealWrongAnswers() {
        ChapterNode noWrong = ChapterNode.builder().sectionId("a").title("A")
                .questionCount(2).answered(2).wrong(0).accuracy(50.0).status("LEARNING").children(List.of()).build();
        ChapterNode wrong = ChapterNode.builder().sectionId("b").title("B")
                .questionCount(4).answered(4).wrong(2).accuracy(50.0).status("LEARNING").children(List.of()).build();
        when(dashboardService.calculate()).thenReturn(dashboard(List.of(), List.of()));
        when(chapterMasteryService.calculate(7L)).thenReturn(ChapterMasteryResponse.builder()
                .docId(7L).docName("x").chapters(List.of(noWrong, wrong)).build());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> weak = (List<Map<String, Object>>) service.getTodayTasks(7L).get("weakSections");

        assertEquals(List.of("b"), weak.stream().map(m -> m.get("sectionId")).toList());
        assertEquals(2L, weak.get(0).get("count"));
    }

    // ───────── 错题来源回归（不再依赖 dashboard topErrors 全局前 5） ─────────

    @Test
    void wrongQuestions_firstFiveMastered_sixthUnmasteredStillRecommended() {
        for (int i = 1; i <= 6; i++) wrongTimes(i, 5, 7 - i); // 错误次数 6,5,4,3,2,1
        mastered(1, 2, 3, 4, 5);
        when(dashboardService.calculate()).thenReturn(dashboard(List.of(), List.of()));

        Map<String, Object> result = service.getTodayTasks(null);

        assertEquals(List.of(6L), wrongQuizIds(result));
        List<Map<String, Object>> s = suggested(result);
        assertEquals(List.of("WRONG_QUESTIONS"), s.stream().map(m -> m.get("type")).toList());
        assertEquals(1L, s.get(0).get("count"));
    }

    @Test
    void wrongQuestions_docScopedPicksDocBeyondGlobalTopFive() {
        // 文档 2 占据全局前 5（错误次数更多），文档 7 的唯一错题排在第 6
        for (int i = 1; i <= 5; i++) wrongTimes(i, 2, 10 - i);
        wrongTimes(6, 2, 1);
        wrongTimes(70, 7, 1);
        when(dashboardService.calculate()).thenReturn(dashboard(List.of(), List.of()));
        when(chapterMasteryService.calculate(7L)).thenReturn(ChapterMasteryResponse.builder()
                .docId(7L).docName("操作系统").chapters(List.of()).build());

        Map<String, Object> result = service.getTodayTasks(7L);

        assertEquals(List.of(70L), wrongQuizIds(result));
        List<Map<String, Object>> s = suggested(result);
        assertEquals(7L, s.get(0).get("docId"));
        assertEquals("doc7", s.get(0).get("docName"));
    }

    @Test
    void wrongQuestions_reviewAttemptsDoNotCount() {
        wrong(10, 5);
        quiz(9, 5);
        wrongAttempt("REVIEW", USER_ID, 5L, 9L);
        wrongAttempt("REVIEW", USER_ID, 5L, 9L);
        when(dashboardService.calculate()).thenReturn(dashboard(List.of(), List.of()));

        Map<String, Object> result = service.getTodayTasks(null);

        assertEquals(List.of(10L), wrongQuizIds(result));
    }

    @Test
    void wrongQuestions_forgedForeignOrDeletedQuizIdsNotLeaked() {
        wrong(10, 5);
        quiz(50, 5, OTHER_USER_ID, false); // 他人题目，被伪造进本人作答记录
        quiz(51, 5, USER_ID, true);        // 本人已删除的题目
        wrongAttempt("QUIZ", USER_ID, 5L, 50L, 51L);
        when(dashboardService.calculate()).thenReturn(dashboard(List.of(), List.of()));

        Map<String, Object> result = service.getTodayTasks(null);

        assertEquals(List.of(10L), wrongQuizIds(result));
        assertFalse(String.valueOf(result).contains("q50"), "他人题目不得出现在任何输出中");
        assertFalse(String.valueOf(result).contains("q51"), "已删除题目不得出现在任何输出中");
    }

    @Test
    void wrongQuestions_queryScopedToCurrentUserAndQuizType() {
        when(dashboardService.calculate()).thenReturn(dashboard(List.of(), List.of()));

        service.getTodayTasks(null);

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<QuizAttempt>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(quizAttemptMapper).selectList(captor.capture());
        AbstractWrapper<?, ?, ?> wrapper = (AbstractWrapper<?, ?, ?>) captor.getValue();
        // MyBatis-Plus 在构建 SQL 片段时才登记参数值，需先触发 getSqlSegment
        String sql = wrapper.getSqlSegment();
        Map<String, Object> params = wrapper.getParamNameValuePairs();
        assertTrue(sql.contains("user_id") && sql.contains("attempt_type"), "SQL 必须同时限定用户与 attempt_type");
        assertTrue(params.values().stream().anyMatch(v -> v instanceof Number n && n.longValue() == USER_ID),
                "必须限定当前用户");
        assertTrue(params.containsValue("QUIZ"), "必须排除 REVIEW/EXAM");
    }
}
