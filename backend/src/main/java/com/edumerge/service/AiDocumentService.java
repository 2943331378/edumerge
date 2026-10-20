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
    private final com.edumerge.quota.QuotaService quotaService;

    @Autowired
    public AiDocumentService(AiDocumentGenerator generator,
                             DocumentService documentService,
                             DocumentMapper documentMapper,
                             SessionService sessionService,
                             EmbeddingProducer embeddingProducer,
                             @Qualifier("asyncExecutor") ExecutorService asyncExecutor,
                             @Value("${app.document.upload-dir:./uploads}") String uploadDir,
                             com.edumerge.quota.QuotaService quotaService) {
        this.generator = generator;
        this.documentService = documentService;
        this.documentMapper = documentMapper;
        this.sessionService = sessionService;
        this.embeddingProducer = embeddingProducer;
        this.asyncExecutor = asyncExecutor;
        this.uploadDir = uploadDir;
        this.quotaService = quotaService;
    }

    // ═══════ 每日配额已迁出本类 ═══════
    // v1 在此按「资料生成次数」单独计数，与 RateLimitFilter 的 ai:daily 叠加，
    // 用户点一次生成会扣两个额度；且超限回滚是「读-改-写」两步，并发下会反向少扣。
    // 现统一由 com.edumerge.quota.QuotaService 按 DOC_GEN 权重原子扣减。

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
        try {
            documentService.create(doc); // 事务内自动挂默认空间
        } catch (com.edumerge.quota.QuotaExceededException e) {
            // 容量墙在扣费之后才可能被触发（配额在过滤器里扣）：用户什么都没生成，
            // 必须把 DOC_GEN 的预扣退回去，否则容量上限变成"扣费陷阱"。
            if (com.edumerge.quota.QuotaExceededException.REASON_DOC_LIMIT
                    .equals(e.getDetail().get("reason"))) {
                quotaService.refund(userId, com.edumerge.quota.QuotaKind.DOC_GEN,
                        quotaService.weightOf(com.edumerge.quota.QuotaKind.DOC_GEN),
                        java.time.LocalDate.now());
            }
            throw e;
        }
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
