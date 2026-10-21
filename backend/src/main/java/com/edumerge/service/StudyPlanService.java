package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.ai.AiStudyPlannerGenerator;
import com.edumerge.common.exception.PreconditionFailedException;
import com.edumerge.dto.StudyPlanGenerateRequest;
import com.edumerge.dto.StudyPlanItemResponse;
import com.edumerge.dto.StudyPlanResponse;
import com.edumerge.entity.CardDeck;
import com.edumerge.entity.Document;
import com.edumerge.entity.StudyPlan;
import com.edumerge.entity.StudyPlanItem;
import com.edumerge.mapper.StudyPlanItemMapper;
import com.edumerge.mapper.StudyPlanMapper;
import com.edumerge.security.SecurityUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 学习计划业务服务 — AI 生成 + CRUD
 */
@Slf4j
@Service
public class StudyPlanService {

    private static final Set<String> VALID_ACTIVITY_TYPES = Set.of("READ_NOTE", "REVIEW_CARDS", "TAKE_QUIZ", "WRITE_ESSAY");
    private static final Set<String> VALID_STATUSES = Set.of("PENDING", "DONE", "SKIPPED");

    private final StudyPlanMapper studyPlanMapper;
    private final StudyPlanItemMapper studyPlanItemMapper;
    private final AiStudyPlannerGenerator aiStudyPlannerGenerator;
    private final DocumentService documentService;
    private final QuizService quizService;
    private final FlashcardService flashcardService;
    private final CardDeckService cardDeckService;
    private final ObjectMapper objectMapper;

    @Autowired
    public StudyPlanService(StudyPlanMapper studyPlanMapper,
                            StudyPlanItemMapper studyPlanItemMapper,
                            AiStudyPlannerGenerator aiStudyPlannerGenerator,
                            DocumentService documentService,
                            QuizService quizService,
                            FlashcardService flashcardService,
                            CardDeckService cardDeckService,
                            ObjectMapper objectMapper) {
        this.studyPlanMapper = studyPlanMapper;
        this.studyPlanItemMapper = studyPlanItemMapper;
        this.aiStudyPlannerGenerator = aiStudyPlannerGenerator;
        this.documentService = documentService;
        this.quizService = quizService;
        this.flashcardService = flashcardService;
        this.cardDeckService = cardDeckService;
        this.objectMapper = objectMapper;
    }

