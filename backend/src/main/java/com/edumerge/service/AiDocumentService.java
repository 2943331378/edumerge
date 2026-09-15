package com.edumerge.service;

import com.edumerge.ai.AiDocumentGenerator;
import com.edumerge.entity.Document;
import com.edumerge.mapper.DocumentMapper;
import com.edumerge.mq.producer.EmbeddingProducer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

/**
 * AI 学习资料生成服务（P1 内容供给）。
 * 流程：主题 → 大纲（用户可编辑确认）→ 异步分章并行生成 Markdown → 落盘 .md →
 * 复用上传文档的既有处理管线（MQ → chunk → embed → outline），与上传文档完全同权。
 */
@Slf4j
@Service
public class AiDocumentService {

    private final AiDocumentGenerator generator;
    private final DocumentService documentService;
    private final DocumentMapper documentMapper;
    private final SessionService sessionService;
    private final EmbeddingProducer embeddingProducer;
    private final ExecutorService asyncExecutor;
    private final String uploadDir;
    private final org.springframework.data.redis.core.RedisTemplate<String, Object> redisTemplate;
    private final int dailyQuota;

    @Autowired
    public AiDocumentService(AiDocumentGenerator generator,
                             DocumentService documentService,
                             DocumentMapper documentMapper,
                             SessionService sessionService,
                             EmbeddingProducer embeddingProducer,
                             @Qualifier("asyncExecutor") ExecutorService asyncExecutor,
                             @Value("${app.document.upload-dir:./uploads}") String uploadDir,
                             org.springframework.data.redis.core.RedisTemplate<String, Object> redisTemplate,
                             @Value("${app.ai.docgen.daily-quota:10}") int dailyQuota) {
        this.generator = generator;
        this.documentService = documentService;
        this.documentMapper = documentMapper;
        this.sessionService = sessionService;
        this.embeddingProducer = embeddingProducer;
        this.asyncExecutor = asyncExecutor;
        this.uploadDir = uploadDir;
        this.redisTemplate = redisTemplate;
        this.dailyQuota = dailyQuota;
    }

    // ═══════ 每日配额（按用户计，Redis 原子计数，跨实例一致） ═══════

    private String quotaKey(Long userId) {
        return "ai:docgen:quota:" + userId + ":" + java.time.LocalDate.now();
    }

    /** 当前已用次数 */
    public int quotaUsed(Long userId) {
        Object v = redisTemplate.opsForValue().get(quotaKey(userId));
        return v == null ? 0 : Integer.parseInt(v.toString());
    }

    public int quotaLimit() {
        return dailyQuota;
    }

    /** 消耗一次配额；超限抛异常（跨天自动重置，key 带日期且 26h 过期） */
    public void consumeQuota(Long userId) {
        Long used = redisTemplate.opsForValue().increment(quotaKey(userId));
        if (used != null && used == 1L) {
            redisTemplate.expire(quotaKey(userId), java.time.Duration.ofHours(26));
        }
        if (used != null && used > dailyQuota) {
            // 回滚本次占用，避免超额计数
            redisTemplate.opsForValue().decrement(quotaKey(userId));
            throw new IllegalStateException("今日 AI 生成次数已用完（每日 " + dailyQuota
                    + " 次），明天再来或先复习已生成的内容吧");
        }
    }

    /** 主题 → 大纲（同步，单次 LLM 调用，用户确认前可编辑） */
    public Map<String, Object> generateOutline(String topic) {
        AiDocumentGenerator.AiOutline outline = generator.generateOutline(topic);
        List<Map<String, String>> sections = new ArrayList<>();
        for (AiDocumentGenerator.Section s : outline.sections()) {
            Map<String, String> m = new HashMap<>();
            m.put("title", s.title());
            m.put("summary", s.summary() == null ? "" : s.summary());
            sections.add(m);
        }
        Map<String, Object> result = new HashMap<>();
        result.put("title", outline.title());
        result.put("description", outline.description() == null ? "" : outline.description());
        result.put("sections", sections);
        return result;
    }

