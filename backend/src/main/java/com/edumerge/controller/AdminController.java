package com.edumerge.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.edumerge.common.result.Result;
import com.edumerge.entity.ChatHistory;
import com.edumerge.entity.Document;
import com.edumerge.entity.FlashcardReviewLog;
import com.edumerge.entity.MindMap;
import com.edumerge.entity.QuizAttempt;
import com.edumerge.entity.StudyNote;
import com.edumerge.entity.User;
import com.edumerge.mapper.ChatHistoryMapper;
import com.edumerge.mapper.DocumentMapper;
import com.edumerge.mapper.FlashcardMapper;
import com.edumerge.mapper.FlashcardReviewLogMapper;
import com.edumerge.mapper.MindMapMapper;
import com.edumerge.mapper.QuizAttemptMapper;
import com.edumerge.mapper.QuizMapper;
import com.edumerge.mapper.StudyNoteMapper;
import com.edumerge.mapper.UserMapper;
import com.edumerge.security.SecurityUtils;
import com.edumerge.dto.UpdateUserRoleRequest;
import com.edumerge.dto.UpdateUserStatusRequest;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 管理员端 API — 平台全局数据管理
 */
@Slf4j
@RestController
@RequestMapping("/admin")
public class AdminController {

    private final UserMapper userMapper;
    private final DocumentMapper documentMapper;
    private final QuizAttemptMapper quizAttemptMapper;
    private final FlashcardReviewLogMapper flashcardReviewLogMapper;
    private final ChatHistoryMapper chatHistoryMapper;
    private final FlashcardMapper flashcardMapper;
    private final QuizMapper quizMapper;
    private final MindMapMapper mindMapMapper;
    private final StudyNoteMapper studyNoteMapper;

    public AdminController(UserMapper userMapper, DocumentMapper documentMapper,
                           QuizAttemptMapper quizAttemptMapper,
                           FlashcardReviewLogMapper flashcardReviewLogMapper,
                           ChatHistoryMapper chatHistoryMapper,
                           FlashcardMapper flashcardMapper, QuizMapper quizMapper,
                           MindMapMapper mindMapMapper, StudyNoteMapper studyNoteMapper) {
        this.userMapper = userMapper;
        this.documentMapper = documentMapper;
        this.quizAttemptMapper = quizAttemptMapper;
        this.flashcardReviewLogMapper = flashcardReviewLogMapper;
        this.chatHistoryMapper = chatHistoryMapper;
        this.flashcardMapper = flashcardMapper;
        this.quizMapper = quizMapper;
        this.mindMapMapper = mindMapMapper;
        this.studyNoteMapper = studyNoteMapper;
    }

