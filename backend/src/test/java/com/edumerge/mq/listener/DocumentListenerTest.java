package com.edumerge.mq.listener;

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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 消费者 ack 语义测试 —— 这组断言锁住的是「消息在处理完成前不得被 ack」这个
 * 生产事故级别的约定（历史上是 fire-and-forget + auto ack，重启即丢任务）。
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
    @Mock private Channel channel;

    @TempDir
    Path tempDir;

    private DocumentListener listener;
    private Path uploadedFile;
    private DocumentProcessMessage message;

    @BeforeEach
    void setUp() throws IOException {
        listener = new DocumentListener(documentService, extractionService, pipelineService,
                autoPrepareService, embeddingProducer);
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
}
