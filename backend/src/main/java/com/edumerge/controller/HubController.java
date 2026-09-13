package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.DocumentResponse;
import com.edumerge.service.HubService;
import com.edumerge.service.SubjectService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 资料广场接口（P1 内容供给）
 */
@Slf4j
@RestController
@RequestMapping("/hub")
public class HubController {

    private final HubService hubService;
    private final SubjectService subjectService;

    @Autowired
    public HubController(HubService hubService, SubjectService subjectService) {
        this.hubService = hubService;
        this.subjectService = subjectService;
    }

    @GetMapping("/documents")
    public Result<List<DocumentResponse>> list(@RequestParam(required = false) String category,
                                                @RequestParam(required = false) String keyword) {
        return Result.success(hubService.listHub(category, keyword));
    }

    @GetMapping("/my-shares")
    public Result<List<DocumentResponse>> myShares() {
        return Result.success(hubService.listMyShares());
    }

    /** 一键加入学科（引用官方/共建资料，不复制本体） */
    @PostMapping("/documents/{docId}/join")
    public Result<Integer> join(@PathVariable Long docId, @RequestBody Map<String, Object> body) {
        hubService.getJoinableDoc(docId);
        Object subjectIdObj = body.get("subjectId");
        if (!(subjectIdObj instanceof Number num)) {
            throw new IllegalArgumentException("subjectId 不能为空");
        }
        int added = subjectService.addDocuments(num.longValue(), List.of(docId));
        return Result.success("已加入学科", added);
    }

    /** 分享自己的文档到广场（进入待审核） */
    @PostMapping("/documents/{docId}/share")
    public Result<Void> share(@PathVariable Long docId, @RequestBody Map<String, String> body) {
        hubService.share(docId, body.get("category"), body.get("yearLabel"));
        return Result.success("已提交审核", null);
    }
}
