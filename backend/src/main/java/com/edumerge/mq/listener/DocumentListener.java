package com.edumerge.mq.listener;

import com.edumerge.common.exception.NonRetryableProcessingException;
import com.edumerge.config.RabbitMQConfig;
import com.edumerge.entity.Document;
import com.edumerge.mq.message.DocumentProcessMessage;
import com.edumerge.mq.producer.EmbeddingProducer;
import com.edumerge.service.AutoPrepareService;
import com.edumerge.service.DocumentExtractionService;
import com.edumerge.service.DocumentService;
import com.edumerge.service.EmbeddingPipelineService;
import com.rabbitmq.client.Channel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * 文档向量化消费者 — 监听向量化队列，协调提取、切块、向量化全流程。
 *
 * <p><b>消费语义（重要）</b>：本方法<b>同步阻塞</b>到文档处理链路真正结束才返回，
 * 然后显式 ack。历史实现在这里 fire-and-forget（把活丢给线程池就 return），
 * 配合 {@code acknowledge-mode: auto} 的后果是「消息在处理完成前就被 ack」——
 * 进程重启/发布/OOM 时任务直接消失，文档永久卡在 PROCESSING 且无任何自愈路径。
 *
 * <p>对应的三层兜底：
 * <ol>
 *   <li>同步 join → ack 语义正确，未 ack 的消息在连接断开后由 broker 重投；</li>
 *   <li>重投会重复处理，因此 {@link EmbeddingPipelineService} 在写入前清理旧切片/旧向量（幂等）；</li>
 *   <li>业务失败落库为 FAILED 并投递死信队列；进程级崩溃由
 *       {@code DocumentProcessingRecoveryJob} 定期扫描超期 PROCESSING 兜底。</li>
 * </ol>
 *
 * <p><b>投递次数上限</b>：进程带着未 ack 的消息退出时，broker 只会重投（并置 redelivered），
 * 不会累加 {@code x-death}，所以「崩溃 → 重投 → 再崩溃」可以无限循环。这里用 Redis 计数
 * 兜住上限（见 {@link #MAX_DELIVERY_ATTEMPTS}）。
 */
@Slf4j
@Component
public class DocumentListener {

    /**
     * 同一文档消息允许的投递次数上限。
     *
     * <p>2026-11-11 事故：视觉模型未开通时 OCR 逐页必然 404，进程又被容器内存限额 OOM 杀掉，
     * 未 ack 的消息被 broker 重投了 10 轮，每轮都重做 86 页 OCR —— 单次失败被放大成
     * 14 分钟的重启风暴。超过上限后停止自动重试，落 FAILED + 死信，交给人工/页面重试。
     */
    static final int MAX_DELIVERY_ATTEMPTS = 3;

    private static final String ATTEMPT_KEY_PREFIX = "doc:process:attempts:";
    private static final Duration ATTEMPT_TTL = Duration.ofHours(2);

    private final DocumentService documentService;
    private final DocumentExtractionService extractionService;
    private final EmbeddingPipelineService pipelineService;
    private final AutoPrepareService autoPrepareService;
    private final EmbeddingProducer embeddingProducer;
    private final StringRedisTemplate redisTemplate;

    public DocumentListener(DocumentService documentService,
                            DocumentExtractionService extractionService,
                            EmbeddingPipelineService pipelineService,
                            AutoPrepareService autoPrepareService,
                            EmbeddingProducer embeddingProducer,
                            StringRedisTemplate redisTemplate) {
        this.documentService = documentService;
        this.extractionService = extractionService;
        this.pipelineService = pipelineService;
        this.autoPrepareService = autoPrepareService;
        this.embeddingProducer = embeddingProducer;
        this.redisTemplate = redisTemplate;
    }

    @RabbitListener(queues = RabbitMQConfig.EMBEDDING_QUEUE)
    public void handleEmbeddingTask(DocumentProcessMessage message,
                                    Channel channel,
                                    @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) {
        String documentId = message.getDocumentId();
        String filePath = message.getFilePath();
        int attempts = recordDeliveryAttempt(documentId);
        log.info("收到向量化任务: documentId={}, filePath={}, attempts={}", documentId, filePath, attempts);

        try {
            if (attempts > MAX_DELIVERY_ATTEMPTS) {
                String reason = "消息已投递 " + attempts + " 次仍未完成（进程中断或反复失败），停止自动重试";
                log.error("放弃处理: documentId={}, attempts={}", documentId, attempts);
                updateDocStatus(filePath, "FAILED", null, null, reason);
                embeddingProducer.sendToDeadLetter(message, reason);
                clearDeliveryAttempts(documentId);
                return;
            }
            process(message);
            clearDeliveryAttempts(documentId);
        } catch (NonRetryableProcessingException e) {
            // 永久性错误（模型未开通/无权限/文件不可解析）：重试不会成功，落明确原因后结束
            String reason = e.getMessage();
            log.error("文档处理遇到永久性错误, 不重试: documentId={}, reason={}", documentId, reason);
            updateDocStatus(filePath, "FAILED", null, null, reason);
            embeddingProducer.sendToDeadLetter(message, reason);
            clearDeliveryAttempts(documentId);
        } catch (Exception e) {
            // 走到这里说明 process 内部已尽力把失败写进 documents.status=FAILED，
            // 消息不再重投（避免毒消息无限循环），改为留档到死信队列供人工排查。
            log.error("向量化任务处理失败, 已转入死信队列: documentId={}, error={}", documentId, e.getMessage(), e);
            embeddingProducer.sendToDeadLetter(message, e.getMessage());
            clearDeliveryAttempts(documentId);
        } finally {
            ack(channel, deliveryTag, documentId);
        }
    }

    /** 同步执行完整处理链路；任何失败都以异常抛出，由调用方决定 ack 语义 */
    private void process(DocumentProcessMessage message) {
        String documentId = message.getDocumentId();
        String filePath = message.getFilePath();
        Path documentPath = Path.of(filePath);

        // 幂等检查 1: 文件已删除（用户在上传后立刻删除文档）
        if (!Files.exists(documentPath)) {
            log.info("文件已删除, 跳过: {}", filePath);
            return;
        }

        // 幂等检查 2: 文档已完成（消息重投/重复投递）
        Document existing = documentService.getByFilePath(filePath);
        if (existing != null && "COMPLETED".equals(existing.getStatus())) {
            log.info("文档已完成向量化, 跳过: id={}", existing.getId());
            return;
        }

        long pipelineStart = System.currentTimeMillis();
        updateDocStatus(filePath, "PROCESSING", null, null, null);

        // 1. 提取文本 + 学科分类
        Document docForExtract = documentService.getByFilePath(filePath);
        Long dbDocId = docForExtract != null ? docForExtract.getId() : null;
        DocumentTextExtractor.ExtractionResult result;
        try {
            result = extractionService.extract(documentPath, documentId, dbDocId);
        } catch (NonRetryableProcessingException e) {
            // 永久性错误不包装成 IllegalStateException，保留类型供上层区分「重试无意义」
            updateDocStatus(filePath, "FAILED", null, null, e.getMessage());
            throw e;
        } catch (Exception e) {
            updateDocStatus(filePath, "FAILED", null, null, e.getMessage());
            throw new IllegalStateException("文档解析失败: " + e.getMessage(), e);
        }

        if (result.text().isBlank()) {
            String msg = "无法提取文本(可能为加密、图片型文档或不支持的文件格式)";
            log.warn("文档文本为空: documentId={}", documentId);
            updateDocStatus(filePath, "FAILED", null, null, msg);
            throw new IllegalStateException(msg);
        }

        // 2. 切块 + 向量化 + 存储 + 大纲生成（全部完成后 future 才完成）
        Document doc = documentService.getByFilePath(filePath);
        if (doc == null) {
            String msg = "文档记录不存在";
            updateDocStatus(filePath, "FAILED", null, null, msg);
            throw new IllegalStateException(msg);
        }

        int chunkCount;
        try {
            // join(): 必须等链路真正跑完，否则 ack 早于处理完成，消息可靠性形同虚设
            chunkCount = pipelineService
                    .processAndEmbed(doc, documentId, result.text(), filePath, result.pageCount())
                    .join();
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            updateDocStatus(filePath, "FAILED", null, null, cause.getMessage());
            throw new IllegalStateException("向量化流程失败: " + cause.getMessage(), cause);
        }

        // 3. 更新文档状态（向量化 + 大纲生成均已就绪）
        updateDocStatus(filePath, "COMPLETED", chunkCount, chunkCount, null);
        log.info("文档处理全流程完成: documentId={}, 总块数={}, 总耗时={}ms",
                documentId, chunkCount, System.currentTimeMillis() - pipelineStart);

        // 4. 自动预生成学习材料（失败不影响文档状态）
        if (message.getUserId() != null) {
            Document completedDoc = documentService.getByFilePath(filePath);
            if (completedDoc != null) {
                try {
                    autoPrepareService.tryAutoPrepare(completedDoc.getId(), message.getUserId());
                } catch (Exception e) {
                    log.warn("自动准备调用异常(非阻塞): docId={}, error={}",
                            completedDoc.getId(), e.getMessage());
                }
            }
        }
    }

    /**
     * 记录本消息的第几次投递。
     *
     * <p>Redis 不可用时返回 1（不阻断处理）——计数只是防放大护栏，不是正确性依赖。
     */
    private int recordDeliveryAttempt(String documentId) {
        try {
            String key = ATTEMPT_KEY_PREFIX + documentId;
            Long count = redisTemplate.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redisTemplate.expire(key, ATTEMPT_TTL);
            }
            return count == null ? 1 : count.intValue();
        } catch (Exception e) {
            log.warn("投递计数不可用(不阻断处理): documentId={}, error={}", documentId, e.getMessage());
            return 1;
        }
    }

    /** 处理有结论（成功或已落库失败）后清零，避免影响用户下一次主动重试 */
    private void clearDeliveryAttempts(String documentId) {
        try {
            redisTemplate.delete(ATTEMPT_KEY_PREFIX + documentId);
        } catch (Exception e) {
            log.warn("清理投递计数失败: documentId={}, error={}", documentId, e.getMessage());
        }
    }

    /** ack 失败只记日志：连接已断时 broker 会重投，幂等逻辑会兜住重复处理 */
    private void ack(Channel channel, long deliveryTag, String documentId) {
        try {
            channel.basicAck(deliveryTag, false);
        } catch (Exception e) {
            log.warn("消息 ack 失败(连接可能已断, broker 将重投): documentId={}, error={}",
                    documentId, e.getMessage());
        }
    }

    private void updateDocStatus(String filePath, String status, Integer chunkCount, Integer vectorCount, String statusMessage) {
        try {
            Document doc = documentService.getByFilePath(filePath);
            if (doc == null) {
                log.warn("未找到文档记录: filePath={}", filePath);
                return;
            }
            documentService.updateStatus(doc.getId(), status, chunkCount, vectorCount, statusMessage);
        } catch (Exception e) {
            log.error("更新文档状态失败: filePath={}, error={}", filePath, e.getMessage());
        }
    }
}