    /**
     * 创建生成任务：立即落库占位文档（status=AI_GENERATING），异步生成全文后走既有处理管线。
     * 注意：异步线程内不得依赖 SecurityContext，userId 全程显式传递。
     */
    public Map<String, Object> createGenerationTask(Long userId, String topic, String title,
                                                    String description, List<AiDocumentGenerator.Section> sections) {
        AiDocumentGenerator.AiOutline outline = new AiDocumentGenerator.AiOutline(title, description, sections);

        String uuid = UUID.randomUUID().toString().replace("-", "");
        String fileName = sanitizeTitle(title) + ".md";
        Document doc = Document.builder()
                .userId(userId)
                .documentId(uuid)
                .title(title)
                .description(description)
                .fileName(fileName)
                .fileType("md")
                .status("AI_GENERATING")
                .statusMessage("AI 正在生成讲义，约需 1-2 分钟")
                .sourceType("AI_GENERATED")
                .visibility("PRIVATE")
                .build();
        documentService.create(doc); // 事务内自动挂默认空间
        log.info("AI 生成任务已创建: docId={}, userId={}, topic={}", doc.getId(), userId, topic);

        final Long docId = doc.getId();
        CompletableFuture.runAsync(() -> {
            try {
                String markdown = generator.generateFullMarkdown(topic, outline);

                // 用户可能在生成期间取消（文档已删除）→ 中止落盘
                if (documentService.getById(docId) == null) {
                    log.info("AI 生成任务已取消，跳过落盘: docId={}", docId);
                    return;
                }

                Path uploadPath = Path.of(uploadDir).toAbsolutePath().normalize();
                Files.createDirectories(uploadPath);
                Path filePath = uploadPath.resolve(uuid + ".md");
                Files.writeString(filePath, markdown);

                Document upd = new Document();
                upd.setId(docId);
                upd.setFilePath(filePath.toString());
                upd.setFileSize(Files.size(filePath));
                upd.setStatus("UPLOADING");
                documentMapper.updateById(upd);

                sessionService.create(userId, docId, title);
                boolean sent = embeddingProducer.sendEmbeddingTask(uuid, filePath.toString(), fileName, userId);
                if (!sent) {
                    documentService.updateStatus(docId, "FAILED", null, null, "消息队列不可用，请稍后重试");
                    log.error("AI 生成文档 MQ 发送失败: docId={}", docId);
                    return;
                }
                log.info("AI 生成文档已进入处理管线: docId={}, 字数={}", docId, markdown.length());
            } catch (Exception e) {
                log.error("AI 生成文档失败: docId={}", docId, e);
                documentService.updateStatus(docId, "FAILED", null, null, "AI 生成失败: " + e.getMessage());
                // 失败也要在「我的文档」可见（可删除/重试），否则成为数据孤儿
                try {
                    if (documentService.getById(docId) != null) {
                        sessionService.create(userId, docId, title);
                    }
                } catch (Exception ex) {
                    log.debug("失败会话创建跳过（可能已存在）: docId={}", docId);
                }
            }
        }, asyncExecutor);

        Map<String, Object> result = new HashMap<>();
        result.put("docId", docId);
        result.put("documentId", uuid);
        result.put("status", "AI_GENERATING");
        return result;
    }

    /**
     * 取消生成：删除占位文档（仅本人 + 仍在生成中）。
     * 后台任务在落盘前会检查文档是否存在，已取消则中止。
     */
    @Transactional
    public void cancel(Long userId, Long docId) {
        Document doc = documentService.getById(docId);
        if (doc == null) throw new IllegalArgumentException("文档不存在");
        if (!doc.getUserId().equals(userId)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "无权操作此文档");
        }
        if (!"AI_GENERATING".equals(doc.getStatus())) {
            throw new IllegalStateException("该任务已结束，无法取消");
        }
        documentService.delete(docId);
        log.info("AI 生成任务已取消: docId={}, userId={}", docId, userId);
    }

    private String sanitizeTitle(String title) {
        String cleaned = title.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "").trim();
        return cleaned.isEmpty() ? "AI-generated" : cleaned;
    }
}
