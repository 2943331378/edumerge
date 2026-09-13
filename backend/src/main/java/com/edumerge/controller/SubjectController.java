package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.DocumentResponse;
import com.edumerge.dto.DtoMapper;
import com.edumerge.dto.SubjectDocumentsRequest;
import com.edumerge.dto.SubjectRequest;
import com.edumerge.dto.SubjectResponse;
import com.edumerge.entity.Document;
import com.edumerge.service.SubjectService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 学科空间接口 — 业务逻辑委托给 SubjectService
 */
@Slf4j
@RestController
@RequestMapping("/subjects")
public class SubjectController {

    private final SubjectService subjectService;

    @Autowired
    public SubjectController(SubjectService subjectService) {
        this.subjectService = subjectService;
    }

    @GetMapping
    public Result<List<SubjectResponse>> list() {
        return Result.success(subjectService.listMine());
    }

    @PostMapping
    public Result<SubjectResponse> create(@RequestBody SubjectRequest body) {
        return Result.success("学科空间已创建", subjectService.create(body));
    }

    @PutMapping("/{id}")
    public Result<SubjectResponse> update(@PathVariable Long id, @RequestBody SubjectRequest body) {
        return Result.success("学科空间已更新", subjectService.update(id, body));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        subjectService.delete(id);
        return Result.success("学科空间已删除", null);
    }

    @GetMapping("/{id}/documents")
    public Result<List<DocumentResponse>> listDocuments(@PathVariable Long id) {
        List<Document> docs = subjectService.listDocuments(id);
        return Result.success(DtoMapper.toResponseList(docs));
    }

    @PostMapping("/{id}/documents")
    public Result<Integer> addDocuments(@PathVariable Long id, @RequestBody SubjectDocumentsRequest body) {
        int added = subjectService.addDocuments(id, body.getDocumentIds());
        return Result.success("文档已挂载: " + added + " 份", added);
    }

    @DeleteMapping("/{id}/documents/{docId}")
    public Result<Void> removeDocument(@PathVariable Long id, @PathVariable Long docId) {
        subjectService.removeDocument(id, docId);
        return Result.success("文档已移出学科", null);
    }

    @PutMapping("/{id}/documents/order")
    public Result<Void> reorderDocuments(@PathVariable Long id, @RequestBody SubjectDocumentsRequest body) {
        subjectService.reorderDocuments(id, body.getDocumentIds());
        return Result.success("学习路径已更新", null);
    }
}
