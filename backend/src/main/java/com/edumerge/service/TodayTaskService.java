package com.edumerge.service;

import com.edumerge.dto.ChapterMasteryResponse;
import com.edumerge.dto.ChapterMasteryResponse.ChapterNode;
import com.edumerge.dto.LearnerDashboardResponse;
import com.edumerge.entity.Document;
import com.edumerge.mapper.DocumentMapper;
import com.edumerge.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 今日任务（只读）— 复用 LearnerDashboardService 的聚合结果，不做全库遍历，不触发 AI。
 *
 * 优先级：到期闪卡 > 未掌握错题 > 指定文档的未答章节 > 指定文档的零题章节 > 尚未练习的文档。
 * 最多返回 {@link #MAX_SUGGESTIONS} 条建议；前端只取 suggested[0]，不再自行聚合。
 *
 * - 未指定 docId：全局视角；若无其他建议，用单次有界 SQL 补一份“仅上传、尚未生成测验”的文档。
 * - 指定 docId：due / 错题 / 文档兜底全部按该文档过滤，避免拿 A 文档的任务出现在 B 文档的页面上；
 *   并额外计算该文档的章节掌握度（未答章节、零题章节、薄弱章节）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TodayTaskService {

    static final int MAX_SUGGESTIONS = 5;
    static final int STEP_OUTLINE = 1;
    static final int STEP_FLASHCARD = 4;
    static final int STEP_QUIZ = 5;

    private final LearnerDashboardService dashboardService;
    private final ChapterMasteryService chapterMasteryService;
    private final QuizService quizService;
    private final DocumentMapper documentMapper;

    /**
     * @param docId 可选；非 null 时调用方须已通过 verifyOwnership 校验归属
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getTodayTasks(Long docId) {
        Long userId = SecurityUtils.getCurrentUserId();
        LearnerDashboardResponse dash = dashboardService.calculate();

        List<LearnerDashboardResponse.DocDueInfo> dueDocs = safe(dash == null ? null : dash.getDueDocs());
        List<LearnerDashboardResponse.DocProgress> docProgress = safe(dash == null ? null : dash.getDocProgress());

        // 错题直接从 QuizService 取（当前用户、正式 QUIZ、自有题、未掌握、先过滤后截断），
        // 不从 dashboard 的全局前 5 截取，避免漏掉第 6 条或指定文档之外的错题
        List<Map<String, Object>> wrongQuestions = quizService.listUnmasteredErrors(docId, MAX_SUGGESTIONS);
        Map<Long, String> wrongDocNames = fetchDocNames(wrongQuestions.stream()
                .map(m -> (Long) m.get("docId")).collect(Collectors.toSet()));

        List<LearnerDashboardResponse.DocDueInfo> dueWithCards = dueDocs.stream()
                .filter(d -> inScope(docId, d.getDocId()))
                .filter(d -> d.getDueCount() > 0).toList();
        long totalDue = dueWithCards.stream().mapToLong(LearnerDashboardResponse.DocDueInfo::getDueCount).sum();

        // 指定文档时才计算章节掌握度（单文档，非全库）
        List<Map<String, Object>> weakSections = new ArrayList<>();
        Map<String, Object> unpracticedSection = null;
        Map<String, Object> noQuestionSection = null;
        if (docId != null) {
            ChapterMasteryResponse mastery = chapterMasteryService.calculate(docId);
            String docName = mastery == null ? "" : nullToEmpty(mastery.getDocName());
            List<ChapterNode> leaves = new ArrayList<>();
            collectLeaves(mastery == null ? List.of() : mastery.getChapters(), leaves);

            weakSections = leaves.stream()
                    .filter(n -> "LEARNING".equals(n.getStatus()) && n.getAccuracy() != null
                            && n.getAccuracy() < ChapterMasteryService.MASTERED_ACCURACY && n.getWrong() > 0)
                    .sorted(Comparator.comparingDouble(ChapterNode::getAccuracy))
                    .limit(MAX_SUGGESTIONS)
                    .map(n -> sectionMap("WEAK_SECTION", n, docId, docName, STEP_QUIZ, n.getWrong(),
                            "《" + docName + "》「" + sectionTitle(n) + "」答错 " + n.getWrong()
                                    + " 道，正确率 " + n.getAccuracy() + "%"))
                    .collect(Collectors.toCollection(ArrayList::new));

            // 有题未答 → 进入测验（step 5）
            unpracticedSection = leaves.stream()
                    .filter(n -> "NOT_PRACTICED".equals(n.getStatus()))
                    .findFirst()
                    .map(n -> sectionMap("UNPRACTICED_SECTION", n, docId, docName, STEP_QUIZ, n.getQuestionCount(),
                            "《" + docName + "》「" + sectionTitle(n) + "」有 " + n.getQuestionCount() + " 道题尚未作答"))
                    .orElse(null);

            // 零题章节 → 进入大纲选择生成（step 1）
            noQuestionSection = leaves.stream()
                    .filter(n -> "NO_QUESTIONS".equals(n.getStatus()))
                    .findFirst()
                    .map(n -> sectionMap("NO_QUESTIONS_SECTION", n, docId, docName, STEP_OUTLINE, 0,
                            "《" + docName + "》「" + sectionTitle(n) + "」还没有测验题，可在大纲中选择生成"))
                    .orElse(null);
        }

        // 文档级兜底：仅当没有章节级建议时启用
        Map<String, Object> docFallback = null;
        if (unpracticedSection == null && noQuestionSection == null) {
            // 有闪卡但从未测验（docId 模式下只看该文档）
            docFallback = docProgress.stream()
                    .filter(p -> inScope(docId, p.getDocId()))
                    .filter(p -> p.getQuizTotal() == 0 && p.getTotalCards() > 0)
                    .findFirst()
                    .map(p -> suggestion("UNPRACTICED_DOC", p.getDocId(), p.getDocName(),
                            STEP_QUIZ, p.getTotalCards(),
                            "《" + p.getDocName() + "》还没有做过测验"))
                    .orElse(null);
            // 仅上传、尚无任何测验的文档：单次有界 SQL（不进 dashboard 聚合，也不逐文档查）
            if (docFallback == null && docId == null) {
                docFallback = unstartedDocSuggestion(userId);
            }
        }

        // 按优先级拼接建议，截断到上限
        List<Map<String, Object>> suggested = new ArrayList<>();
        for (LearnerDashboardResponse.DocDueInfo d : dueWithCards) {
            suggested.add(suggestion("DUE_CARDS", d.getDocId(), d.getDocName(),
                    STEP_FLASHCARD, d.getDueCount(),
                    "复习《" + d.getDocName() + "》的 " + d.getDueCount() + " 张到期闪卡"));
        }
        for (Map<String, Object> e : wrongQuestions) {
            Long wrongDocId = (Long) e.get("docId");
            String wrongDocName = nullToEmpty(wrongDocNames.get(wrongDocId));
            long errorCount = ((Number) e.get("errorCount")).longValue();
            Map<String, Object> m = suggestion("WRONG_QUESTIONS", wrongDocId, wrongDocName,
                    STEP_QUIZ, errorCount,
                    "重做《" + wrongDocName + "》中错 " + errorCount + " 次的题目");
            // 错题入口进入真实错题本（前端 /?errorBook=1 深链）
            m.put("href", m.get("href") + "&errorBook=1");
            suggested.add(m);
        }
        if (unpracticedSection != null) suggested.add(unpracticedSection);
        if (noQuestionSection != null) suggested.add(noQuestionSection);
        if (docFallback != null) suggested.add(docFallback);
        if (suggested.size() > MAX_SUGGESTIONS) {
            suggested = new ArrayList<>(suggested.subList(0, MAX_SUGGESTIONS));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("userId", userId);
        if (docId != null) result.put("docId", docId);
        result.put("dueCards", totalDue);
        result.put("dueDocs", dueWithCards.stream().map(d -> Map.<String, Object>of(
                "docId", d.getDocId(), "docName", nullToEmpty(d.getDocName()), "dueCount", d.getDueCount()))
                .toList());
        result.put("wrongQuestions", wrongQuestions.stream().map(e -> Map.<String, Object>of(
                "quizId", e.get("quizId"), "question", nullToEmpty((String) e.get("question")),
                "docId", e.get("docId"), "docName", nullToEmpty(wrongDocNames.get((Long) e.get("docId"))),
                "errorCount", e.get("errorCount"))).toList());
        result.put("weakSections", weakSections);
        result.put("suggested", suggested);
        result.put("empty", suggested.isEmpty());
        return result;
    }

    /** docId 未指定时视为全局；指定时只保留该文档（且 docId 合法） */
    private static boolean inScope(Long docId, long id) {
        return id > 0 && (docId == null || docId == id);
    }

    /** 一次批量查询文档标题（仅针对已选中的错题所属文档，不逐条查） */
    private Map<Long, String> fetchDocNames(Set<Long> docIds) {
        if (docIds == null || docIds.isEmpty()) return Map.of();
        Map<Long, String> names = new HashMap<>();
        documentMapper.selectBatchIds(docIds).forEach(d -> names.put(d.getId(), d.getTitle()));
        return names;
    }

    private Map<String, Object> unstartedDocSuggestion(Long userId) {
        Document doc = documentMapper.findFirstUnstartedDoc(userId);
        if (doc == null || doc.getId() == null) return null;
        String name = doc.getTitle() != null && !doc.getTitle().isBlank() ? doc.getTitle() : nullToEmpty(doc.getFileName());
        return suggestion("UNSTARTED_DOC", doc.getId(), name, STEP_OUTLINE, 0,
                "《" + name + "》已上传，还没有生成测验，去大纲页开始学习");
    }

    private static void collectLeaves(List<ChapterNode> nodes, List<ChapterNode> out) {
        if (nodes == null) return;
        for (ChapterNode n : nodes) {
            if (n.getChildren() == null || n.getChildren().isEmpty()) {
                out.add(n);
            } else {
                collectLeaves(n.getChildren(), out);
            }
        }
    }

    private static String sectionTitle(ChapterNode n) {
        return n.getTitle() == null || n.getTitle().isBlank() ? "未命名章节" : n.getTitle();
    }

    private static Map<String, Object> sectionMap(String type, ChapterNode n, Long docId, String docName,
                                                  int step, long count, String label) {
        Map<String, Object> m = suggestion(type, docId, docName, step, count, label);
        m.put("sectionId", n.getSectionId());
        return m;
    }

    private static Map<String, Object> suggestion(String type, Long docId, String docName,
                                                  int step, long count, String label) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("docId", docId);
        m.put("docName", nullToEmpty(docName));
        m.put("step", step);
        m.put("href", docId == null ? "/" : "/?doc=" + docId + "&step=" + step);
        m.put("count", count);
        m.put("label", label);
        return m;
    }

    private static <T> List<T> safe(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
