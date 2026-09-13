package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.dto.DtoMapper;
import com.edumerge.dto.DocumentResponse;
import com.edumerge.entity.Document;
import com.edumerge.entity.User;
import com.edumerge.mapper.DocumentMapper;
import com.edumerge.mapper.UserMapper;
import com.edumerge.security.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 资料广场服务（P1 内容供给）。
 * 内容边界：官方公开资料 + 用户自愿分享（审核制）+ AI 生成资料；审核通过（PUBLIC）方可上架。
 * 加入学习 = 引用（subject_documents），不复制文档本体。
 */
@Slf4j
@Service
public class HubService {

    private final DocumentMapper documentMapper;
    private final UserMapper userMapper;

    @Autowired
    public HubService(DocumentMapper documentMapper, UserMapper userMapper) {
        this.documentMapper = documentMapper;
        this.userMapper = userMapper;
    }

    /** 广场列表：已上架 + 处理完成，支持分类筛选与标题搜索 */
    @Transactional(readOnly = true)
    public List<DocumentResponse> listHub(String category, String keyword) {
        LambdaQueryWrapper<Document> wrapper = new LambdaQueryWrapper<Document>()
                .eq(Document::getVisibility, "PUBLIC")
                .eq(Document::getStatus, "COMPLETED")
                .orderByDesc(Document::getCreatedAt)
                .last("LIMIT 100");
        if (category != null && !category.isBlank()) {
            wrapper.eq(Document::getCategory, category.trim());
        }
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(Document::getTitle, keyword.trim());
        }
        List<Document> docs = documentMapper.selectList(wrapper);
        return withOwnerName(docs);
    }

    /** 我的分享：审核状态跟踪（不引入站内通知前的轻量方案） */
    @Transactional(readOnly = true)
    public List<DocumentResponse> listMyShares() {
        Long userId = SecurityUtils.getCurrentUserId();
        List<Document> docs = documentMapper.selectList(new LambdaQueryWrapper<Document>()
                .eq(Document::getUserId, userId)
                .ne(Document::getVisibility, "PRIVATE")
                .orderByDesc(Document::getUpdatedAt));
        return DtoMapper.toResponseList(docs);
    }

    /** 用户分享文档到广场（本人 + 处理完成），进入待审核 */
    @Transactional
    public void share(Long docId, String category, String yearLabel) {
        Document doc = getOwnedCompletedDoc(docId);
        if ("PUBLIC_PENDING".equals(doc.getVisibility())) {
            throw new IllegalStateException("该文档已在审核中，请耐心等待");
        }
        if ("PUBLIC".equals(doc.getVisibility())) {
            throw new IllegalStateException("该文档已在广场上架");
        }
        Document upd = new Document();
        upd.setId(docId);
        upd.setVisibility("PUBLIC_PENDING");
        upd.setCategory(blankToNull(category));
        upd.setYearLabel(blankToNull(yearLabel));
        documentMapper.updateById(upd);
        log.info("文档已提交广场审核: docId={}, userId={}, category={}", docId, SecurityUtils.getCurrentUserId(), category);
    }

    /** 加入学科（广场一键加入）— 校验后委托 SubjectService（其内已放行 PUBLIC 文档） */
    @Transactional(readOnly = true)
    public Document getJoinableDoc(Long docId) {
        Document doc = documentMapper.selectById(docId);
        if (doc == null || !"PUBLIC".equals(doc.getVisibility()) || !"COMPLETED".equals(doc.getStatus())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "资料不存在或未上架");
        }
        return doc;
    }

    // ═══════ 管理员审核 ═══════

    @Transactional(readOnly = true)
    public List<DocumentResponse> listPending() {
        List<Document> docs = documentMapper.selectList(new LambdaQueryWrapper<Document>()
                .eq(Document::getVisibility, "PUBLIC_PENDING")
                .orderByAsc(Document::getUpdatedAt)
                .last("LIMIT 100"));
        return withOwnerName(docs);
    }

    @Transactional
    public void review(Long docId, boolean approve, String reason) {
        Document doc = documentMapper.selectById(docId);
        if (doc == null || !"PUBLIC_PENDING".equals(doc.getVisibility())) {
            throw new IllegalStateException("文档不存在或不在审核中");
        }
        Document upd = new Document();
        upd.setId(docId);
        if (approve) {
            upd.setVisibility("PUBLIC");
        } else {
            upd.setVisibility("REJECTED");
            upd.setStatusMessage(reason == null || reason.isBlank() ? null : "未通过审核: " + reason.trim());
        }
        documentMapper.updateById(upd);
        log.info("广场审核完成: docId={}, approve={}, reviewer={}", docId, approve, SecurityUtils.getCurrentUsername());
    }

    // ═══════ 内部工具 ═══════

    private Document getOwnedCompletedDoc(Long docId) {
        Long userId = SecurityUtils.getCurrentUserId();
        Document doc = documentMapper.selectById(docId);
        if (doc == null || !doc.getUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权操作此文档");
        }
        if (!"COMPLETED".equals(doc.getStatus())) {
            throw new IllegalStateException("文档尚未处理完成，无法分享");
        }
        return doc;
    }

    /** 拼接分享者用户名（批量查询，避免 N+1） */
    private List<DocumentResponse> withOwnerName(List<Document> docs) {
        if (docs.isEmpty()) return List.of();
        List<Long> userIds = docs.stream().map(Document::getUserId).filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, String> nameMap = userIds.isEmpty() ? Map.of()
                : userMapper.selectBatchIds(userIds).stream()
                        .collect(Collectors.toMap(User::getId, u -> u.getUsername() == null ? "" : u.getUsername(),
                                (a, b) -> a, java.util.LinkedHashMap::new));
        return docs.stream().map(d -> {
            DocumentResponse resp = DtoMapper.toResponse(d);
            resp.setOwnerName(nameMap.getOrDefault(d.getUserId(), ""));
            return resp;
        }).toList();
    }

    private String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }
}
