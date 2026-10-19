package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.edumerge.ai.LectureGenerator;
import com.edumerge.dto.LectureSceneUpdateRequest;
import com.edumerge.entity.Document;
import com.edumerge.entity.Lecture;
import com.edumerge.entity.LectureScene;
import com.edumerge.entity.User;
import com.edumerge.mapper.LectureMapper;
import com.edumerge.mapper.LectureSceneMapper;
import com.edumerge.mapper.UserMapper;
import com.edumerge.security.SecurityUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 讲解文稿业务服务：路线确认、流式生成、场景编辑、Markdown 导出。
 */
@Slf4j
@Service
public class LectureService {

    public static final String STATUS_DRAFTED = "DRAFTED";
    public static final String STATUS_GENERATING = "GENERATING";
    public static final String STATUS_COMPLETE = "COMPLETE";
    public static final String STATUS_PARTIAL = "PARTIAL";
    public static final String STATUS_FAILED = "FAILED";
    public static final String SCENE_STATUS_COMPLETE = "COMPLETE";
    public static final String SCENE_STATUS_FAILED = "FAILED";

    /** 单场景生成事件，供 SSE 推送。scene 为结构化数据，已完成时可为空。 */
    public record LectureSceneEvent(int sceneNo, String title, String status, String error,
                                    Map<String, Object> scene) {}

