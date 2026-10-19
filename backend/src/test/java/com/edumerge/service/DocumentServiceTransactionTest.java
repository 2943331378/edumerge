package com.edumerge.service;

import com.edumerge.ai.AiOutlineGenerator;
import com.edumerge.entity.Document;
import com.edumerge.entity.Session;
import com.edumerge.mapper.*;
import com.edumerge.mq.producer.EmbeddingProducer;
import com.edumerge.security.AuthUser;
import com.edumerge.store.MilvusEmbeddingStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 文档写入/删除的事务边界测试。
 *
 * <p>锁住两条约定：
 * <ol>
 *   <li>删除文档时 Milvus 向量与磁盘文件只在<b>事务提交后</b>才动（否则回滚会丢外部数据）；</li>
 *   <li>上传时文件落盘在事务外，写库失败必须补删文件（不留孤儿文件）。</li>
 * </ol>
 */
class DocumentServiceTransactionTest {

    /** 最小可用的内存事务管理器：只驱动 TransactionSynchronization 生命周期，不碰真实资源 */
    static class StubTransactionManager extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }

    @TempDir
    Path uploadDir;

    private DocumentMapper documentMapper;
    private DocumentChunkMapper documentChunkMapper;
    private SessionMapper sessionMapper;
    private MilvusEmbeddingStore milvusEmbeddingStore;
    private DocumentOutlineService outlineService;
    private SessionService sessionService;
    private EmbeddingProducer embeddingProducer;
    private SubjectService subjectService;
    private TransactionTemplate transactionTemplate;
    private DocumentService documentService;

    @BeforeEach
    void setUp() {
        documentMapper = mock(DocumentMapper.class);
        documentChunkMapper = mock(DocumentChunkMapper.class);
        sessionMapper = mock(SessionMapper.class);
        milvusEmbeddingStore = mock(MilvusEmbeddingStore.class);
        outlineService = mock(DocumentOutlineService.class);
        sessionService = mock(SessionService.class);
        embeddingProducer = mock(EmbeddingProducer.class);
        subjectService = mock(SubjectService.class);
        transactionTemplate = new TransactionTemplate(new StubTransactionManager());

        when(embeddingProducer.sendEmbeddingTask(anyString(), anyString(), anyString(), anyLong()))
                .thenReturn(true);
        when(sessionService.create(anyLong(), any(), anyString()))
                .thenReturn(Session.builder().id(11L).build());

        documentService = new DocumentService(
                documentMapper, documentChunkMapper, sessionMapper, milvusEmbeddingStore,
                outlineService, sessionService, embeddingProducer, mock(AiOutlineGenerator.class),
                new ObjectMapper(), uploadDir.toString(),
                mock(FlashcardMapper.class), mock(FlashcardReviewLogMapper.class),
                mock(QuizMapper.class), mock(QuizAttemptMapper.class),
                mock(StudyNoteMapper.class), mock(MindMapMapper.class),
                mock(FlowNoteMapper.class), mock(CardDeckMapper.class),
                mock(ConversationMapper.class), mock(ChatHistoryMapper.class),
                subjectService, transactionTemplate);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new AuthUser(1L, "testuser", "USER"), null,
                        List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void delete_touchesMilvusAndDiskOnlyAfterCommit() throws Exception {
        Path file = uploadDir.resolve("doc.pdf");
        Files.writeString(file, "content");
        Document doc = Document.builder()
                .id(42L).userId(1L).documentId("uuid-42").filePath(file.toString())
                .fileName("doc.pdf").build();
        when(documentMapper.selectById(42L)).thenReturn(doc);

        // 在事务内调用 delete：此时同步器已被注册，但回调尚未执行
        transactionTemplate.executeWithoutResult(status -> {
            documentService.delete(42L);
            verify(milvusEmbeddingStore, never()).deleteByDocumentId(anyString());
            assertTrue(Files.exists(file), "事务提交前不得删除磁盘文件");
        });

        // 提交之后才执行外部副作用
        verify(milvusEmbeddingStore).deleteByDocumentId("uuid-42");
        assertFalse(Files.exists(file), "提交后应删除磁盘文件");
        verify(documentMapper).deleteById(42L);
    }

    @Test
    void upload_writesFileBeforePersistingAndSendsMqAfterCommit() throws Exception {
        when(documentMapper.insert(any(Document.class))).thenAnswer(inv -> {
            ((Document) inv.getArgument(0)).setId(99L);
            return 1;
        });

        Map<String, Object> result = documentService.upload(
                "讲义.pdf", 12L, new ByteArrayInputStream("%PDF-1.4 x".getBytes(StandardCharsets.UTF_8)));

        assertEquals(11L, result.get("sessionId"));
        assertEquals("processing", result.get("status"));

        // 文件已落盘（事务外），文档与会话已入库，MQ 已发送
        try (Stream<Path> files = Files.list(uploadDir)) {
            assertEquals(1, files.count(), "应有且仅有一个上传文件");
        }
        verify(documentMapper).insert(any(Document.class));
        verify(embeddingProducer).sendEmbeddingTask(anyString(), anyString(), eq("讲义.pdf"), eq(1L));
    }

    @Test
    void upload_deletesFileWhenPersistFails() throws Exception {
        when(documentMapper.insert(any(Document.class)))
                .thenThrow(new IllegalStateException("db down"));

        assertThrows(IllegalStateException.class, () -> documentService.upload(
                "讲义.pdf", 12L, new ByteArrayInputStream("%PDF-1.4 x".getBytes(StandardCharsets.UTF_8))));

        try (Stream<Path> files = Files.list(uploadDir)) {
            assertEquals(0, files.count(), "写库失败时刚落的文件必须被补删，不能留孤儿文件");
        }
        verify(embeddingProducer, never()).sendEmbeddingTask(anyString(), anyString(), anyString(), any());
    }
}
