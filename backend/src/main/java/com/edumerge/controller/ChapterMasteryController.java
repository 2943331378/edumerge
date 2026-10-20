package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.ChapterMasteryResponse;
import com.edumerge.service.ChapterMasteryService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 章节掌握度 API — 学习者看板的文档章节视图
 */
@Slf4j
@RestController
@RequestMapping("/stats/documents")
public class ChapterMasteryController {

    private final ChapterMasteryService chapterMasteryService;

    public ChapterMasteryController(ChapterMasteryService chapterMasteryService) {
        this.chapterMasteryService = chapterMasteryService;
    }

    /** GET /api/stats/documents/{docId}/chapters — 当前用户在该文档各章节的掌握度 */
    @GetMapping("/{docId}/chapters")
    public Result<ChapterMasteryResponse> chapters(@PathVariable Long docId) {
        return Result.success(chapterMasteryService.calculate(docId));
    }
}
