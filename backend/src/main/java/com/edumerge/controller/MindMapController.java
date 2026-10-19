package com.edumerge.controller;

import com.edumerge.common.util.ErrorMessages;
import com.edumerge.ai.AiMindMapGenerator;
import com.edumerge.common.result.Result;
import com.edumerge.entity.CardDeck;
import com.edumerge.entity.Document;
import com.edumerge.entity.MindMap;
import com.edumerge.service.CardDeckService;
import com.edumerge.service.DocumentService;
import com.edumerge.service.MindMapService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import com.edumerge.web.sse.SseStream;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

/**
 * 思维导图接口 — 业务逻辑委托给 MindMapService
 */
@Slf4j
@RestController
@RequestMapping("/mindmap")
public class MindMapController {

    private final MindMapService mindMapService;
    private final DocumentService documentService;
    private final AiMindMapGenerator aiMindMapGenerator;
    private final CardDeckService cardDeckService;
    private final ExecutorService asyncExecutor;
    private final com.edumerge.service.SubjectService subjectService;

    @Autowired
    public MindMapController(MindMapService mindMapService, DocumentService documentService,
                              AiMindMapGenerator aiMindMapGenerator, CardDeckService cardDeckService,
                              com.edumerge.service.SubjectService subjectService,
                              @Qualifier("asyncExecutor") ExecutorService asyncExecutor) {
        this.mindMapService = mindMapService;
        this.documentService = documentService;
        this.aiMindMapGenerator = aiMindMapGenerator;
        this.cardDeckService = cardDeckService;
        this.subjectService = subjectService;
        this.asyncExecutor = asyncExecutor;
    }

    @GetMapping("/list")
    public Result<List<Map<String, Object>>> listMindMaps(@RequestParam(required = false) Long docId,
                                                          @RequestParam(required = false) Long subjectId) {
        if (subjectId != null) {
            subjectService.verifyOwnership(subjectId);
            return Result.success(mindMapService.listMindMapsBySubject(subjectId));
        }
        if (docId == null) throw new IllegalArgumentException("docId/subjectId 至少提供一个");
        documentService.verifyOwnership(docId);
        return Result.success(mindMapService.listMindMaps(docId));
    }

    @GetMapping("/detail")
    public Result<Map<String, Object>> getMindMapDetail(@RequestParam Long deckId) {
        mindMapService.verifyOwnershipByDeckId(deckId);
        return Result.success(mindMapService.getMindMapDetail(deckId));
    }

    @PostMapping("/generate")
    public Result<Map<String, Object>> generateMindMap(@RequestParam Long docId,
                                                       @RequestParam(required = false) String sectionContext,
                                                       @RequestParam(required = false) Integer startChunk,
                                                       @RequestParam(required = false) Integer endChunk,
                                                       @RequestParam(required = false) String studyMode,
                                                       @RequestParam(required = false) String examTrack) {
        documentService.verifyOwnership(docId);
        return Result.success(mindMapService.generate(docId, sectionContext, startChunk, endChunk, studyMode, examTrack));
    }

