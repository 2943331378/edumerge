package com.edumerge.controller;

import com.edumerge.ai.AiSlideGenerator;
import com.edumerge.common.result.Result;
import com.edumerge.entity.Slide;
import com.edumerge.entity.SlidePage;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.DocumentService;
import com.edumerge.service.SlideService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.http.HttpStatus;

/**
 * 演示文稿接口 — Phase A: CRUD 骨架; Phase D: SSE 流式生成 + 失败页重试
 */
@Slf4j
@RestController
@RequestMapping("/slides")
public class SlideController {

    private final SlideService slideService;
    private final DocumentService documentService;
    private final ExecutorService asyncExecutor;

    /** 演示文稿功能开关(app.slides.enabled, 默认 false; dev 覆盖 true) */
    @Value("${app.slides.enabled:false}")
    private boolean slidesEnabled;

    @Autowired
    public SlideController(SlideService slideService,
                           DocumentService documentService,
                           @Qualifier("asyncExecutor") ExecutorService asyncExecutor) {
        this.slideService = slideService;
        this.documentService = documentService;
        this.asyncExecutor = asyncExecutor;
    }

    /** 功能开关查询(前端据此显隐入口) */
    @GetMapping("/feature")
    public Result<Map<String, Object>> feature() {
        return Result.success(Map.of("enabled", slidesEnabled));
    }

    /** 文档下文稿列表(元数据) */
    @GetMapping("/list")
    public Result<List<Slide>> listSlides(@RequestParam Long docId) {
        documentService.verifyOwnership(docId);
        return Result.success(slideService.listByDocId(docId));
    }

    /** 文稿详情(含页列表, 不含 html 全文) */
    @GetMapping("/{slideId}")
    public Result<Map<String, Object>> getSlideDetail(@PathVariable Long slideId) {
        return Result.success(slideService.getDetail(slideId));
    }

    /** 单页内容(懒渲染按需拉取) */
    @GetMapping("/{slideId}/page/{pageIndex}")
    public Result<Map<String, Object>> getSlidePage(@PathVariable Long slideId,
                                                    @PathVariable int pageIndex) {
        slideService.verifyOwnership(slideId);
        SlidePage page = slideService.getPageHtml(slideId, pageIndex);
        if (page == null) {
            // 页未生成: 生成中(或部分完成)返回 GENERATING 标记, 前端据此显示"该页正在生成中"而非报错
            Slide slide = slideService.getSlideById(slideId);
            String slideStatus = slide != null ? slide.getStatus() : null;
            if ("GENERATING".equals(slideStatus) || "PARTIAL".equals(slideStatus)) {
                return Result.success(Map.of(
                        "pageIndex", pageIndex,
                        "pageTitle", "",
                        "htmlContent", "",
                        "status", "GENERATING",
                        "message", "该页正在生成中"));
            }
            // 页码不存在且文稿非生成中: 404 + 明确 message(供前端直接展示)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "页码不存在: slideId=" + slideId + ", page=" + pageIndex);
        }
        return Result.success(Map.of(
                "pageIndex", page.getPageIndex(),
                "pageTitle", page.getPageTitle() != null ? page.getPageTitle() : "",
                "htmlContent", page.getHtmlContent() != null ? page.getHtmlContent() : "",
                "status", page.getStatus()));
    }

    /** 删除文稿(级联删除页) */
    @DeleteMapping("/{slideId}")
    public Result<Void> deleteSlide(@PathVariable Long slideId) {
        slideService.deleteSlide(slideId);
        return Result.success(null);
    }