    /** GET /api/admin/users — 全量用户列表（含文档数、近期活跃） */
    @GetMapping("/users")
    public Result<List<AdminUserResponse>> listUsers(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        log.info("[管理员] 查询用户列表: page={}, size={}", page, size);
        Long adminId = SecurityUtils.getCurrentUserId();

        // 批量查询文档数：按用户分组
        List<Document> allDocs = documentMapper.selectList(
                new LambdaQueryWrapper<Document>().eq(Document::getDeleted, 0));
        Map<Long, Long> docCountByUser = allDocs.stream()
                .collect(Collectors.groupingBy(Document::getUserId, Collectors.counting()));

        Map<Long, String> lastUploadByUser = allDocs.stream()
                .filter(d -> d.getCreatedAt() != null)
                .collect(Collectors.groupingBy(Document::getUserId,
                        Collectors.collectingAndThen(
                                Collectors.maxBy(Comparator.comparing(Document::getCreatedAt)),
                                opt -> opt.map(d -> d.getCreatedAt().toLocalDate().toString()).orElse(null))));

        // 近 14 天测验/闪卡活动
        LocalDateTime twoWeeksAgo = LocalDateTime.now().minusDays(14);
        List<QuizAttempt> recentAttempts = quizAttemptMapper.selectList(
                new LambdaQueryWrapper<QuizAttempt>().ge(QuizAttempt::getCreatedAt, twoWeeksAgo));
        Map<Long, Long> quizCountByUser = recentAttempts.stream()
                .collect(Collectors.groupingBy(QuizAttempt::getUserId, Collectors.counting()));

        List<FlashcardReviewLog> recentReviews = flashcardReviewLogMapper.selectList(
                new LambdaQueryWrapper<FlashcardReviewLog>().ge(FlashcardReviewLog::getCreatedAt, twoWeeksAgo));
        Map<Long, Long> reviewCountByUser = recentReviews.stream()
                .collect(Collectors.groupingBy(FlashcardReviewLog::getUserId, Collectors.counting()));

        // 查询用户（未删除）；传 page 时分页（size 默认 50），不传保持全量（兼容现有看板前端统计）
        List<User> users;
        if (page != null) {
            int pageSize = size != null && size > 0 ? size : 50;
            users = userMapper.selectPage(
                    new Page<>(page, pageSize),
                    new LambdaQueryWrapper<User>().eq(User::getDeleted, 0).orderByAsc(User::getId))
                    .getRecords();
        } else {
            users = userMapper.selectList(
                    new LambdaQueryWrapper<User>().eq(User::getDeleted, 0).orderByAsc(User::getId));
        }

        List<AdminUserResponse> resp = users.stream().map(u -> {
            long docCount = docCountByUser.getOrDefault(u.getId(), 0L);
            long quizCount = quizCountByUser.getOrDefault(u.getId(), 0L);
            long reviewCount = reviewCountByUser.getOrDefault(u.getId(), 0L);

            String activityLevel;
            if (quizCount + reviewCount > 0) activityLevel = "active";
            else if (docCount > 0) activityLevel = "uploaded";
            else activityLevel = "none";

            return AdminUserResponse.builder()
                    .id(u.getId())
                    .username(u.getUsername())
                    .displayName(u.getDisplayName())
                    .email(u.getEmail())
                    .role(u.getRole() != null ? u.getRole() : "USER")
                    .status(u.getStatus())
                    .docCount(docCount)
                    .lastUploadDate(lastUploadByUser.get(u.getId()))
                    .recentQuizAttempts(quizCount)
                    .recentFlashcardReviews(reviewCount)
                    .activityLevel(activityLevel)
                    .createdAt(u.getCreatedAt() != null ? u.getCreatedAt().toString() : null)
                    .updatedAt(u.getUpdatedAt() != null ? u.getUpdatedAt().toString() : null)
                    .build();
        }).toList();

        return Result.success(resp);
    }

    /** GET /api/admin/activity — 全局最近活动时间线 */
    @GetMapping("/activity")
    public Result<List<ActivityEvent>> recentActivity() {
        log.info("[管理员] 查询全局活动时间线");
        List<ActivityEvent> events = new ArrayList<>();
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
        LocalDateTime twoWeeksAgo = LocalDateTime.now().minusDays(14);

        // 文档上传
        List<Document> recentDocs = documentMapper.selectList(
                new LambdaQueryWrapper<Document>()
                        .eq(Document::getDeleted, 0)
                        .ge(Document::getCreatedAt, twoWeeksAgo)
                        .orderByDesc(Document::getCreatedAt)
                        .last("LIMIT 10"));
        for (Document d : recentDocs) {
            User u = userMapper.selectById(d.getUserId());
            events.add(ActivityEvent.builder()
                    .type("upload")
                    .userId(d.getUserId())
                    .username(u != null ? u.getUsername() : "unknown")
                    .description("上传了文档「" + (d.getTitle() != null ? d.getTitle() : d.getFileName()) + "」")
                    .time(d.getCreatedAt() != null ? d.getCreatedAt().format(fmt) : null)
                    .build());
        }

        // 测验答题
        List<QuizAttempt> recentQuizzes = quizAttemptMapper.selectList(
                new LambdaQueryWrapper<QuizAttempt>()
                        .ge(QuizAttempt::getCreatedAt, twoWeeksAgo)
                        .orderByDesc(QuizAttempt::getCreatedAt)
                        .last("LIMIT 10"));
        for (QuizAttempt qa : recentQuizzes) {
            User u = userMapper.selectById(qa.getUserId());
            events.add(ActivityEvent.builder()
                    .type("quiz")
                    .userId(qa.getUserId())
                    .username(u != null ? u.getUsername() : "unknown")
                    .description("完成了 1 次测验 (" + qa.getCorrectCount() + "/" + qa.getTotalQuestions() + ")")
                    .time(qa.getCreatedAt() != null ? qa.getCreatedAt().format(fmt) : null)
                    .build());
        }

        // 闪卡复习
        List<FlashcardReviewLog> recentCards = flashcardReviewLogMapper.selectList(
                new LambdaQueryWrapper<FlashcardReviewLog>()
                        .ge(FlashcardReviewLog::getCreatedAt, twoWeeksAgo)
                        .orderByDesc(FlashcardReviewLog::getCreatedAt)
                        .last("LIMIT 10"));
        Map<Long, Long> cardCountByUser = recentCards.stream()
                .collect(Collectors.groupingBy(FlashcardReviewLog::getUserId, Collectors.counting()));
        // 每人只显示一条汇总
        Set<Long> shownCardUsers = new HashSet<>();
        for (FlashcardReviewLog r : recentCards) {
            if (!shownCardUsers.add(r.getUserId())) continue;
            User u = userMapper.selectById(r.getUserId());
            long cnt = cardCountByUser.getOrDefault(r.getUserId(), 1L);
            events.add(ActivityEvent.builder()
                    .type("flashcard")
                    .userId(r.getUserId())
                    .username(u != null ? u.getUsername() : "unknown")
                    .description("复习了 " + cnt + " 张闪卡")
                    .time(r.getCreatedAt() != null ? r.getCreatedAt().format(fmt) : null)
                    .build());
        }

        // 对话
        List<ChatHistory> recentChats = chatHistoryMapper.selectList(
                new LambdaQueryWrapper<ChatHistory>()
                        .ge(ChatHistory::getCreatedAt, twoWeeksAgo)
                        .orderByDesc(ChatHistory::getCreatedAt)
                        .last("LIMIT 10"));
        Map<Long, Long> chatCountByUser = recentChats.stream()
                .collect(Collectors.groupingBy(ChatHistory::getUserId, Collectors.counting()));
        Set<Long> shownChatUsers = new HashSet<>();
        for (ChatHistory ch : recentChats) {
            if (!shownChatUsers.add(ch.getUserId())) continue;
            User u = userMapper.selectById(ch.getUserId());
            long cnt = chatCountByUser.getOrDefault(ch.getUserId(), 1L);
            events.add(ActivityEvent.builder()
                    .type("chat")
                    .userId(ch.getUserId())
                    .username(u != null ? u.getUsername() : "unknown")
                    .description("与 AI 对话了 " + cnt + " 轮")
                    .time(ch.getCreatedAt() != null ? ch.getCreatedAt().format(fmt) : null)
                    .build());
        }

        // 按时间倒序 + 限制总数
        events.sort(Comparator.comparing(ActivityEvent::getTime, Comparator.nullsLast(Comparator.reverseOrder())));
        return Result.success(events.size() > 20 ? events.subList(0, 20) : events);
    }

