package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.entity.Slide;
import com.edumerge.entity.SlidePage;
import com.edumerge.service.DocumentService;
import com.edumerge.service.SlideService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 演示文稿接口 — Phase A: 数据层 CRUD 骨架
 *
 * 生成 /slides/generate、流式 /slides/stream、重试 /slides/{id}/retry 在后续阶段接入。
 */
@Slf4j
@RestController
@RequestMapping("/slides")
public class SlideController {

    private final SlideService slideService;
    private final DocumentService documentService;

    @Autowired
    public SlideController(SlideService slideService, DocumentService documentService) {
        this.slideService = slideService;
        this.documentService = documentService;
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
            throw new IllegalArgumentException("页码不存在: slideId=" + slideId + ", page=" + pageIndex);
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
}