    /**
     * 流式生成演示文稿 — SSE 推送: outline → page 逐页 → done
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam Long docId,
                             @RequestParam(required = false) Long sectionId,
                             @RequestParam(required = false) String title,
                             @RequestParam(required = false) String sectionContext,
                             @RequestParam(required = false) Integer startChunk,
                             @RequestParam(required = false) Integer endChunk,
                             @RequestParam(required = false) String studyMode,
                             @RequestParam(required = false) String examTrack,
                             HttpServletResponse response) {
        documentService.verifyOwnership(docId);
        if (!slidesEnabled) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "演示文稿功能暂未开放");
        }
        if (!slideService.tryBeginGeneration(docId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该文档已有演示文稿正在生成，请稍后再试");
        }
        final Long userId = SecurityUtils.getCurrentUserId();

        SseEmitter emitter = new SseEmitter(600_000L);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        AtomicBoolean completed = new AtomicBoolean(false);
        AtomicLong currentSlideId = new AtomicLong(0);
        emitter.onTimeout(() -> cancelled.set(true));
        emitter.onError(t -> cancelled.set(true));
        emitter.onCompletion(() -> cancelled.set(true));

        SecurityContext securityContext = SecurityContextHolder.getContext();

        CompletableFuture.runAsync(() -> {
            SecurityContextHolder.setContext(securityContext);
            try {
                Slide slide = slideService.generateStreaming(
                        docId, userId, sectionId, title, sectionContext, startChunk, endChunk,
                        studyMode, examTrack,
                        // outline 事件(含 slideId, 供生成中预览)
                        // 先登记 slideId 再判取消: 保证 outline 前断开也有收尾目标(否则 slide 永久卡 GENERATING)
                        outlineEvt -> {
                            currentSlideId.set(outlineEvt.slideId());
                            if (cancelled.get()) {
                                throw new RuntimeException("client disconnected, abort slide generation");
                            }
                            List<Map<String, Object>> pages = new ArrayList<>();
                            for (AiSlideGenerator.OutlineItem item : outlineEvt.pages()) {
                                pages.add(Map.of("no", item.no(), "title", item.title()));
                            }
                            emit(emitter, cancelled, Map.of(
                                    "type", "outline",
                                    "slideId", outlineEvt.slideId(),
                                    "pages", pages));
                        },
                        // 单页事件
                        evt -> {
                            if (cancelled.get()) {
                                // 客户端断开(SSE Broken pipe): 抛异常中断生成循环, 避免僵尸生成浪费算力
                                throw new RuntimeException("client disconnected, abort slide generation");
                            }
                            emit(emitter, cancelled, Map.of(
                                    "type", "page",
                                    "no", evt.pageIndex(),
                                    "title", evt.title() != null ? evt.title() : "",
                                    "status", evt.ok() ? "OK" : "FAILED",
                                    "error", evt.error() != null ? evt.error() : ""));
                        });

                if (!cancelled.get()) {
                    List<Integer> failedPages = new ArrayList<>();
                    for (SlidePage p : slideService.listFailedPages(slide.getId())) {
                        failedPages.add(p.getPageIndex());
                    }
                    emit(emitter, cancelled, Map.of(
                            "type", "done",
                            "slideId", slide.getId(),
                            "status", slide.getStatus(),
                            "totalPages", slide.getTotalPages(),
                            "failedPages", failedPages));
                }
            } catch (Exception e) {
                log.error("流式演示文稿生成异常: {}", e.getMessage(), e);
                // 不向客户端透传内部异常细节(可能泄露实现信息), 详细原因仅日志
                if (!cancelled.get()) emit(emitter, cancelled, Map.of("type", "error", "message", "生成失败，请稍后重试"));
            } finally {
                // 中断/异常收尾: 有已生成页则 PARTIAL, 否则 FAILED(状态不停留 GENERATING);
                // 正常完成路径因状态已终态而 no-op
                if (currentSlideId.get() > 0) {
                    try { slideService.finalizeInterrupted(currentSlideId.get()); } catch (Exception ignored) {}
                }
                sendDoneAndComplete(emitter, response, completed);
            }
        }, asyncExecutor).whenComplete((v, ex) -> {
            if (ex != null) log.error("演示文稿异步任务异常", ex);
            slideService.endGeneration(docId);
            sendDoneAndComplete(emitter, response, completed);
        });

        return emitter;
    }

    /** 重命名文稿 */
    @PatchMapping("/{slideId}")
    public Result<Void> rename(@PathVariable Long slideId,
                               @RequestBody Map<String, Object> body) {
        String title = body.get("title") instanceof String s ? s : null;
        slideService.renameSlide(slideId, title);
        return Result.success(null);
    }

    /**
     * 重新生成页: 传 pageIndexes = 重做指定任意页(播放器"重做本页"); 不传 = 仅重试失败页。
     * 生成参数从 slides 表读取(生成时已存储), 前端无需回传。
     */
    @PostMapping("/{slideId}/retry")
    public Result<Map<String, Object>> retry(@PathVariable Long slideId,
                                             @RequestBody(required = false) Map<String, Object> body) {
        List<Integer> pageIndexes = null;
        if (body != null) {
            @SuppressWarnings("unchecked")
            List<Object> idxList = (List<Object>) body.get("pageIndexes");
            if (idxList != null && !idxList.isEmpty()) {
                pageIndexes = new ArrayList<>();
                for (Object o : idxList) {
                    if (o instanceof Number n) pageIndexes.add(n.intValue());
                }
            }
        }
        return Result.success(slideService.regeneratePages(
                slideId, SecurityUtils.getCurrentUserId(), pageIndexes));
    }

    private void emit(SseEmitter emitter, AtomicBoolean cancelled, Object data) {
        try {
            emitter.send(SseEmitter.event().data(data));
        } catch (IOException e) {
            cancelled.set(true);
        }
    }

    private void sendDoneAndComplete(SseEmitter emitter, HttpServletResponse response, AtomicBoolean doneGuard) {
        if (!doneGuard.compareAndSet(false, true)) return;
        try {
            emitter.send(SseEmitter.event().data("[DONE]"));
            if (response != null) response.flushBuffer();
        } catch (Exception ignored) {}
        try { Thread.sleep(200); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try { emitter.complete(); } catch (Exception ignored) {}
    }
}