    /** PUT /api/admin/users/{id}/role — 修改用户角色 */
    @PutMapping("/users/{id}/role")
    public Result<String> updateUserRole(@PathVariable Long id,
                                         @Valid @RequestBody UpdateUserRoleRequest req) {
        String newRole = req.getRole();
        User user = userMapper.selectById(id);
        if (user == null) return Result.fail(404, "用户不存在");
        user.setRole(newRole);
        userMapper.updateById(user);
        log.info("[管理员] 修改用户角色: userId={}, role={}, operator={}",
                id, newRole, SecurityUtils.getCurrentUserId());
        return Result.success("角色已更新为 " + newRole);
    }

    /** PUT /api/admin/users/{id}/status — 启用/禁用用户 */
    @PutMapping("/users/{id}/status")
    public Result<String> toggleUserStatus(@PathVariable Long id,
                                           @Valid @RequestBody UpdateUserStatusRequest req) {
        Integer newStatus = req.getStatus();
        User user = userMapper.selectById(id);
        if (user == null) return Result.fail(404, "用户不存在");
        user.setStatus(newStatus);
        userMapper.updateById(user);
        log.info("[管理员] 修改用户状态: userId={}, status={}, operator={}",
                id, newStatus, SecurityUtils.getCurrentUserId());
        return Result.success(newStatus == 1 ? "用户已启用" : "用户已禁用");
    }

