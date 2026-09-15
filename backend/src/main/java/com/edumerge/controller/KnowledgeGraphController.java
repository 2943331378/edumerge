package com.edumerge.controller;

import com.edumerge.ai.AiKnowledgeGraphGenerator;
import com.edumerge.common.result.Result;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.KnowledgeGraphService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/knowledge-graph")
public class KnowledgeGraphController {

    private final KnowledgeGraphService kgService;
    private final com.edumerge.service.SubjectService subjectService;

    public KnowledgeGraphController(KnowledgeGraphService kgService,
                                    com.edumerge.service.SubjectService subjectService) {
        this.kgService = kgService;
        this.subjectService = subjectService;
    }

    /** 获取已有图谱（传 subjectId 时为学科范围子图） */
    @GetMapping
    public Result<Map<String, Object>> getGraph(@RequestParam(required = false) Long subjectId) {
        Long userId = SecurityUtils.getCurrentUserId();
        Map<String, Object> graph;
        if (subjectId != null) {
            subjectService.verifyOwnership(subjectId);
            graph = kgService.getGraphBySubject(userId, subjectId, subjectService.listDocumentIds(subjectId));
        } else {
            graph = kgService.getGraph(userId);
        }
        if (graph == null) {
            return Result.success("暂无图谱", null);
        }
        return Result.success(graph);
    }

    /** AI 生成图谱（传 subjectId 时仅对学科内文档生成） */
    @PostMapping("/generate")
    public Result<Map<String, Object>> generate(@RequestParam(required = false) Long subjectId) {
        Long userId = SecurityUtils.getCurrentUserId();
        AiKnowledgeGraphGenerator.KnowledgeGraphResult genResult;
        Map<String, Object> graph;
        if (subjectId != null) {
            subjectService.verifyOwnership(subjectId);
            List<Long> docIds = subjectService.listDocumentIds(subjectId);
            genResult = kgService.generate(userId, docIds);
            if (!genResult.isSuccess()) {
                return Result.fail(genResult.getMessage());
            }
            graph = kgService.getGraphBySubject(userId, subjectId, docIds);
        } else {
            genResult = kgService.generate(userId);
            if (!genResult.isSuccess()) {
                return Result.fail(genResult.getMessage());
            }
            graph = kgService.getGraph(userId);
        }
        return Result.success(
                "知识图谱生成完成: " + genResult.getConceptCount() + " 个概念, "
                        + genResult.getRelationshipCount() + " 条关系", graph);
    }

    /** 概念详情 */
    @GetMapping("/concepts/{id}")
    public Result<Map<String, Object>> getConceptDetail(@PathVariable Long id) {
        Map<String, Object> detail = kgService.getConceptDetail(id);
        if (detail == null) {
            return Result.fail("概念不存在");
        }
        return Result.success(detail);
    }

    /** 概念在各文档中的来源 */
    @GetMapping("/concepts/{id}/documents")
    public Result<List<Map<String, Object>>> getConceptDocuments(@PathVariable Long id) {
        return Result.success(kgService.getConceptDocuments(id));
    }
}
