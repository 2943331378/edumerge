package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.common.HubCategories;
import com.edumerge.dto.DtoMapper;
import com.edumerge.dto.DocumentResponse;
import com.edumerge.dto.HubListResponse;
import com.edumerge.entity.Document;
import com.edumerge.entity.DocumentOutline;
import com.edumerge.entity.User;
import com.edumerge.mapper.DocumentMapper;
import com.edumerge.mapper.UserMapper;
import com.edumerge.security.SecurityUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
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
    private final NotificationService notificationService;
    private final DocumentOutlineService outlineService;
    private final ObjectMapper objectMapper;

    @Autowired
    public HubService(DocumentMapper documentMapper, UserMapper userMapper,
                      NotificationService notificationService,
                      DocumentOutlineService outlineService,
                      ObjectMapper objectMapper) {
        this.documentMapper = documentMapper;
        this.userMapper = userMapper;
        this.notificationService = notificationService;
        this.outlineService = outlineService;
        this.objectMapper = objectMapper;
    }

    /** 广场列表：已上架 + 处理完成，支持分类筛选、标题搜索与分页 */
    @Transactional(readOnly = true)
    public HubListResponse listHub(String category, String keyword, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 50);
        int safePage = Math.max(page, 1);
        LambdaQueryWrapper<Document> wrapper = new LambdaQueryWrapper<Document>()
                .eq(Document::getVisibility, "PUBLIC")
                .eq(Document::getStatus, "COMPLETED");
        if (category != null && !category.isBlank()) {
            wrapper.eq(Document::getCategory, category.trim());
        }
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(Document::getTitle, keyword.trim());
        }
        long total = documentMapper.selectCount(wrapper.clone());
        List<Document> docs = documentMapper.selectList(wrapper
                .orderByDesc(Document::getCreatedAt)
                .last("LIMIT " + safeSize + " OFFSET " + ((long) (safePage - 1) * safeSize)));
        boolean hasMore = (long) safePage * safeSize < total;
        return new HubListResponse(withOwnerName(docs), total, safePage, safeSize, hasMore);
    }

    /** 广场文档预览：公开文档的元信息 + 大纲章节（不校验归属） */
    @Transactional(readOnly = true)
    public Map<String, Object> preview(Long docId) {
        Document doc = documentMapper.selectById(docId);
        if (doc == null || !"PUBLIC".equals(doc.getVisibility())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "资料不存在或未上架");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", doc.getId());
        result.put("title", doc.getTitle());
        result.put("description", doc.getDescription());
        result.put("category", doc.getCategory());
        result.put("yearLabel", doc.getYearLabel());
        result.put("sourceType", doc.getSourceType());
        result.put("chunkCount", doc.getChunkCount());
        result.put("createdAt", doc.getCreatedAt());
        // 分享者用户名
        if (doc.getUserId() != null) {
            User owner = userMapper.selectById(doc.getUserId());
            result.put("ownerName", owner != null && owner.getUsername() != null ? owner.getUsername() : "");
        }
        // 大纲章节（有则展示目录，便于加入前预览）
        DocumentOutline outline = outlineService.getByDocId(docId);
        if (outline != null && outline.getOutlineJson() != null) {
            try {
                Map<String, Object> data = objectMapper.readValue(
                        outline.getOutlineJson(), new TypeReference<Map<String, Object>>() {});
                Object sections = data.get("sections");
                if (sections instanceof List<?> list) {
                    List<Map<String, String>> brief = new ArrayList<>();
                    for (Object o : list) {
                        if (o instanceof Map<?, ?> m && m.get("title") != null) {
                            Map<String, String> entry = new LinkedHashMap<>();
                            entry.put("title", String.valueOf(m.get("title")));
                            entry.put("summary", m.get("summary") == null ? "" : String.valueOf(m.get("summary")));
                            brief.add(entry);
                        }
                    }
                    result.put("sections", brief);
                }
            } catch (Exception e) {
                log.debug("解析预览大纲失败: docId={}, err={}", docId, e.getMessage());
            }
        }
        return result;
    }

    /** 撤回分享：本人的待审核/已上架/被拒文档回到私有状态 */
    @Transactional
    public void unpublish(Long docId) {
        Long userId = SecurityUtils.getCurrentUserId();
        Document doc = documentMapper.selectById(docId);
        if (doc == null || !doc.getUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权操作此文档");
        }
        if ("PRIVATE".equals(doc.getVisibility())) {
            throw new IllegalStateException("该文档当前未分享");
        }
        Document upd = new Document();
        upd.setId(docId);
        upd.setVisibility("PRIVATE");
        upd.setStatusMessage(null);
        documentMapper.updateById(upd);
        log.info("文档已从广场撤回: docId={}, userId={}", docId, userId);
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
            throw new IllegalStateException("该文档已在广场上架，如需修改请先撤回");
        }
        Document upd = new Document();
        upd.setId(docId);
        upd.setVisibility("PUBLIC_PENDING");
        upd.setCategory(HubCategories.validate(category)); // 预定义分类校验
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
    public void review(Long docId, boolean approve, String reason, boolean official) {
        Document doc = documentMapper.selectById(docId);
        if (doc == null || !"PUBLIC_PENDING".equals(doc.getVisibility())) {
            throw new IllegalStateException("文档不存在或不在审核中");
        }
        Document upd = new Document();
        upd.setId(docId);
        if (approve) {
            upd.setVisibility("PUBLIC");
            // 标记为官方资料（OFFICIAL）or 普通共建（COMMUNITY）
            upd.setSourceType(official ? "OFFICIAL" : "COMMUNITY");
        } else {
            upd.setVisibility("REJECTED");
            upd.setStatusMessage(reason == null || reason.isBlank() ? null : "未通过审核: " + reason.trim());
        }
        documentMapper.updateById(upd);
        // 站内通知分享者
        notificationService.create(doc.getUserId(),
                approve ? "HUB_APPROVED" : "HUB_REJECTED",
                approve ? "资料已上架广场" : "资料未通过审核",
                approve
                        ? "你分享的《" + doc.getTitle() + "》已通过审核，其他同学可以在广场看到并加入学习了。"
                        : "你分享的《" + doc.getTitle() + "》未通过审核"
                                + (reason != null && !reason.isBlank() ? "，原因：" + reason.trim() : ""),
                "/hub");
        log.info("广场审核完成: docId={}, approve={}, official={}, reviewer={}",
                docId, approve, official, SecurityUtils.getCurrentUsername());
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
