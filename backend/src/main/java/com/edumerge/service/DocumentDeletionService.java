package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.*;
import com.edumerge.mapper.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 文档下游数据清理 —— 只管"数据库里的从属数据"，不碰 Milvus / 磁盘（那些是外部副作用，
 * 由 {@link DocumentService#delete(Long)} 在事务提交后处理）。
 *
 * <p>为什么单独成服务：
 * <ol>
 *   <li>{@code DocumentService} 原本为了这段级联删，注入了 10 个只用一次的 mapper；</li>
 *   <li>级联规则集中在 {@link DocumentDependencyRegistry}，并有 schema 驱动的测试守护，</li>
 *       新增关联表时不会"忘记清"；</li>
 *   <li>删除顺序（叶子 → 父）只在此处维护。</li>
 * </ol>
 *
 * <p>注意：父行（documents）是<b>软删除</b>，因此数据库的 {@code ON DELETE CASCADE}
 * 永远不会触发 —— 不能指望外键兜底。本类承担该职责。
 */
@Slf4j
@Service
public class DocumentDeletionService {

    private final FlashcardMapper flashcardMapper;
    private final FlashcardReviewLogMapper flashcardReviewLogMapper;
    private final QuizMapper quizMapper;
    private final QuizAttemptMapper quizAttemptMapper;
    private final StudyNoteMapper studyNoteMapper;
    private final MindMapMapper mindMapMapper;
    private final FlowNoteMapper flowNoteMapper;
    private final CardDeckMapper cardDeckMapper;
    private final ConversationMapper conversationMapper;
    private final ChatHistoryMapper chatHistoryMapper;
    private final SessionMapper sessionMapper;
    private final DocumentOutlineService outlineService;
    private final DocumentChunkMapper documentChunkMapper;
    private final SectionCoverageMapper sectionCoverageMapper;
    private final LearnerMemoryMapper learnerMemoryMapper;
    private final EssaySubmissionMapper essaySubmissionMapper;
    private final SlideMapper slideMapper;
    private final SlidePageMapper slidePageMapper;
    private final LectureMapper lectureMapper;
    private final LectureSceneMapper lectureSceneMapper;
    private final SubjectDocumentMapper subjectDocumentMapper;
    private final ConceptDocumentMapper conceptDocumentMapper;
    private final StudyPlanItemMapper studyPlanItemMapper;

    public DocumentDeletionService(FlashcardMapper flashcardMapper,
                                   FlashcardReviewLogMapper flashcardReviewLogMapper,
                                   QuizMapper quizMapper,
                                   QuizAttemptMapper quizAttemptMapper,
                                   StudyNoteMapper studyNoteMapper,
                                   MindMapMapper mindMapMapper,
                                   FlowNoteMapper flowNoteMapper,
                                   CardDeckMapper cardDeckMapper,
                                   ConversationMapper conversationMapper,
                                   ChatHistoryMapper chatHistoryMapper,
                                   SessionMapper sessionMapper,
                                   DocumentOutlineService outlineService,
                                   DocumentChunkMapper documentChunkMapper,
                                   SectionCoverageMapper sectionCoverageMapper,
                                   LearnerMemoryMapper learnerMemoryMapper,
                                   EssaySubmissionMapper essaySubmissionMapper,
                                   SlideMapper slideMapper,
                                   SlidePageMapper slidePageMapper,
                                   LectureMapper lectureMapper,
                                   LectureSceneMapper lectureSceneMapper,
                                   SubjectDocumentMapper subjectDocumentMapper,
                                   ConceptDocumentMapper conceptDocumentMapper,
                                   StudyPlanItemMapper studyPlanItemMapper) {
        this.flashcardMapper = flashcardMapper;
        this.flashcardReviewLogMapper = flashcardReviewLogMapper;
        this.quizMapper = quizMapper;
        this.quizAttemptMapper = quizAttemptMapper;
        this.studyNoteMapper = studyNoteMapper;
        this.mindMapMapper = mindMapMapper;
        this.flowNoteMapper = flowNoteMapper;
        this.cardDeckMapper = cardDeckMapper;
        this.conversationMapper = conversationMapper;
        this.chatHistoryMapper = chatHistoryMapper;
        this.sessionMapper = sessionMapper;
        this.outlineService = outlineService;
        this.documentChunkMapper = documentChunkMapper;
        this.sectionCoverageMapper = sectionCoverageMapper;
        this.learnerMemoryMapper = learnerMemoryMapper;
        this.essaySubmissionMapper = essaySubmissionMapper;
        this.slideMapper = slideMapper;
        this.slidePageMapper = slidePageMapper;
        this.lectureMapper = lectureMapper;
        this.lectureSceneMapper = lectureSceneMapper;
        this.subjectDocumentMapper = subjectDocumentMapper;
        this.conceptDocumentMapper = conceptDocumentMapper;
        this.studyPlanItemMapper = studyPlanItemMapper;
    }

    /**
     * 清理文档的全部下游数据（数据库内），按 {@link DocumentDependencyRegistry} 的叶子→父顺序。
     *
     * <p>必须与文档软删除处于同一事务：中途失败不能留下"文档还在但笔记没了"的半残状态。
     */
    @Transactional
    public void cascadeDelete(Long docId) {
        // ===== 卡片域 =====
        List<Flashcard> cards = flashcardMapper.selectList(
                new LambdaQueryWrapper<Flashcard>().eq(Flashcard::getDocId, docId));
        if (!cards.isEmpty()) {
            List<Long> cardIds = cards.stream().map(Flashcard::getId).toList();
            flashcardReviewLogMapper.delete(
                    new LambdaQueryWrapper<FlashcardReviewLog>().in(FlashcardReviewLog::getFlashcardId, cardIds));
        }
        flashcardMapper.delete(new LambdaQueryWrapper<Flashcard>().eq(Flashcard::getDocId, docId));

        // ===== 测验域 =====
        quizAttemptMapper.delete(new LambdaQueryWrapper<QuizAttempt>().eq(QuizAttempt::getDocId, docId));
        quizMapper.delete(new LambdaQueryWrapper<Quiz>().eq(Quiz::getDocId, docId));

        // ===== 笔记 / 图谱 =====
        studyNoteMapper.delete(new LambdaQueryWrapper<StudyNote>().eq(StudyNote::getDocId, docId));
        mindMapMapper.delete(new LambdaQueryWrapper<MindMap>().eq(MindMap::getDocId, docId));
        flowNoteMapper.delete(new LambdaQueryWrapper<FlowNote>().eq(FlowNote::getDocId, docId));

        // ===== 卡片组（容器，最后删）=====
        cardDeckMapper.delete(new LambdaQueryWrapper<CardDeck>().eq(CardDeck::getDocId, docId));

        // ===== 对话域（消息 → 线程 → 会话）=====
        List<Conversation> conversations = conversationMapper.selectList(
                new LambdaQueryWrapper<Conversation>().eq(Conversation::getDocId, docId));
        if (!conversations.isEmpty()) {
            List<String> sessionIds = conversations.stream()
                    .map(Conversation::getSessionId)
                    .filter(s -> s != null && !s.isBlank())
                    .toList();
            if (!sessionIds.isEmpty()) {
                chatHistoryMapper.delete(
                        new LambdaQueryWrapper<ChatHistory>().in(ChatHistory::getSessionId, sessionIds));
            }
        }
        conversationMapper.delete(new LambdaQueryWrapper<Conversation>().eq(Conversation::getDocId, docId));
        sessionMapper.delete(new LambdaQueryWrapper<Session>().eq(Session::getDocId, docId));

        // ===== 文档自身派生物 =====
        outlineService.deleteByDocId(docId);
        sectionCoverageMapper.delete(new LambdaQueryWrapper<SectionCoverage>()
                .eq(SectionCoverage::getDocId, docId));
        learnerMemoryMapper.delete(new LambdaQueryWrapper<LearnerMemory>()
                .eq(LearnerMemory::getDocId, docId));
        essaySubmissionMapper.delete(new LambdaQueryWrapper<EssaySubmission>()
                .eq(EssaySubmission::getDocId, docId));
        documentChunkMapper.delete(new LambdaQueryWrapper<DocumentChunk>()
                .eq(DocumentChunk::getDocumentId, docId));

        // ===== 演示文稿（页 → 文稿）=====
        List<Slide> slides = slideMapper.selectList(
                new LambdaQueryWrapper<Slide>().eq(Slide::getDocId, docId));
        if (!slides.isEmpty()) {
            List<Long> slideIds = slides.stream().map(Slide::getId).toList();
            slidePageMapper.delete(new LambdaQueryWrapper<SlidePage>().in(SlidePage::getSlideId, slideIds));
        }
        slideMapper.delete(new LambdaQueryWrapper<Slide>().eq(Slide::getDocId, docId));

        // ===== 讲解文稿（场景 → 文稿）=====
        List<Lecture> lectures = lectureMapper.selectList(
                new LambdaQueryWrapper<Lecture>().eq(Lecture::getDocId, docId));
        if (!lectures.isEmpty()) {
            List<Long> lectureIds = lectures.stream().map(Lecture::getId).toList();
            lectureSceneMapper.delete(new LambdaQueryWrapper<LectureScene>()
                    .in(LectureScene::getLectureId, lectureIds));
        }
        lectureMapper.delete(new LambdaQueryWrapper<Lecture>().eq(Lecture::getDocId, docId));

        // ===== 关联表 =====
        subjectDocumentMapper.delete(new LambdaQueryWrapper<SubjectDocument>()
                .eq(SubjectDocument::getDocumentId, docId));
        conceptDocumentMapper.delete(new LambdaQueryWrapper<ConceptDocument>()
                .eq(ConceptDocument::getDocId, docId));

        // ===== 学习计划条目 =====
        studyPlanItemMapper.delete(new LambdaQueryWrapper<StudyPlanItem>()
                .eq(StudyPlanItem::getDocId, docId));

        // auto_prepare_logs 刻意保留（审计留痕），见 DocumentDependencyRegistry
        log.info("文档下游数据已清理: docId={}, 覆盖表={}", docId,
                DocumentDependencyRegistry.cascadedTables().size());
    }
}
