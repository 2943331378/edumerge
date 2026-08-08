package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.service.LectureService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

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
                                                    @RequestBody Map<String, Object> body) {
        Object limitValue = body.get("limit");
        if (!(limitValue instanceof Number)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit 必须为数字");
        }
        lectureService.updateQuotaLimit(userId, ((Number) limitValue).intValue());
        return Result.success(lectureService.listQuotaUsers());
    }
}