    /** GET /api/admin/documents — 全量文档列表（含用户信息） */
    @GetMapping("/documents")
    public Result<List<AdminDocumentResponse>> listDocuments(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        log.info("[管理员] 查询文档列表: page={}, size={}", page, size);
        // 传 page 时分页（size 默认 50），不传保持全量（兼容现有前端消费）
        List<Document> docs;
        LambdaQueryWrapper<Document> wrapper = new LambdaQueryWrapper<Document>()
                .eq(Document::getDeleted, 0).orderByDesc(Document::getCreatedAt);
        if (page != null) {
            int pageSize = size != null && size > 0 ? size : 50;
            docs = documentMapper.selectPage(new Page<>(page, pageSize), wrapper).getRecords();
        } else {
            docs = documentMapper.selectList(wrapper);
        }
        Map<Long, User> userMap = new HashMap<>();
        List<AdminDocumentResponse> resp = docs.stream().map(d -> {
            User u = userMap.computeIfAbsent(d.getUserId(), userMapper::selectById);
            return AdminDocumentResponse.builder()
                    .id(d.getId())
                    .fileName(d.getFileName())
                    .title(d.getTitle() != null ? d.getTitle() : d.getFileName())
                    .fileType(d.getFileType())
                    .fileSize(d.getFileSize())
                    .status(d.getStatus())
                    .chunkCount(d.getChunkCount())
                    .userId(d.getUserId())
                    .username(u != null ? u.getUsername() : "unknown")
                    .displayName(u != null ? u.getDisplayName() : null)
                    .createdAt(d.getCreatedAt() != null ? d.getCreatedAt().toString() : null)
                    .build();
        }).toList();
        return Result.success(resp);
    }

    /** GET /api/admin/users/{id}/detail — 用户详情（含文档列表 + 近期活动） */
    @GetMapping("/users/{id}/detail")
    public Result<UserDetailResponse> userDetail(@PathVariable Long id) {
        log.info("[管理员] 查询用户详情: userId={}", id);
        User user = userMapper.selectById(id);
        if (user == null) return Result.fail(404, "用户不存在");

        // 用户文档
        List<Document> userDocs = documentMapper.selectList(
                new LambdaQueryWrapper<Document>()
                        .eq(Document::getUserId, id)
                        .eq(Document::getDeleted, 0)
                        .orderByDesc(Document::getCreatedAt));
        List<UserDetailResponse.UserDoc> docs = userDocs.stream().map(d ->
                UserDetailResponse.UserDoc.builder()
                        .docId(d.getId())
                        .fileName(d.getFileName())
                        .title(d.getTitle() != null ? d.getTitle() : d.getFileName())
                        .fileType(d.getFileType())
                        .fileSize(d.getFileSize())
                        .status(d.getStatus())
                        .createdAt(d.getCreatedAt() != null ? d.getCreatedAt().toString() : null)
                        .build()
        ).toList();

        // 近期活动摘要（30 天）
        LocalDateTime thirtyDaysAgo = LocalDateTime.now().minusDays(30);
        long quizCount = quizAttemptMapper.selectCount(
                new LambdaQueryWrapper<QuizAttempt>()
                        .eq(QuizAttempt::getUserId, id)
                        .ge(QuizAttempt::getCreatedAt, thirtyDaysAgo));
        long reviewCount = flashcardReviewLogMapper.selectCount(
                new LambdaQueryWrapper<FlashcardReviewLog>()
                        .eq(FlashcardReviewLog::getUserId, id)
                        .ge(FlashcardReviewLog::getCreatedAt, thirtyDaysAgo));
        long chatCount = chatHistoryMapper.selectCount(
                new LambdaQueryWrapper<ChatHistory>()
                        .eq(ChatHistory::getUserId, id)
                        .ge(ChatHistory::getCreatedAt, thirtyDaysAgo));

        UserDetailResponse detail = UserDetailResponse.builder()
                .id(user.getId())
                .username(user.getUsername())
                .displayName(user.getDisplayName())
                .email(user.getEmail())
                .role(user.getRole() != null ? user.getRole() : "USER")
                .status(user.getStatus())
                .createdAt(user.getCreatedAt() != null ? user.getCreatedAt().toString() : null)
                .documents(docs)
                .recentQuizAttempts(quizCount)
                .recentFlashcardReviews(reviewCount)
                .recentChatExchanges(chatCount)
                .build();
        return Result.success(detail);
    }

