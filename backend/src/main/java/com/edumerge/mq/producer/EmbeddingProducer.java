package com.edumerge.mq.producer;

import com.edumerge.config.RabbitMQConfig;
import com.edumerge.mq.message.DocumentProcessMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 向量化任务生产者 — 用户上传文件后发送消息到向量化队列
 */
@Slf4j
@Component
public class EmbeddingProducer {

    private final RabbitTemplate rabbitTemplate;

    @Autowired
    public EmbeddingProducer(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    /**
     * 发送文档向量化任务
     *
     * @return true 表示消息已发出, false 表示 RabbitMQ 不可用
     */
    public boolean sendEmbeddingTask(String documentId, String filePath, String fileName, Long userId) {
        DocumentProcessMessage message = new DocumentProcessMessage(documentId, filePath, fileName, userId);

        try {
            rabbitTemplate.convertAndSend(
                    RabbitMQConfig.EMBEDDING_EXCHANGE,
                    RabbitMQConfig.EMBEDDING_ROUTING_KEY,
                    message
            );
            log.info("向量化任务已发送: {}", message);
            return true;
        } catch (Exception e) {
            log.error("发送向量化任务失败 (RabbitMQ 不可用): documentId={}, error={}", documentId, e.getMessage());
            return false;
        }
    }

    /**
     * 把处理失败的任务投递到死信队列，保留原始消息体与失败原因。
     *
     * <p>调用点在消费者内部：业务失败已落库为 documents.status=FAILED，
     * 死信队列只承担「可追溯」职责，不驱动任何自动重试。
     *
     * @return true 表示已进入死信队列
     */
    public boolean sendToDeadLetter(DocumentProcessMessage message, String reason) {
        if (message == null) {
            return false;
        }
        try {
            rabbitTemplate.convertAndSend(RabbitMQConfig.EMBEDDING_DLX,
                    RabbitMQConfig.EMBEDDING_DLQ_ROUTING_KEY, message, m -> {
                        m.getMessageProperties().setHeader("x-failure-reason",
                                reason != null ? truncate(reason, 500) : "unknown");
                        m.getMessageProperties().setHeader("x-failed-at", String.valueOf(System.currentTimeMillis()));
                        return m;
                    });
            log.warn("向量化任务已进入死信队列: documentId={}, reason={}", message.getDocumentId(), reason);
            return true;
        } catch (Exception e) {
            log.error("投递死信队列失败 (消息将随 ack 丢失, 但文档已置 FAILED 可人工重试): documentId={}, error={}",
                    message.getDocumentId(), e.getMessage());
            return false;
        }
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