    /**
     * 生成学习计划: 聚合学习数据 → LLM 编排 → 落库
     *
     * @param req 生成参数 (dailyMinutes/days/targetDate/docIds 均可选)
     * @return 完整的计划响应
     */
    @Transactional
    public StudyPlanResponse generate(StudyPlanGenerateRequest req) {
        Long userId = SecurityUtils.getCurrentUserId();

        // 1. 取用户文档
        List<Document> documents = documentService.listByUserId(userId);
        if (documents.isEmpty()) {
            throw new PreconditionFailedException("请先上传并解析文档，才能生成学习计划");
        }

        // 1a. 按 docIds 过滤
        if (req.getDocIds() != null && !req.getDocIds().isEmpty()) {
            Set<Long> allowedIds = new HashSet<>(req.getDocIds());
            documents = documents.stream().filter(d -> allowedIds.contains(d.getId())).toList();
            if (documents.isEmpty()) {
                throw new PreconditionFailedException("指定的文档均不属于当前用户或不存在");
            }
        }

        // 2. 默认参数
        int dailyMinutes = req.getDailyMinutes() != null ? req.getDailyMinutes() : 60;
        int days = req.getDays() != null ? req.getDays() : 7;
        LocalDate targetDate = req.getTargetDate();
        Set<Long> allowedDocIds = documents.stream().map(Document::getId).collect(Collectors.toSet());

        // 3. 目标日期: 如果未指定, 取所有文档中最晚的 exam_date
        if (targetDate == null) {
            targetDate = documents.stream()
                    .map(Document::getExamDate)
                    .filter(d -> d != null)
                    .max(LocalDate::compareTo)
                    .orElse(null);
        }

        // 4. 数据聚合
        Map<String, Object> inputData = new LinkedHashMap<>();
        inputData.put("dailyMinutes", dailyMinutes);
        inputData.put("days", days);

        // 目标日期信息
        if (targetDate != null) {
            long daysLeft = ChronoUnit.DAYS.between(LocalDate.now(), targetDate);
            inputData.put("targetDate", targetDate.toString());
            inputData.put("daysLeft", Math.max(0, daysLeft));
        }

        // 文档列表(含到期卡数量)
        List<Map<String, Object>> docDataList = new ArrayList<>();
        for (Document doc : documents) {
            Map<String, Object> docData = new LinkedHashMap<>();
            docData.put("docId", doc.getId());
            docData.put("title", doc.getTitle());
            int dueCards = flashcardService.listDueCards(doc.getId()).size();
            docData.put("dueCards", dueCards);
            if (doc.getExamDate() != null) {
                docData.put("examDate", doc.getExamDate().toString());
            }
            docDataList.add(docData);
        }
        inputData.put("documents", docDataList);

        // 薄弱知识点 (准确率 < 80%)
        List<Map<String, Object>> weakPoints = new ArrayList<>();
        for (Document doc : documents) {
            try {
                List<Map<String, Object>> weaknesses = quizService.getWeakness(doc.getId());
                for (Map<String, Object> w : weaknesses) {
                    long accuracyRate = ((Number) w.get("accuracyRate")).longValue();
                    if (accuracyRate < 80) {
                        Map<String, Object> wp = new LinkedHashMap<>();
                        wp.put("docId", doc.getId());
                        wp.put("accuracyRate", accuracyRate);
                        Long deckId = (Long) w.get("deckId");
                        if (deckId != null) {
                            CardDeck deck = cardDeckService.getById(deckId);
                            wp.put("concept", deck != null ? deck.getTitle() : "未知知识点");
                        } else {
                            wp.put("concept", "未知知识点");
                        }
                        weakPoints.add(wp);
                    }
                }
            } catch (Exception e) {
                log.warn("获取薄弱点失败: docId={}, error={}", doc.getId(), e.getMessage());
            }
        }
        // 按准确率升序(最薄弱的在前)
        weakPoints.sort((a, b) -> Long.compare((long) a.get("accuracyRate"), (long) b.get("accuracyRate")));
        inputData.put("weakPoints", weakPoints);

        // 高频错题 (每文档 top 3, 截断50字)
        List<Map<String, Object>> topErrors = new ArrayList<>();
        for (Document doc : documents) {
            try {
                List<Map<String, Object>> errors = quizService.getErrorBook(doc.getId());
                int count = 0;
                for (Map<String, Object> e : errors) {
                    if (count >= 3) break;
                    Map<String, Object> err = new LinkedHashMap<>();
                    err.put("docId", doc.getId());
                    String question = (String) e.get("question");
                    if (question != null && question.length() > 50) {
                        question = question.substring(0, 47) + "...";
                    }
                    err.put("question", question);
                    topErrors.add(err);
                    count++;
                }
            } catch (Exception e) {
                log.warn("获取错题失败: docId={}, error={}", doc.getId(), e.getMessage());
            }
        }
        inputData.put("topErrors", topErrors);

        // 5. 调用 AI 生成
        String inputJson;
        try {
            inputJson = objectMapper.writeValueAsString(inputData);
        } catch (Exception e) {
            throw new IllegalStateException("学习数据序列化失败", e);
        }
        log.info("学习计划输入数据: 文档数={}, 薄弱点数={}, 错题数={}", docDataList.size(), weakPoints.size(), topErrors.size());

        String planJson = aiStudyPlannerGenerator.generatePlanJson(inputJson);

        // 6. 解析 LLM 输出
        Map<String, Object> planRoot;
        try {
            planRoot = objectMapper.readValue(planJson, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.error("学习计划 JSON 解析失败: {}", planJson, e);
            throw new IllegalStateException("学习计划生成失败，请重试");
        }

        String title = (String) planRoot.getOrDefault("title", days + " 日学习计划");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> daysList = (List<Map<String, Object>>) planRoot.get("days");
        if (daysList == null || daysList.isEmpty()) {
            throw new IllegalStateException("学习计划生成失败，请重试");
        }

        // 7. 事务内: 删旧 + 插新
        deleteExisting(userId);

        StudyPlan plan = StudyPlan.builder()
                .userId(userId)
                .title(title)
                .targetDate(targetDate)
                .dailyMinutes(dailyMinutes)
                .days(days)
                .status("ACTIVE")
                .planJson(planJson)
                .build();
        studyPlanMapper.insert(plan);
        Long planId = plan.getId();

        List<StudyPlanItem> items = new ArrayList<>();
        for (Map<String, Object> day : daysList) {
            int dayIndex = ((Number) day.get("dayIndex")).intValue();
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> dayItems = (List<Map<String, Object>>) day.get("items");
            if (dayItems == null) continue;

            int sortOrder = 0;
            for (Map<String, Object> item : dayItems) {
                String itemTitle = (String) item.get("title");
                if (itemTitle == null || itemTitle.isBlank()) continue;

                String activityType = (String) item.get("activityType");
                if (activityType == null || !VALID_ACTIVITY_TYPES.contains(activityType)) {
                    activityType = "READ_NOTE";
                }

                int estimatedMinutes = item.get("estimatedMinutes") instanceof Number n
                        ? n.intValue() : 15;

                // docId 白名单校验
                Long docId = item.get("docId") instanceof Number n ? n.longValue() : null;
                if (docId != null && !allowedDocIds.contains(docId)) {
                    docId = null;
                }

                String conceptName = (String) item.get("conceptName");

                StudyPlanItem planItem = StudyPlanItem.builder()
                        .planId(planId)
                        .dayIndex(dayIndex)
                        .sortOrder(sortOrder++)
                        .docId(docId)
                        .conceptName(conceptName)
                        .activityType(activityType)
                        .title(itemTitle)
                        .estimatedMinutes(estimatedMinutes)
                        .status("PENDING")
                        .build();
                items.add(planItem);
            }
        }

        if (!items.isEmpty()) {
            studyPlanItemMapper.insert(items, 50);
        }
        log.info("学习计划已生成: planId={}, userId={}, 任务数={}", planId, userId, items.size());

        return buildResponse(plan, items);
    }

    /**
     * 获取当前用户的 ACTIVE 计划 (最新一条)
     */
    @Transactional(readOnly = true)
    public StudyPlanResponse getCurrent(Long userId) {
        StudyPlan plan = studyPlanMapper.selectOne(
                new LambdaQueryWrapper<StudyPlan>()
                        .eq(StudyPlan::getUserId, userId)
                        .eq(StudyPlan::getStatus, "ACTIVE")
                        .orderByDesc(StudyPlan::getCreatedAt)
                        .last("LIMIT 1"));
        if (plan == null) return null;

        List<StudyPlanItem> items = studyPlanItemMapper.selectList(
                new LambdaQueryWrapper<StudyPlanItem>()
                        .eq(StudyPlanItem::getPlanId, plan.getId())
                        .orderByAsc(StudyPlanItem::getDayIndex, StudyPlanItem::getSortOrder));

        return buildResponse(plan, items);
    }

    /**
     * 更新任务状态 (DONE 时自动记录完成时间, 非 DONE 时清空)
     */
    @Transactional
    public StudyPlanItem updateItemStatus(Long itemId, Long userId, String status) {
        if (!VALID_STATUSES.contains(status)) {
            throw new IllegalArgumentException("无效的状态: " + status + "，允许 PENDING/DONE/SKIPPED");
        }

        StudyPlanItem item = studyPlanItemMapper.selectById(itemId);
        if (item == null) {
            throw new IllegalArgumentException("任务不存在: " + itemId);
        }

        // 归属校验
        StudyPlan plan = studyPlanMapper.selectById(item.getPlanId());
        if (plan == null || !plan.getUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权操作此任务");
        }

        item.setStatus(status);
        if ("DONE".equals(status)) {
            item.setCompletedAt(LocalDateTime.now());
        } else {
            item.setCompletedAt(null);
        }
        studyPlanItemMapper.updateById(item);
        log.info("任务状态已更新: itemId={}, status={}", itemId, status);
        return item;
    }

    /**
     * 删除当前用户的所有计划及任务 (逻辑删除)
     */
    @Transactional
    public void delete(Long userId) {
        deleteExisting(userId);
        log.info("学习计划已删除: userId={}", userId);
    }

    // ═══════ 内部方法 ═══════

    /** 删除用户已有的计划+任务 (逻辑删除) */
    private void deleteExisting(Long userId) {
        List<StudyPlan> existing = studyPlanMapper.selectList(
                new LambdaQueryWrapper<StudyPlan>().eq(StudyPlan::getUserId, userId));
        if (existing.isEmpty()) return;

        List<Long> planIds = existing.stream().map(StudyPlan::getId).toList();
        studyPlanItemMapper.delete(
                new LambdaQueryWrapper<StudyPlanItem>().in(StudyPlanItem::getPlanId, planIds));
        studyPlanMapper.delete(
                new LambdaQueryWrapper<StudyPlan>().eq(StudyPlan::getUserId, userId));
    }

    /** 构建响应对象 */
    private StudyPlanResponse buildResponse(StudyPlan plan, List<StudyPlanItem> items) {
        StudyPlanResponse resp = new StudyPlanResponse();
        resp.setId(plan.getId());
        resp.setTitle(plan.getTitle());
        resp.setTargetDate(plan.getTargetDate());
        resp.setDailyMinutes(plan.getDailyMinutes());
        resp.setDays(plan.getDays());
        resp.setCreatedAt(plan.getCreatedAt());

        List<StudyPlanItemResponse> itemResps = new ArrayList<>();
        for (StudyPlanItem item : items) {
            StudyPlanItemResponse ir = new StudyPlanItemResponse();
            ir.setId(item.getId());
            ir.setDayIndex(item.getDayIndex());
            ir.setSortOrder(item.getSortOrder());
            ir.setDocId(item.getDocId());
            ir.setConceptName(item.getConceptName());
            ir.setActivityType(item.getActivityType());
            ir.setTitle(item.getTitle());
            ir.setEstimatedMinutes(item.getEstimatedMinutes());
            ir.setStatus(item.getStatus());
            ir.setCompletedAt(item.getCompletedAt());
            itemResps.add(ir);
        }
        resp.setItems(itemResps);
        return resp;
    }
}