    /** 流式生成思维导图 — SSE 逐 token 推送 + 进度估算 */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam(required = false) Long docId,
                              @RequestParam(required = false) Long subjectId,
                              @RequestParam(required = false) String sectionContext,
                              @RequestParam(required = false) Integer startChunk,
                              @RequestParam(required = false) Integer endChunk,
                              @RequestParam(required = false) String studyMode,
                              @RequestParam(required = false) String examTrack,
                              HttpServletResponse response) {
        // 学科模式：检索与落库都按学科空间（跨文档统一图谱）
        if (subjectId != null) {
            subjectService.verifyOwnership(subjectId);
            List<String> subjectUuids = subjectService.listDocumentUuids(subjectId);
            if (subjectUuids.isEmpty()) {
                SseEmitter err = new SseEmitter();
                err.completeWithError(new IllegalStateException("该学科下暂无可用文档"));
                return err;
            }
            SseStream subjectStream = SseStream.open(300_000L, response);
            SecurityContext subjectSc = SecurityContextHolder.getContext();
            final int[] subjectTokenCount = {0};
            CompletableFuture.runAsync(() -> {
                SecurityContextHolder.setContext(subjectSc);
                StringBuilder tokenBuffer = new StringBuilder();
                final long[] lastFlush = {System.currentTimeMillis()};
                try {
                    AiMindMapGenerator.MindMapResult result = aiMindMapGenerator.generateStreamForSubject(
                            subjectUuids, studyMode, examTrack,
                            token -> {
                                if (subjectStream.isCancelled()) return;
                                tokenBuffer.append(token);
                                subjectTokenCount[0]++;
                                long now = System.currentTimeMillis();
                                if (now - lastFlush[0] >= 50) {
                                    int progress = Math.min(95, subjectTokenCount[0] * 100 / 1200);
                                    subjectStream.send(Map.of("token", tokenBuffer.toString(), "progress", progress));
                                    tokenBuffer.setLength(0);
                                    lastFlush[0] = now;
                                }
                            });
                    if (!subjectStream.isCancelled() && !tokenBuffer.isEmpty()) {
                        subjectStream.send(Map.of("token", tokenBuffer.toString(), "progress", 95));
                    }
                    if (subjectStream.isCancelled()) { subjectStream.done(); return; }
                    if (result.isSuccess()) {
                        CardDeck deck = cardDeckService.createForSubject(subjectId, "MIND_MAP", result.getTitle());
                        MindMap saved = mindMapService.createForSubject(subjectId, deck.getId(), result.getContent(), result.getNodeData());
                        Map<String, Object> meta = new LinkedHashMap<>();
                        meta.put("deckId", deck.getId());
                        meta.put("subjectId", subjectId);
                        meta.put("title", result.getTitle());
                        meta.put("content", result.getContent());
                        if (result.getNodeData() != null) meta.put("nodeData", result.getNodeData());
                        meta.put("createdAt", saved.getCreatedAt() != null ? saved.getCreatedAt().toString() : null);
                        subjectStream.send(Map.of("done", meta, "progress", 100));
                    } else {
                        subjectStream.send(Map.of("error", "思维导图生成失败: 未从学科资料中提取到足够内容"));
                    }
                    subjectStream.done();
                } catch (Exception e) {
                    log.error("学科流式思维导图异常: {}", e.getMessage(), e);
                    if (!subjectStream.isCancelled()) subjectStream.send(Map.of("error", ErrorMessages.internal()));
                    subjectStream.done();
                }
            }, asyncExecutor).whenComplete((v, ex) -> {
                if (ex != null) log.error("学科思维导图异步任务异常", ex);
                subjectStream.done();
            });
            return subjectStream.emitter();
        }

        if (docId == null) {
            SseEmitter err = new SseEmitter();
            err.completeWithError(new IllegalArgumentException("docId/subjectId 至少提供一个"));
            return err;
        }
        documentService.verifyOwnership(docId);
        Document doc = documentService.getById(docId);
        if (doc == null || doc.getDocumentId() == null || doc.getDocumentId().isBlank()) {
            SseEmitter err = new SseEmitter();
            err.completeWithError(new IllegalArgumentException("文档不存在或未完成向量化"));
            return err;
        }

        SseStream stream = SseStream.open(300_000L, response);

        final String docUuid = doc.getDocumentId();
        // P2: 进度估算 — 思维导图预估 1200 tokens
        final int estimatedTokens = 1200;
        final int[] tokenCount = {0};

        // 捕获主线程 SecurityContext，传递给异步线程
        SecurityContext securityContext = SecurityContextHolder.getContext();

        CompletableFuture.runAsync(() -> {
            SecurityContextHolder.setContext(securityContext);
            StringBuilder tokenBuffer = new StringBuilder();
            final long[] lastFlush = {System.currentTimeMillis()};
            try {
                AiMindMapGenerator.MindMapResult result = aiMindMapGenerator.generateStream(
                        docId, docUuid, sectionContext, startChunk, endChunk, studyMode, examTrack,
                        token -> {
                            if (stream.isCancelled()) return;
                            tokenBuffer.append(token);
                            tokenCount[0]++;
                            long now = System.currentTimeMillis();
                            if (now - lastFlush[0] >= 50) {
                                int progress = Math.min(95, tokenCount[0] * 100 / estimatedTokens);
                                stream.send(Map.of("token", tokenBuffer.toString(), "progress", progress));
                                tokenBuffer.setLength(0);
                                lastFlush[0] = now;
                            }
                        }
                );
                if (!stream.isCancelled() && !tokenBuffer.isEmpty()) {
                    stream.send(Map.of("token", tokenBuffer.toString(), "progress", 95));
                }

                if (stream.isCancelled()) { stream.done(); return; }

                if (result.isSuccess()) {
                    CardDeck deck = cardDeckService.create(docId, "MIND_MAP", result.getTitle());
                    MindMap saved = mindMapService.create(docId, deck.getId(), result.getContent(), result.getNodeData());
                    Map<String, Object> meta = new LinkedHashMap<>();
                    meta.put("deckId", deck.getId());
                    meta.put("docId", docId);
                    meta.put("title", result.getTitle());
                    meta.put("content", result.getContent());
                    if (result.getNodeData() != null) meta.put("nodeData", result.getNodeData());
                    meta.put("createdAt", saved.getCreatedAt() != null ? saved.getCreatedAt().toString() : null);
                    stream.send(Map.of("done", meta, "progress", 100));
                } else {
                    stream.send(Map.of("error", "思维导图生成失败: 未从文档中提取到足够内容"));
                }
                stream.done();
            } catch (Exception e) {
                log.error("流式思维导图异常: {}", e.getMessage(), e);
                if (!stream.isCancelled()) stream.send(Map.of("error", ErrorMessages.internal()));
                stream.done();
            }
        }, asyncExecutor).whenComplete((v, ex) -> {
            if (ex != null) log.error("思维导图异步任务异常", ex);
            stream.done();
        });

        return stream.emitter();
    }

    @DeleteMapping("/{deckId}")
    public Result<Void> deleteMindMap(@PathVariable Long deckId) {
        mindMapService.deleteMindMap(deckId);
        return Result.success(null);
    }

    /** 兼容旧接口: GET /mindmap?docId= → 返回最新一条或自动生成 */
    @GetMapping
    public Result<Map<String, Object>> getMindMap(@RequestParam Long docId) {
        documentService.verifyOwnership(docId);
        return Result.success(mindMapService.getOrGenerate(docId));
    }
}
