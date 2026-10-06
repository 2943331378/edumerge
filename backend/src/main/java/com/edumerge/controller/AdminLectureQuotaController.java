package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.UpdateLectureQuotaRequest;
import com.edumerge.service.LectureService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 管理员端讲解文稿配额管理。
 */
@RestController
@RequestMapping("/admin/lectures/quota")
public class AdminLectureQuotaController {

    private final LectureService lectureService;

    public AdminLectureQuotaController(LectureService lectureService) {
        this.lectureService = lectureService;
    }

    @GetMapping
    public Result<List<Map<String, Object>>> list() {
        return Result.success(lectureService.listQuotaUsers());
    }

    @PutMapping("/{userId}")
    public Result<List<Map<String, Object>>> update(@PathVariable Long userId,
                                                    @Valid @RequestBody UpdateLectureQuotaRequest req) {
        lectureService.updateQuotaLimit(userId, req.getLimit());
        return Result.success(lectureService.listQuotaUsers());
    }
}
