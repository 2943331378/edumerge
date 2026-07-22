package com.edumerge.service;

import com.edumerge.ai.AiNoteGenerator;
import com.edumerge.entity.Document;
import com.edumerge.entity.User;
import com.edumerge.mapper.DocumentMapper;
import com.edumerge.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * C3: 文档处理完成后自动预生成学习材料
 *
 * 设计原则:
 * - 异步执行，不阻塞文档处理主流程
 * - 每日每用户有生成次数上限 (MAX_DAILY_PREPARES)
 * - 失败静默 — 仅记录日志，不向用户报错
 * - 用户可通过 autoPrepare 字段关闭
 */
@Slf4j
@Service
public class AutoPrepareService {

    private static final int MAX_DAILY_PREPARES = 3;
    private static final int MAX_CONTENT_LENGTH = 500_000; // 防止 LLM 输出异常超大内容撑爆 LONGTEXT

    private final UserMapper userMapper;
    private final DocumentMapper documentMapper;
    private final AiNoteGenerator noteGenerator;
    private final DataSource dataSource;

    public AutoPrepareService(UserMapper userMapper,
                               DocumentMapper documentMapper,
                               AiNoteGenerator noteGenerator,
                               DataSource dataSource) {
        this.userMapper = userMapper;
        this.documentMapper = documentMapper;
        this.noteGenerator = noteGenerator;
        this.dataSource = dataSource;
    }

    /**
     * 文档处理完成后异步触发生成笔记骨架
     */
    public void tryAutoPrepare(Long docId, Long userId) {
        if (docId == null || userId == null) return;

        // 1. 检查用户是否开启自动准备
        User user = userMapper.selectById(userId);
        if (user == null || user.getAutoPrepare() == null || user.getAutoPrepare() == 0) {
            log.debug("用户未开启自动准备: userId={}", userId);
            return;
        }

        // 2. 检查今日生成次数
        int todayCount = countTodayPrepares(userId);
        if (todayCount >= MAX_DAILY_PREPARES) {
            log.info("用户今日自动准备次数已达上限: userId={}, count={}", userId, todayCount);
            return;
        }

        // 3. 获取文档信息
        Document doc = documentMapper.selectById(docId);
        if (doc == null) {
            log.debug("文档不存在: docId={}", docId);
            return;
        }

        // 4. 幂等检查 — 文档是否已有笔记
        int existingNotes = countNotesByDocId(docId);
        if (existingNotes > 0) {
            log.debug("文档已有笔记，跳过自动准备: docId={}", docId);
            return;
        }

        // 5. 异步生成笔记骨架
        String docUuid = doc.getDocumentId();
        String docName = doc.getTitle() != null ? doc.getTitle() : doc.getFileName();
        log.info("开始自动准备笔记: userId={}, docId={}, docName={}", userId, docId, docName);

        try {
            AiNoteGenerator.StudyNoteResult result = noteGenerator.generate(
                docId, docUuid, null, null, null, null);

            if (result.isSuccess() && result.getContent() != null && !result.getContent().isBlank()) {
                // 创建 Note 类型 Deck + 存储笔记
                Long deckId = createNoteDeck(docId, docName);
                if (deckId != null) {
                    insertNote(docId, deckId, result.getTitle(), result.getContent(),
                              result.getSourceSummary(), result.getRequirements());
                    logAutoPrepare(userId, docId, "NOTE", "COMPLETED");
                    log.info("自动准备笔记完成: userId={}, docId={}, deckId={}", userId, docId, deckId);
                }
            } else {
                log.warn("自动准备笔记生成结果为空: docId={}", docId);
                logAutoPrepare(userId, docId, "NOTE", "FAILED");
            }
        } catch (Exception e) {
            log.error("自动准备笔记失败: userId={}, docId={}, error={}", userId, docId, e.getMessage());
            logAutoPrepare(userId, docId, "NOTE", "FAILED");
        }
    }

    private int countTodayPrepares(Long userId) {
        String today = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE);
        try (Connection conn = dataSource.getConnection();
             var stmt = conn.prepareStatement(
                 "SELECT COUNT(*) FROM auto_prepare_logs WHERE user_id = ? AND created_at >= ?")) {
            stmt.setLong(1, userId);
            stmt.setString(2, today + " 00:00:00");
            var rs = stmt.executeQuery();
            return rs.next() ? rs.getInt(1) : 0;
        } catch (Exception e) {
            log.warn("查询自动准备计数失败: userId={}, error={}", userId, e.getMessage());
            return MAX_DAILY_PREPARES; // 查询失败时保守拒绝
        }
    }

    private int countNotesByDocId(Long docId) {
        try (Connection conn = dataSource.getConnection();
             var stmt = conn.prepareStatement(
                 "SELECT COUNT(*) FROM study_notes WHERE doc_id = ?")) {
            stmt.setLong(1, docId);
            var rs = stmt.executeQuery();
            return rs.next() ? rs.getInt(1) : 0;
        } catch (Exception e) {
            return 1; // 查询失败时保守跳过
        }
    }

    private Long createNoteDeck(Long docId, String docName) {
        String title = "「" + (docName != null ? docName : "文档") + "」自动笔记";
        try (Connection conn = dataSource.getConnection();
             var stmt = conn.prepareStatement(
                 "INSERT INTO card_decks (doc_id, title, type, created_at, updated_at) " +
                 "VALUES (?, ?, 'NOTE', NOW(), NOW())",
                 java.sql.Statement.RETURN_GENERATED_KEYS)) {
            stmt.setLong(1, docId);
            stmt.setString(2, title);
            stmt.executeUpdate();
            var keys = stmt.getGeneratedKeys();
            if (keys.next()) return keys.getLong(1);
        } catch (Exception e) {
            log.warn("创建自动笔记 Deck 失败: docId={}, error={}", docId, e.getMessage());
        }
        return null;
    }

    private void insertNote(Long docId, Long deckId, String title, String content,
                            String sourceSummary, String requirements) {
        if (content == null || content.isBlank()) {
            log.warn("自动准备笔记内容为空: docId={}", docId);
            return;
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            log.warn("自动准备笔记内容超长截断: docId={}, originalLen={}", docId, content.length());
            content = content.substring(0, MAX_CONTENT_LENGTH);
        }
        try (Connection conn = dataSource.getConnection();
             var stmt = conn.prepareStatement(
                 "INSERT INTO study_notes (doc_id, deck_id, title, content, source_summary, requirements, " +
                 "created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, NOW(), NOW())")) {
            stmt.setLong(1, docId);
            stmt.setLong(2, deckId);
            stmt.setString(3, title != null ? title : "学习笔记");
            stmt.setString(4, content);
            stmt.setString(5, sourceSummary);
            stmt.setString(6, requirements);
            stmt.executeUpdate();
        } catch (Exception e) {
            log.warn("存储自动准备笔记失败: docId={}, error={}", docId, e.getMessage());
        }
    }

    private void logAutoPrepare(Long userId, Long docId, String type, String status) {
        try (Connection conn = dataSource.getConnection();
             var stmt = conn.prepareStatement(
                 "INSERT INTO auto_prepare_logs (user_id, doc_id, prepare_type, status, created_at) " +
                 "VALUES (?, ?, ?, ?, NOW())")) {
            stmt.setLong(1, userId);
            stmt.setLong(2, docId);
            stmt.setString(3, type);
            stmt.setString(4, status);
            stmt.executeUpdate();
        } catch (Exception e) {
            log.warn("记录自动准备日志失败: userId={}, error={}", userId, e.getMessage());
        }
    }
}
