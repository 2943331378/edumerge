package com.edumerge.service;

import com.edumerge.entity.Document;
import com.edumerge.mq.producer.EmbeddingProducer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 文档处理超时补偿任务。
 *
 * <p>存在的理由：文档处理是「DB 状态 + MQ 消息 + 外部线程池」三处状态的一致性难题。
 * 即使消费者已经改成同步 ack，仍有两种场景会让文档永久停在 {@code UPLOADING/PROCESSING}：
 * <ol>
 *   <li>消息已 ack 但进程在处理中崩溃（发布、OOM、被 kill）；</li>
 *   <li>MQ 消息因 broker 数据丢失/队列被 purge 而不存在了。</li>
 * </ol>
 * 这两种情况下，数据库里那条记录是唯一的真相 —— 没有兜底扫描它就是一个
 * 「用户永远转圈、系统永远不管」的僵尸任务。
 *
 * <p>处理策略：
 * <ul>
 *   <li>原始文件还在 → 重置状态 + 重投消息（自愈，用户无感）；</li>
 *   <li>原始文件已丢 → 置 FAILED 并写明原因（用户可见、可重新上传）。</li>
 * </ul>
 *
 * <p>超时阈值默认 30 分钟，刻意远大于单文档正常处理耗时（大 PDF + OCR + 大纲生成），
 * 避免把仍在正常处理中的文档误判为僵尸。
 */
@Slf4j
@Service
public class DocumentProcessingRecoveryJob {

    private final DocumentService documentService;
    private final EmbeddingProducer embeddingProducer;

    @Value("${app.document.recovery-timeout-seconds:1800}")
    private long recoveryTimeoutSeconds;

    @Value("${app.document.recovery-batch-size:50}")
    private int batchSize;

    public DocumentProcessingRecoveryJob(DocumentService documentService,
                                         EmbeddingProducer embeddingProducer) {
        this.documentService = documentService;
        this.embeddingProducer = embeddingProducer;
    }

    /** 每 5 分钟扫描一次中间态文档（多实例部署下幂等：状态更新是覆盖写） */
    @Scheduled(fixedDelayString = "${app.document.recovery-interval-ms:300000}", initialDelay = 60_000)
    public void recoverStuckDocuments() {
        LocalDateTime cutoff = LocalDateTime.now().minusSeconds(recoveryTimeoutSeconds);
        List<Document> stuck;
        try {
            stuck = documentService.listStuckProcessing(cutoff, batchSize);
        } catch (Exception e) {
            log.error("[文档恢复] 扫描中间态文档失败: {}", e.getMessage());
            return;
        }
        if (stuck.isEmpty()) {
            return;
        }
        log.warn("[文档恢复] 发现 {} 个超期未推进的文档（阈值 {}s），开始补偿", stuck.size(), recoveryTimeoutSeconds);

        for (Document doc : stuck) {
            try {
                recoverOne(doc);
            } catch (Exception e) {
                log.error("[文档恢复] 补偿失败: docId={}, error={}", doc.getId(), e.getMessage(), e);
            }
        }
    }

    private void recoverOne(Document doc) {
        String filePath = doc.getFilePath();
        boolean fileUsable = filePath != null
                && !filePath.isBlank()
                && Files.exists(Path.of(filePath));

        if (!fileUsable) {
            documentService.updateStatus(doc.getId(), "FAILED", null, null,
                    "处理超时且原始文件已丢失，请重新上传");
            log.warn("[文档恢复] 原始文件缺失, 置 FAILED: docId={}, filePath={}", doc.getId(), filePath);
            return;
        }

        // 重置为 UPLOADING 后再投消息：即使重投也失败，下一轮扫描还能捞到它
        documentService.updateStatus(doc.getId(), "UPLOADING", null, null, "处理超时，已自动重新排队");
        boolean sent = embeddingProducer.sendEmbeddingTask(
                doc.getDocumentId(), filePath, doc.getFileName(), doc.getUserId());
        if (sent) {
            log.info("[文档恢复] 已重新排队: docId={}, fileName={}", doc.getId(), doc.getFileName());
        } else {
            documentService.updateStatus(doc.getId(), "FAILED", null, null,
                    "处理超时且任务队列不可用，请稍后手动重试");
            log.error("[文档恢复] 重投消息失败, 置 FAILED: docId={}", doc.getId());
        }
    }
}