    private final LectureMapper lectureMapper;
    private final LectureSceneMapper sceneMapper;
    private final DocumentService documentService;
    private final LectureGenerator lectureGenerator;
    private final ObjectMapper objectMapper;
    private final RedisTemplate<String, Object> redisTemplate;
    private final UserMapper userMapper;
    private final ConcurrentHashMap<Long, String> fallbackLocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, String> activeLockTokens = new ConcurrentHashMap<>();
    /** 讲解场景并行生成池。包 SecurityContext 代理：子线程内模型路由需要当前用户身份 */
    private static final ExecutorService SCENE_EXECUTOR =
            new org.springframework.security.concurrent.DelegatingSecurityContextExecutorService(
                    Executors.newFixedThreadPool(3));

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(SCENE_EXECUTOR::shutdownNow));
    }

    @Value("${app.lecture.quota.daily:5}")
    private int dailyQuota;

    public LectureService(LectureMapper lectureMapper,
                          LectureSceneMapper sceneMapper,
                          DocumentService documentService,
                          LectureGenerator lectureGenerator,
                          ObjectMapper objectMapper,
                          RedisTemplate<String, Object> redisTemplate,
                          UserMapper userMapper) {
        this.lectureMapper = lectureMapper;
        this.sceneMapper = sceneMapper;
        this.documentService = documentService;
        this.lectureGenerator = lectureGenerator;
        this.objectMapper = objectMapper;
        this.redisTemplate = redisTemplate;
        this.userMapper = userMapper;
    }

    @Transactional(readOnly = true)
    public Lecture getById(Long lectureId) {
        return lectureMapper.selectById(lectureId);
    }

    @Transactional(readOnly = true)
    public List<Lecture> listByDocId(Long docId) {
        documentService.verifyOwnership(docId);
        return lectureMapper.selectList(
                new LambdaQueryWrapper<Lecture>()
                        .eq(Lecture::getDocId, docId)
                        .orderByDesc(Lecture::getCreatedAt));
    }

    @Transactional
    public Lecture createDraft(Long docId, String title, String sectionContext,
                               Integer startChunk, Integer endChunk,
                               Integer targetMinutes, String tone) {
        return createDraft(docId, title, null, null, sectionContext,
                startChunk, endChunk, targetMinutes, tone, null);
    }

    @Transactional
    public Lecture createDraft(Long docId, String title,
                               List<String> sectionIds, String rangeLabel,
                               String sectionContext,
                               Integer startChunk, Integer endChunk,
                               Integer targetMinutes, String tone, String examTrack) {
        documentService.verifyOwnership(docId);
        Document doc = documentService.getById(docId);
        if (doc == null || doc.getDocumentId() == null || doc.getDocumentId().isBlank()) {
            throw new IllegalArgumentException("文档不存在或未完成向量化");
        }

        String finalTitle = title != null && !title.isBlank()
                ? title.trim()
                : (doc.getTitle() != null && !doc.getTitle().isBlank() ? doc.getTitle() + "讲解" : "讲解文稿");
        int minutes = targetMinutes != null ? Math.max(3, Math.min(30, targetMinutes)) : 10;
        String finalTone = "EXAM".equalsIgnoreCase(tone) ? "EXAM" : "UNDERSTAND";
        String finalExamTrack = examTrack != null && !examTrack.isBlank() ? examTrack.trim() : null;
        String finalSectionContext = sectionContext;
        if (finalSectionContext == null || finalSectionContext.isBlank()) {
            if (rangeLabel != null && !rangeLabel.isBlank()) {
                finalSectionContext = rangeLabel.trim();
            } else if (sectionIds != null && !sectionIds.isEmpty()) {
                finalSectionContext = String.join("、", sectionIds);
            }
        }

        List<LectureGenerator.OutlineItem> outline = lectureGenerator.generateOutline(
                docId, doc.getDocumentId(), finalSectionContext, startChunk, endChunk,
                minutes, finalTone, finalExamTrack);

        Lecture lecture = Lecture.builder()
                .userId(SecurityUtils.getCurrentUserId())
                .docId(docId)
                .title(finalTitle)
                .status(STATUS_DRAFTED)
                .targetMinutes(minutes)
                .tone(finalTone)
                .examTrack(finalExamTrack)
                .sectionContext(finalSectionContext)
                .startChunk(startChunk)
                .endChunk(endChunk)
                .totalScenes(outline.size())
                .outlineJson(writeOutlineJson(outline))
                .build();
        lectureMapper.insert(lecture);
        log.info("讲解文稿路线已创建: id={}, docId={}, scenes={}", lecture.getId(), docId, outline.size());
        return lecture;
    }

    @Transactional
    public void rename(Long lectureId, String title) {
        verifyOwnership(lectureId);
        if (title == null || title.isBlank()) throw new IllegalArgumentException("标题不能为空");
        Lecture update = new Lecture();
        update.setId(lectureId);
        update.setTitle(title.trim());
        lectureMapper.updateById(update);
    }

    @Transactional
    public void delete(Long lectureId) {
        verifyOwnership(lectureId);
        sceneMapper.delete(new LambdaQueryWrapper<LectureScene>()
                .eq(LectureScene::getLectureId, lectureId));
        lectureMapper.deleteById(lectureId);
        log.info("讲解文稿已删除: lectureId={}", lectureId);
    }

    /**
     * 按确认后的路线流式生成场景。每个场景完成即回调，前端可立即预览。
     */
    public Lecture generateStreaming(Long lectureId, Consumer<LectureSceneEvent> onEvent) {
        verifyOwnership(lectureId);
        Lecture lecture = getById(lectureId);
        if (lecture == null) throw notFound(lectureId);
        if (!STATUS_DRAFTED.equals(lecture.getStatus())
                && !STATUS_PARTIAL.equals(lecture.getStatus())
                && !STATUS_FAILED.equals(lecture.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "讲解文稿正在生成中，请稍后再试");
        }
        List<LectureGenerator.OutlineItem> outline = parseOutline(lecture.getOutlineJson());
        if (outline.isEmpty()) {
            throw new IllegalStateException("讲解路线为空，请重新生成");
        }

        Document doc = documentService.getById(lecture.getDocId());
        if (doc == null || doc.getDocumentId() == null || doc.getDocumentId().isBlank()) {
            throw new IllegalArgumentException("文档不存在或未完成向量化");
        }

        updateStatus(lectureId, STATUS_GENERATING);
        int okCount = 0;
        int failCount = 0;
        Map<Integer, CompletableFuture<LectureGenerator.SceneResult>> futures = new java.util.HashMap<>();
        Map<Integer, LectureScene> existingScenes = new java.util.HashMap<>();
        for (LectureGenerator.OutlineItem item : outline) {
            LectureScene precheck = getScene(lectureId, item.no());
            if (precheck != null && SCENE_STATUS_COMPLETE.equals(precheck.getStatus())) {
                existingScenes.put(item.no(), precheck);
                continue;
            }
            futures.put(item.no(), CompletableFuture.supplyAsync(() -> {
                try {
                    return lectureGenerator.generateScene(
                            lecture.getDocId(), doc.getDocumentId(), lecture.getSectionContext(),
                            lecture.getStartChunk(), lecture.getEndChunk(),
                            lecture.getTone(), lecture.getExamTrack(),
                            item.no(), outline.size(), item);
                } catch (Exception e) {
                    log.warn("讲解场景并行任务异常: lectureId={}, no={}, error={}",
                            lectureId, item.no(), e.getMessage());
                    return new LectureGenerator.SceneResult(
                            item.no(), item.title(), item.role(), item.template(),
                            item.durationSec(), "{}", "[]", "[]",
                            "生成异常: " + e.getMessage());
                }
            }, SCENE_EXECUTOR));
        }
        for (LectureGenerator.OutlineItem item : outline) {
            LectureScene existing = existingScenes.get(item.no());
            if (existing != null && SCENE_STATUS_COMPLETE.equals(existing.getStatus())) {
                okCount++;
                if (onEvent != null) {
                    onEvent.accept(new LectureSceneEvent(
                            item.no(), item.title(), SCENE_STATUS_COMPLETE, null, sceneToMap(existing)));
                }
                continue;
            }
            LectureGenerator.SceneResult result;
            try {
                result = futures.get(item.no()).join();
            } catch (Exception e) {
                log.warn("讲解场景生成异常: lectureId={}, no={}, error={}", lectureId, item.no(), e.getMessage());
                result = new LectureGenerator.SceneResult(item.no(), item.title(), item.role(), item.template(),
                        item.durationSec(), "{}", "[]", "[]", "生成异常: " + e.getMessage());
            }

            if (result.ok()) {
                saveScene(lectureId, result);
                okCount++;
            } else {
                saveFailedScene(lectureId, result);
                failCount++;
            }

            Map<String, Object> scene = result.ok() ? sceneToMap(result) : null;
            if (onEvent != null) {
                onEvent.accept(new LectureSceneEvent(
                        result.no(), result.title(),
                        result.ok() ? SCENE_STATUS_COMPLETE : SCENE_STATUS_FAILED,
                        result.error(), scene));
            }
        }

        String status = failCount == 0 ? STATUS_COMPLETE : (okCount > 0 ? STATUS_PARTIAL : STATUS_FAILED);
        updateStatus(lectureId, status);
        updateTotalScenes(lectureId, outline.size());
        Lecture saved = getById(lectureId);
        log.info("讲解文稿生成结束: lectureId={}, status={}, ok={}, fail={}", lectureId, status, okCount, failCount);
        return saved;
    }

    @Transactional
    public Map<String, Object> regenerateScene(Long lectureId, int sceneNo) {
        verifyOwnership(lectureId);
        Lecture lecture = getById(lectureId);
        if (lecture == null) throw notFound(lectureId);
        List<LectureGenerator.OutlineItem> outline = parseOutline(lecture.getOutlineJson());
        LectureGenerator.OutlineItem item = outline.stream()
                .filter(o -> o.no() == sceneNo)
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "场景不存在"));
        Document doc = documentService.getById(lecture.getDocId());
        if (doc == null || doc.getDocumentId() == null || doc.getDocumentId().isBlank()) {
            throw new IllegalArgumentException("文档不存在或未完成向量化");
        }

        LectureGenerator.SceneResult result = lectureGenerator.generateScene(
                lecture.getDocId(), doc.getDocumentId(), lecture.getSectionContext(),
                lecture.getStartChunk(), lecture.getEndChunk(), lecture.getTone(), lecture.getExamTrack(),
                sceneNo, outline.size(), item);
        if (result.ok()) {
            saveScene(lectureId, result);
        } else {
            saveFailedScene(lectureId, result);
        }

        List<LectureScene> scenes = listScenes(lectureId);
        boolean allOk = !scenes.isEmpty() && scenes.stream()
                .allMatch(s -> SCENE_STATUS_COMPLETE.equals(s.getStatus()));
        long okCount = scenes.stream().filter(s -> SCENE_STATUS_COMPLETE.equals(s.getStatus())).count();
        updateStatus(lectureId, allOk ? STATUS_COMPLETE : okCount > 0 ? STATUS_PARTIAL : STATUS_FAILED);
        return getDetail(lectureId);
    }

    @Transactional
    public Map<String, Object> updateScene(Long lectureId, int sceneNo, LectureSceneUpdateRequest body) {
        verifyOwnership(lectureId);
        LectureScene scene = getScene(lectureId, sceneNo);
        if (scene == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "场景不存在");

        if (body.getTitle() != null && !body.getTitle().isBlank()) scene.setTitle(body.getTitle().trim());
        if (body.getRole() != null && !body.getRole().isBlank()) scene.setRole(body.getRole().trim());
        if (body.getTemplate() != null && !body.getTemplate().isBlank()) scene.setTemplate(body.getTemplate().trim());
        if (body.getDurationSec() != null) scene.setDurationSec(body.getDurationSec());
        if (body.getVisual() != null) {
            scene.setVisualJson(writeJson(body.getVisual()));
        }
        if (body.getNarrationSegments() != null) {
            scene.setNarrationJson(writeJson(body.getNarrationSegments()));
        }
        if (body.getSourceRefs() != null) {
            scene.setSourceRefsJson(writeJson(body.getSourceRefs()));
        }
        scene.setStatus(SCENE_STATUS_COMPLETE);
        scene.setErrorMsg(null);
        sceneMapper.updateById(scene);
        return getDetail(lectureId);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getDetail(Long lectureId) {
        verifyOwnership(lectureId);
        Lecture lecture = getById(lectureId);
        if (lecture == null) throw notFound(lectureId);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", lecture.getId());
        data.put("docId", lecture.getDocId());
        data.put("title", lecture.getTitle());
        data.put("status", lecture.getStatus());
        data.put("targetMinutes", lecture.getTargetMinutes());
        data.put("tone", "EXAM".equals(lecture.getTone()) ? "EXAM" : "UNDERSTAND");
        data.put("examTrack", lecture.getExamTrack());
        data.put("totalScenes", lecture.getTotalScenes());
        data.put("createdAt", lecture.getCreatedAt() != null ? lecture.getCreatedAt().toString() : null);
        data.put("outline", parseOutline(lecture.getOutlineJson()).stream().map(this::outlineToMap).toList());

        List<Map<String, Object>> sceneList = new ArrayList<>();
        for (LectureScene scene : listScenes(lectureId)) {
            sceneList.add(sceneToMap(scene));
        }
        data.put("scenes", sceneList);
        return data;
    }

    @Transactional(readOnly = true)
    public String exportMarkdown(Long lectureId) {
        verifyOwnership(lectureId);
        Lecture lecture = getById(lectureId);
        if (lecture == null) throw notFound(lectureId);
        List<LectureScene> scenes = listScenes(lectureId);
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(lecture.getTitle()).append("\n\n");
        sb.append("> 目标时长：").append(lecture.getTargetMinutes()).append(" 分钟\n\n");

        if (scenes.isEmpty()) {
            for (LectureGenerator.OutlineItem item : parseOutline(lecture.getOutlineJson())) {
                sb.append("## ").append(item.no()).append(". ").append(item.title()).append("\n\n");
                sb.append(item.keyPoint()).append("\n\n");
            }
            return sb.toString();
        }

        for (LectureScene scene : scenes) {
            sb.append("## ").append(scene.getSceneNo()).append(". ").append(scene.getTitle()).append("\n\n");
            List<Map<String, Object>> narration = parseJsonList(scene.getNarrationJson());
            for (int i = 0; i < narration.size(); i++) {
                Object text = narration.get(i).get("text");
                sb.append(i + 1).append(". ").append(text == null ? "" : text).append("\n\n");
            }
            Map<String, Object> visual = parseJsonObject(scene.getVisualJson());
            if (!visual.isEmpty()) {
                sb.append("### 画面要点\n\n");
                for (Object bullet : asList(visual.get("bullets"))) {
                    sb.append("- ").append(bullet).append("\n");
                }
                sb.append("\n");
            }
            List<Map<String, Object>> refs = parseJsonList(scene.getSourceRefsJson());
            if (!refs.isEmpty()) {
                sb.append("### 原文引用\n\n");
                for (Map<String, Object> ref : refs) {
                    sb.append("- ").append(ref.get("quote") == null ? "" : ref.get("quote")).append("\n");
                }
                sb.append("\n");
            }
        }
        return sb.toString();
    }

    @Transactional
    public void updateStatus(Long lectureId, String status) {
        Lecture update = new Lecture();
        update.setId(lectureId);
        update.setStatus(status);
        lectureMapper.updateById(update);
    }

    @Transactional
    public void updateTotalScenes(Long lectureId, int total) {
        Lecture update = new Lecture();
        update.setId(lectureId);
        update.setTotalScenes(total);
        lectureMapper.updateById(update);
    }

    @Transactional
    public void finalizeInterrupted(Long lectureId) {
        Lecture lecture = getById(lectureId);
        if (lecture == null || !STATUS_GENERATING.equals(lecture.getStatus())) return;
        long ok = listScenes(lectureId).stream()
                .filter(s -> SCENE_STATUS_COMPLETE.equals(s.getStatus()))
                .count();
        updateStatus(lectureId, ok > 0 ? STATUS_PARTIAL : STATUS_FAILED);
        log.warn("讲解文稿中断收尾: lectureId={}, ok={}", lectureId, ok);
    }

    @Transactional(readOnly = true)
    public void verifyOwnership(Long lectureId) {
        Lecture lecture = getById(lectureId);
        if (lecture == null) throw notFound(lectureId);
        Document doc = documentService.getById(lecture.getDocId());
        if (doc == null || !doc.getUserId().equals(SecurityUtils.getCurrentUserId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权操作此讲解文稿");
        }
    }

    private List<LectureScene> listScenes(Long lectureId) {
        return sceneMapper.selectList(
                new LambdaQueryWrapper<LectureScene>()
                        .eq(LectureScene::getLectureId, lectureId)
                        .orderByAsc(LectureScene::getSceneNo));
    }

    private LectureScene getScene(Long lectureId, int sceneNo) {
        return sceneMapper.selectOne(
                new LambdaQueryWrapper<LectureScene>()
                        .eq(LectureScene::getLectureId, lectureId)
                        .eq(LectureScene::getSceneNo, sceneNo)
                        .last("LIMIT 1"));
    }

    private void saveScene(Long lectureId, LectureGenerator.SceneResult result) {
        LectureScene scene = LectureScene.builder()
                .lectureId(lectureId)
                .sceneNo(result.no())
                .title(result.title())
                .role(result.role())
                .template(result.template())
                .durationSec(result.durationSec())
                .visualJson(result.visualJson())
                .narrationJson(result.narrationJson())
                .sourceRefsJson(result.sourceRefsJson())
                .status(SCENE_STATUS_COMPLETE)
                .build();
        sceneMapper.upsertScene(scene);
    }

    private void saveFailedScene(Long lectureId, LectureGenerator.SceneResult result) {
        LectureScene scene = LectureScene.builder()
                .lectureId(lectureId)
                .sceneNo(result.no())
                .title(result.title())
                .role(result.role())
                .template(result.template())
                .durationSec(result.durationSec())
                .visualJson("{}")
                .narrationJson("[]")
                .sourceRefsJson("[]")
                .status(SCENE_STATUS_FAILED)
                .errorMsg(truncate(result.error(), 500))
                .build();
        sceneMapper.upsertScene(scene);
    }

    private Map<String, Object> sceneToMap(LectureScene scene) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("sceneNo", scene.getSceneNo());
        map.put("title", scene.getTitle());
        map.put("role", scene.getRole());
        map.put("template", scene.getTemplate());
        map.put("durationSec", scene.getDurationSec());
        map.put("status", scene.getStatus());
        map.put("errorMsg", scene.getErrorMsg());
        map.put("visual", parseJsonObject(scene.getVisualJson()));
        map.put("narrationSegments", parseJsonList(scene.getNarrationJson()));
        map.put("sourceRefs", parseJsonList(scene.getSourceRefsJson()));
        return map;
    }

    private Map<String, Object> sceneToMap(LectureGenerator.SceneResult result) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("sceneNo", result.no());
        map.put("title", result.title());
        map.put("role", result.role());
        map.put("template", result.template());
        map.put("durationSec", result.durationSec());
        map.put("status", SCENE_STATUS_COMPLETE);
        map.put("visual", parseJsonObject(result.visualJson()));
        map.put("narrationSegments", parseJsonList(result.narrationJson()));
        map.put("sourceRefs", parseJsonList(result.sourceRefsJson()));
        return map;
    }

    private Map<String, Object> outlineToMap(LectureGenerator.OutlineItem item) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("no", item.no());
        map.put("title", item.title());
        map.put("role", item.role());
        map.put("template", item.template());
        map.put("durationSec", item.durationSec());
        map.put("keyPoint", item.keyPoint());
        return map;
    }

    private String writeOutlineJson(List<LectureGenerator.OutlineItem> outline) {
        List<Map<String, Object>> maps = outline.stream().map(this::outlineToMap).toList();
        return writeJson(maps);
    }

    private List<LectureGenerator.OutlineItem> parseOutline(String outlineJson) {
        List<Map<String, Object>> maps = parseJsonList(outlineJson);
        List<LectureGenerator.OutlineItem> items = new ArrayList<>();
        int no = 1;
        for (Map<String, Object> map : maps) {
            String title = map.get("title") instanceof String s ? s.trim() : "";
            if (title.isBlank()) continue;
            items.add(new LectureGenerator.OutlineItem(
                    map.get("no") instanceof Number n ? n.intValue() : no,
                    title,
                    map.get("role") instanceof String r ? r : "concept",
                    map.get("template") instanceof String t ? t : "concept",
                    map.get("durationSec") instanceof Number d ? d.intValue() : 45,
                    map.get("keyPoint") instanceof String k ? k : ""
            ));
            no++;
        }
        return items;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 序列化失败: " + e.getMessage());
        }
    }

    private List<Map<String, Object>> parseJsonList(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
        } catch (Exception e) {
            log.warn("JSON 列表解析失败: {}", e.getMessage());
            return List.of();
        }
    }

    private Map<String, Object> parseJsonObject(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.warn("JSON 对象解析失败: {}", e.getMessage());
            return Map.of();
        }
    }

    @SuppressWarnings("unchecked")
    private List<Object> asList(Object value) {
        return value instanceof List<?> list ? (List<Object>) list : List.of();
    }

    private ResponseStatusException notFound(Long lectureId) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "讲解文稿不存在: " + lectureId);
    }

    private String truncate(String text, int max) {
        if (text == null) return null;
        return text.length() > max ? text.substring(0, max - 3) + "..." : text;
    }

    public Map<String, Object> getQuota(Long userId) {
        LocalDate today = LocalDate.now();
        String key = QUOTA_KEY + userId + ":" + today;
        long used = 0;
        try {
            Object value = redisTemplate.opsForValue().get(key);
            if (value instanceof Number n) used = n.longValue();
            else if (value instanceof String s && !s.isBlank()) {
                try { used = Long.parseLong(s); } catch (NumberFormatException ignored) {}
            }
        } catch (Exception e) {
            log.warn("读取讲解文稿配额失败: userId={}, error={}", userId, e.getMessage());
        }
        int limit = resolveQuotaLimit(userId);
        long remaining = Math.max(0, limit - used);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("limit", limit);
        data.put("used", used);
        data.put("remaining", remaining);
        data.put("resetAt", today.plusDays(1).atStartOfDay().toString());
        return data;
    }

    public List<Map<String, Object>> listQuotaUsers() {
        List<User> users = userMapper.selectList(
                new LambdaQueryWrapper<User>().orderByAsc(User::getUsername));
        List<Map<String, Object>> result = new ArrayList<>();
        for (User user : users) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("userId", user.getId());
            item.put("username", user.getUsername());
            item.put("displayName", user.getDisplayName());
            item.putAll(getQuota(user.getId()));
            result.add(item);
        }
        return result;
    }

    public void updateQuotaLimit(Long userId, Integer limit) {
        String key = QUOTA_LIMIT_KEY + userId;
        if (limit == null || limit <= 0) {
            redisTemplate.delete(key);
            return;
        }
        redisTemplate.opsForValue().set(key, Math.min(100, limit));
    }

    private int resolveQuotaLimit(Long userId) {
        try {
            Object value = redisTemplate.opsForValue().get(QUOTA_LIMIT_KEY + userId);
            if (value instanceof Number n) return Math.max(1, Math.min(100, n.intValue()));
            if (value instanceof String s && !s.isBlank()) {
                return Math.max(1, Math.min(100, Integer.parseInt(s)));
            }
        } catch (Exception e) {
            log.warn("读取单人配额失败，使用默认值: userId={}, error={}", userId, e.getMessage());
        }
        return dailyQuota;
    }

    public boolean tryConsumeGenerationQuota(Long userId) {
        LocalDate today = LocalDate.now();
        String key = QUOTA_KEY + userId + ":" + today;
        try {
            Long count = redisTemplate.opsForValue().increment(key);
            if (count != null && count == 1L) {
                long seconds = Duration.between(
                        LocalDateTime.now(), today.plusDays(1).atStartOfDay()).getSeconds();
                redisTemplate.expire(key, Math.max(1, seconds), TimeUnit.SECONDS);
            }
            return count != null && count <= resolveQuotaLimit(userId);
        } catch (Exception e) {
            log.warn("Redis 配额不可用，本次允许生成: userId={}, error={}", userId, e.getMessage());
            return true;
        }
    }

    public Map<String, Object> getStats() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", lectureMapper.selectCount(null));
        data.put("drafted", countByStatus(STATUS_DRAFTED));
        data.put("generating", countByStatus(STATUS_GENERATING));
        data.put("complete", countByStatus(STATUS_COMPLETE));
        data.put("partial", countByStatus(STATUS_PARTIAL));
        data.put("failed", countByStatus(STATUS_FAILED));
        data.put("completeScenes", sceneMapper.selectCount(
                new LambdaQueryWrapper<LectureScene>()
                        .eq(LectureScene::getStatus, SCENE_STATUS_COMPLETE)));
        data.put("failedScenes", sceneMapper.selectCount(
                new LambdaQueryWrapper<LectureScene>()
                        .eq(LectureScene::getStatus, SCENE_STATUS_FAILED)));

        List<Map<String, Object>> recent = new ArrayList<>();
        List<Lecture> recentLectures = lectureMapper.selectList(
                new LambdaQueryWrapper<Lecture>()
                        .orderByDesc(Lecture::getCreatedAt)
                        .last("LIMIT 10"));
        for (Lecture lecture : recentLectures) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", lecture.getId());
            item.put("docId", lecture.getDocId());
            item.put("title", lecture.getTitle());
            item.put("status", lecture.getStatus());
            item.put("totalScenes", lecture.getTotalScenes());
            item.put("createdAt", lecture.getCreatedAt() != null ? lecture.getCreatedAt().toString() : null);
            recent.add(item);
        }
        data.put("recent", recent);
        return data;
    }

    private long countByStatus(String status) {
        return lectureMapper.selectCount(
                new LambdaQueryWrapper<Lecture>().eq(Lecture::getStatus, status));
    }

    private static final String GENERATION_LOCK_KEY = "lecture:gen:";
    private static final String QUOTA_KEY = "lecture:quota:user:";
    private static final String QUOTA_LIMIT_KEY = "lecture:quota:limit:user:";

    public boolean tryBeginGeneration(Long docId) {
        String token = UUID.randomUUID().toString();
        String key = GENERATION_LOCK_KEY + docId;
        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(key, token, 45, TimeUnit.MINUTES);
            if (Boolean.TRUE.equals(acquired)) {
                activeLockTokens.put(docId, token);
                return true;
            }
            return false;
        } catch (Exception e) {
            log.warn("Redis 生成锁不可用，回退本地锁: docId={}, error={}", docId, e.getMessage());
            if (fallbackLocks.putIfAbsent(docId, token) == null) {
                activeLockTokens.put(docId, token);
                return true;
            }
            return false;
        }
    }

    public void endGeneration(Long docId) {
        String token = activeLockTokens.remove(docId);
        if (token == null) return;
        String key = GENERATION_LOCK_KEY + docId;
        try {
            Object current = redisTemplate.opsForValue().get(key);
            if (token.equals(current)) {
                redisTemplate.delete(key);
            }
        } catch (Exception e) {
            log.warn("Redis 释放锁失败，使用本地锁清理: docId={}, error={}", docId, e.getMessage());
            fallbackLocks.remove(docId, token);
        }
    }
}