    /** GET /api/admin/ai-usage — 各用户 AI 生成统计 */
    @GetMapping("/ai-usage")
    public Result<List<AiUsageResponse>> aiUsage() {
        log.info("[管理员] 查询 AI 用量统计");
        // 批量查询所有生成内容 + 按用户聚合
        List<com.edumerge.entity.Flashcard> allCards = flashcardMapper.selectList(null);
        List<com.edumerge.entity.Quiz> allQuizzes = quizMapper.selectList(null);
        List<MindMap> allMaps = mindMapMapper.selectList(null);
        List<StudyNote> allNotes = studyNoteMapper.selectList(null);
        Map<Long, Long> chatCounts = chatHistoryMapper.selectList(null).stream()
                .collect(Collectors.groupingBy(ChatHistory::getUserId, Collectors.counting()));

        // 反查每个资源的 userId（通过 docId → Document.userId）
        List<Document> allDocs = documentMapper.selectList(
                new LambdaQueryWrapper<Document>().eq(Document::getDeleted, 0));
        Map<Long, Long> docUserMap = allDocs.stream()
                .collect(Collectors.toMap(Document::getId, Document::getUserId));

        Map<Long, long[]> usage = new HashMap<>(); // [flashcards, quizzes, mindMaps, notes, chats]
        for (com.edumerge.entity.Flashcard c : allCards) {
            Long uid = c.getUserId() != null ? c.getUserId() : docUserMap.get(c.getDocId());
            if (uid != null) usage.computeIfAbsent(uid, k -> new long[5])[0]++;
        }
        for (com.edumerge.entity.Quiz q : allQuizzes) {
            Long uid = q.getUserId() != null ? q.getUserId() : docUserMap.get(q.getDocId());
            if (uid != null) usage.computeIfAbsent(uid, k -> new long[5])[1]++;
        }
        for (MindMap m : allMaps) {
            Long uid = docUserMap.get(m.getDocId());
            if (uid != null) usage.computeIfAbsent(uid, k -> new long[5])[2]++;
        }
        for (StudyNote n : allNotes) {
            Long uid = docUserMap.get(n.getDocId());
            if (uid != null) usage.computeIfAbsent(uid, k -> new long[5])[3]++;
        }
        usage.forEach((uid, arr) -> arr[4] = chatCounts.getOrDefault(uid, 0L));

        Map<Long, User> userMap = userMapper.selectList(null).stream()
                .collect(Collectors.toMap(User::getId, u -> u));

        List<AiUsageResponse> resp = usage.entrySet().stream()
                .filter(e -> {
                    long[] arr = e.getValue();
                    return arr[0] + arr[1] + arr[2] + arr[3] + arr[4] > 0;
                })
                .map(e -> {
                    long[] arr = e.getValue();
                    User u = userMap.get(e.getKey());
                    return AiUsageResponse.builder()
                            .userId(e.getKey())
                            .username(u != null ? u.getUsername() : "unknown")
                            .displayName(u != null ? u.getDisplayName() : null)
                            .totalFlashcards(arr[0])
                            .totalQuizzes(arr[1])
                            .totalMindMaps(arr[2])
                            .totalStudyNotes(arr[3])
                            .totalChatExchanges(arr[4])
                            .build();
                })
                .sorted((a, b) -> Long.compare(
                        b.getTotalFlashcards() + b.getTotalQuizzes() + b.getTotalMindMaps() + b.getTotalStudyNotes() + b.getTotalChatExchanges(),
                        a.getTotalFlashcards() + a.getTotalQuizzes() + a.getTotalMindMaps() + a.getTotalStudyNotes() + a.getTotalChatExchanges()))
                .toList();
        return Result.success(resp);
    }

    /** GET /api/admin/storage — 存储用量 */
    @GetMapping("/storage")
    public Result<StorageResponse> storage() {
        log.info("[管理员] 查询存储用量");
        // 上传目录大小
        String uploadDir = System.getProperty("user.dir") + "/uploads";
        java.io.File dir = new java.io.File(uploadDir);
        long uploadSize = dirSize(dir);

        // 按用户统计文档大小
        List<Document> allDocs = documentMapper.selectList(
                new LambdaQueryWrapper<Document>().eq(Document::getDeleted, 0));
        Map<Long, Long> sizeByUser = new HashMap<>();
        Map<Long, Long> countByUser = new HashMap<>();
        for (Document d : allDocs) {
            if (d.getFileSize() != null) {
                sizeByUser.merge(d.getUserId(), (long) d.getFileSize(), Long::sum);
                countByUser.merge(d.getUserId(), 1L, Long::sum);
            }
        }
        Map<Long, User> userMap = userMapper.selectList(null).stream()
                .collect(Collectors.toMap(User::getId, u -> u));

        List<StorageResponse.UserStorage> perUser = sizeByUser.entrySet().stream()
                .sorted(Map.Entry.<Long, Long>comparingByValue().reversed())
                .map(e -> {
                    User u = userMap.get(e.getKey());
                    return StorageResponse.UserStorage.builder()
                            .userId(e.getKey())
                            .username(u != null ? u.getUsername() : "unknown")
                            .displayName(u != null ? u.getDisplayName() : null)
                            .totalSize(e.getValue())
                            .fileCount(countByUser.getOrDefault(e.getKey(), 0L))
                            .build();
                }).toList();

        // 磁盘信息（Linux-only）
        String diskTotal = "N/A", diskFree = "N/A", diskUsed = "N/A";
        try {
            java.io.File root = new java.io.File("/");
            diskTotal = formatBytes(root.getTotalSpace());
            diskFree = formatBytes(root.getFreeSpace());
            diskUsed = formatBytes(root.getTotalSpace() - root.getFreeSpace());
        } catch (Exception ignored) {}

        StorageResponse resp = StorageResponse.builder()
                .uploadDirSize(uploadSize)
                .uploadDirSizeFormatted(formatBytes(uploadSize))
                .totalDisk(diskTotal)
                .freeDisk(diskFree)
                .usedDisk(diskUsed)
                .perUser(perUser)
                .build();
        return Result.success(resp);
    }

