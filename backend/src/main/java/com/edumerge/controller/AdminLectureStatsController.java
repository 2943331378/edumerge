package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.service.LectureService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/admin/lectures")
public class AdminLectureStatsController {

    private final LectureService lectureService;

    public AdminLectureStatsController(LectureService lectureService) {
        this.lectureService = lectureService;
    }

    @GetMapping("/stats")
    public Result<Map<String, Object>> stats() {
        return Result.success(lectureService.getStats());
    }
}
