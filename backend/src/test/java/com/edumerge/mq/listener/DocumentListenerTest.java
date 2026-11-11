package com.edumerge.mq.listener;

import com.edumerge.common.exception.NonRetryableProcessingException;
import com.edumerge.entity.Document;
import com.edumerge.mq.message.DocumentProcessMessage;
import com.edumerge.mq.producer.EmbeddingProducer;
import com.edumerge.service.AutoPrepareService;
import com.edumerge.service.DocumentExtractionService;
import com.edumerge.service.DocumentService;
import com.edumerge.service.EmbeddingPipelineService;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 消费者 ack 语义测试 —— 这组断言锁住的是「消息在处理完成前不得被 ack」这个
 * 生产事故级别的约定（历史上是 fire-and-forget + auto ack，重启即丢任务）。
 *
 * <p>另外锁住两条 2026-11-11 事故后的加固：
 * 投递次数上限（防止崩溃—重投互相放大）与永久性错误不重试。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DocumentListenerTest {

    private static final long DELIVERY_TAG = 7L;

    @Mock private DocumentService documentService;
    @Mock private DocumentExtractionService extractionService;
    @Mock private EmbeddingPipelineService pipelineService;
    @Mock private AutoPrepareService autoPrepareService;
    @Mock private EmbeddingProducer embeddingProducer;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private Channel channel;

    @TempDir
    Path tempDir;

    private DocumentListener listener;
    private Path uploadedFile;
    private DocumentProcessMessage message;

    @BeforeEach
    void setUp() throws IOException {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString())).thenReturn(1L);
        listener = new DocumentListener(documentService, extractionService, pipelineService,
                autoPrepareService, embeddingProducer, redisTemplate);
        uploadedFile = tempDir.resolve("note.pdf");
        Files.writeString(uploadedFile, "%PDF-1.4 fake");
        message = new DocumentProcessMessage("uuid-123", uploadedFile.toString(), "note.pdf", 1L);
    }

    private Document doc(String status) {
        return Document.builder()
                .id(42L)
                .userId(1L)
                .documentId("uuid-123")
                .fileName("note.pdf")
                .filePath(uploadedFile.toString())
                .status(status)
                .build();
    }

    @Test
    void handleEmbeddingTask_acksOnlyAfterPipelineCompletes() throws Exception {
        when(documentService.getByFilePath(anyString())).thenReturn(doc("PROCESSING"));
        when(extractionService.extract(any(), anyString(), anyLong()))
                .thenReturn(new DocumentTextExtractor.ExtractionResult("正文内容", 1));
        when(pipelineService.processAndEmbed(any(), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(CompletableFuture.completedFuture(12));

        listener.handleEmbeddingTask(message, channel, DELIVERY_TAG);

        // 处理链路被同步等待：pipeline 完成 + 状态落 COMPLETED 之后才 ack
        verify(pipelineService).processAndEmbed(any(), eq("uuid-123"), eq("正文内容"),
                eq(uploadedFile.toString()), eq(1));
        verify(documentService).updateStatus(42L, "COMPLETED", 12, 12, null);
        verify(channel).basicAck(DELIVERY_TAG, false);
        verify(embeddingProducer, never()).sendToDeadLetter(any(), anyString());
        // 处理成功清零投递计数，避免影响用户下一次主动重试
        verify(redisTemplate).delete("doc:process:attempts:uuid-123");
    }

    @Test
    void handleEmbeddingTask_stillAcksAndDeadLettersWhenPipelineFails() throws Exception {
        when(documentService.getByFilePath(anyString())).thenReturn(doc("PROCESSING"));
        when(extractionService.extract(any(), anyString(), anyLong()))
                .thenReturn(new DocumentTextExtractor.ExtractionResult("正文内容", 1));
        CompletableFuture<Integer> failed = new CompletableFuture<>();
        failed.completeExceptionally(new IllegalStateException("embedding API 429"));
        when(pipelineService.processAndEmbed(any(), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(failed);

        listener.handleEmbeddingTask(message, channel, DELIVERY_TAG);

        // 失败也要 ack（否则毒消息无限重投），但必须留档到死信 + 落 FAILED
        verify(documentService).updateStatus(eq(42L), eq("FAILED"), isNull(), isNull(),
                contains("embedding API 429"));
        verify(embeddingProducer).sendToDeadLetter(eq(message), anyString());
        verify(channel).basicAck(DELIVERY_TAG, false);
    }

    @Test
    void handleEmbeddingTask_skipsAndAcksWhenFileAlreadyDeleted() throws Exception {
        Path missing = tempDir.resolve("gone.pdf");
        DocumentProcessMessage stale = new DocumentProcessMessage("uuid-999", missing.toString(), "gone.pdf", 1L);

        listener.handleEmbeddingTask(stale, channel, DELIVERY_TAG);

        verifyNoInteractions(pipelineService, extractionService, embeddingProducer);
        verify(channel).basicAck(DELIVERY_TAG, false);
    }

    @Test
    void handleEmbeddingTask_skipsAndAcksWhenDocumentAlreadyCompleted() throws Exception {
        when(documentService.getByFilePath(anyString())).thenReturn(doc("COMPLETED"));

        listener.handleEmbeddingTask(message, channel, DELIVERY_TAG);

        verifyNoInteractions(pipelineService, embeddingProducer);
        verify(channel).basicAck(DELIVERY_TAG, false);
    }

    @Test
    void handleEmbeddingTask_survivesAckFailure() throws Exception {
        when(documentService.getByFilePath(anyString())).thenReturn(doc("COMPLETED"));
        doThrow(new IOException("channel closed")).when(channel).basicAck(anyLong(), anyBoolean());

        // ack 失败不应把异常抛回容器（否则容器会重复 re-queue 并放大日志噪音）
        listener.handleEmbeddingTask(message, channel, DELIVERY_TAG);

        verify(channel).basicAck(DELIVERY_TAG, false);
    }

    @Test
    void handleEmbeddingTask_doesNotRetryPermanentVisionFailure() throws Exception {
        when(documentService.getByFilePath(anyString())).thenReturn(doc("PROCESSING"));
        when(extractionService.extract(any(), anyString(), anyLong()))
                .thenThrow(new NonRetryableProcessingException(
                        "视觉模型不可用（未开通或无访问权限）: Model not exist."));

        listener.handleEmbeddingTask(message, channel, DELIVERY_TAG);

        // 永久性错误：落明确原因 + 死信留档 + ack 结束，绝不进入 pipeline 重活
        // process() 已写过一次 FAILED，listener 再写一次确保「不可重试」的明确原因落库
        verify(documentService, atLeastOnce()).updateStatus(eq(42L), eq("FAILED"), isNull(), isNull(),
                contains("视觉模型不可用"));
        verify(embeddingProducer).sendToDeadLetter(eq(message), contains("视觉模型不可用"));
        verifyNoInteractions(pipelineService);
        verify(channel).basicAck(DELIVERY_TAG, false);
    }

    @Test
    void handleEmbeddingTask_givesUpAfterDeliveryAttemptLimit() throws Exception {
        // 第 4 次投递（上限 3）：说明前几次进程都是带着未 ack 的消息挂掉的
        when(valueOperations.increment(anyString())).thenReturn(
                (long) DocumentListener.MAX_DELIVERY_ATTEMPTS + 1);
        when(documentService.getByFilePath(anyString())).thenReturn(doc("PROCESSING"));

        listener.handleEmbeddingTask(message, channel, DELIVERY_TAG);

        // 不再做任何重活，落 FAILED + 死信 + ack，终止崩溃—重投循环
        verifyNoInteractions(extractionService, pipelineService);
        verify(documentService).updateStatus(eq(42L), eq("FAILED"), isNull(), isNull(),
                contains("停止自动重试"));
        verify(embeddingProducer).sendToDeadLetter(eq(message), contains("停止自动重试"));
        verify(channel).basicAck(DELIVERY_TAG, false);
    }

    @Test
    void handleEmbeddingTask_stillProcessesWhenRedisCounterUnavailable() throws Exception {
        when(valueOperations.increment(anyString())).thenThrow(new IllegalStateException("redis down"));
        when(documentService.getByFilePath(anyString())).thenReturn(doc("PROCESSING"));
        when(extractionService.extract(any(), anyString(), anyLong()))
                .thenReturn(new DocumentTextExtractor.ExtractionResult("正文内容", 1));
        when(pipelineService.processAndEmbed(any(), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(CompletableFuture.completedFuture(3));

        listener.handleEmbeddingTask(message, channel, DELIVERY_TAG);

        // 计数只是护栏：Redis 故障不得阻断正常处理
        verify(pipelineService).processAndEmbed(any(), anyString(), eq("正文内容"), anyString(), anyInt());
        verify(documentService).updateStatus(42L, "COMPLETED", 3, 3, null);
    }
}