    /** GET /api/admin/users/export — 导出用户列表 CSV（导出始终为全量，不分页） */
    @GetMapping(value = "/users/export", produces = "text/csv; charset=UTF-8")
    public String exportUsers() {
        log.info("[管理员] 导出用户列表 CSV");
        List<AdminUserResponse> users = listUsers(null, null).getData();
        StringBuilder sb = new StringBuilder();
        sb.append("﻿"); // BOM for Excel UTF-8
        sb.append("ID,用户名,显示名,邮箱,角色,状态,文档数,最近上传,近期测验(14d),近期闪卡(14d),活跃度,注册日期\n");
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd");
        for (AdminUserResponse u : users) {
            sb.append(String.format("%d,%s,%s,%s,%s,%s,%d,%s,%d,%d,%s,%s\n",
                    u.getId(),
                    csvEscape(u.getUsername()),
                    csvEscape(u.getDisplayName() != null ? u.getDisplayName() : ""),
                    csvEscape(u.getEmail() != null ? u.getEmail() : ""),
                    u.getRole(),
                    u.getStatus() == 1 ? "启用" : "禁用",
                    u.getDocCount(),
                    u.getLastUploadDate() != null ? u.getLastUploadDate() : "",
                    u.getRecentQuizAttempts(),
                    u.getRecentFlashcardReviews(),
                    u.getActivityLevel(),
                    u.getCreatedAt() != null ? u.getCreatedAt().substring(0, 10) : ""));
        }
        return sb.toString();
    }

    private static String csvEscape(String s) {
        if (s == null) return "";
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    private static long dirSize(java.io.File dir) {
        if (dir == null || !dir.exists()) return 0;
        if (dir.isFile()) return dir.length();
        long size = 0;
        java.io.File[] files = dir.listFiles();
        if (files != null) for (java.io.File f : files) size += dirSize(f);
        return size;
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024 * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024));
        return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }

    // ===== DTOs =====

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class AdminUserResponse {
        private Long id; private String username; private String displayName;
        private String email; private String role; private Integer status;
        private Long docCount; private String lastUploadDate;
        private Long recentQuizAttempts; private Long recentFlashcardReviews;
        private String activityLevel; private String createdAt; private String updatedAt;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class ActivityEvent {
        private String type; private Long userId; private String username;
        private String description; private String time;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class AdminDocumentResponse {
        private Long id; private String fileName; private String title;
        private String fileType; private Long fileSize; private String status;
        private Integer chunkCount; private Long userId; private String username;
        private String displayName; private String createdAt;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class UserDetailResponse {
        private Long id; private String username; private String displayName;
        private String email; private String role; private Integer status; private String createdAt;
        private List<UserDoc> documents;
        private long recentQuizAttempts; private long recentFlashcardReviews; private long recentChatExchanges;

        @Data @Builder @NoArgsConstructor @AllArgsConstructor
        public static class UserDoc {
            private Long docId; private String fileName; private String title;
            private String fileType; private Long fileSize; private String status; private String createdAt;
        }
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class AiUsageResponse {
        private Long userId; private String username; private String displayName;
        private long totalFlashcards; private long totalQuizzes;
        private long totalMindMaps; private long totalStudyNotes; private long totalChatExchanges;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class StorageResponse {
        private long uploadDirSize; private String uploadDirSizeFormatted;
        private String totalDisk; private String freeDisk; private String usedDisk;
        private List<UserStorage> perUser;

        @Data @Builder @NoArgsConstructor @AllArgsConstructor
        public static class UserStorage {
            private Long userId; private String username; private String displayName;
            private long totalSize; private long fileCount;
        }
    }
}
