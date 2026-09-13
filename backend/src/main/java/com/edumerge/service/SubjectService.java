package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.dto.SubjectRequest;
import com.edumerge.dto.SubjectResponse;
import com.edumerge.entity.Document;
import com.edumerge.entity.Subject;
import com.edumerge.entity.SubjectDocument;
import com.edumerge.mapper.DocumentMapper;
import com.edumerge.mapper.SubjectDocumentMapper;
import com.edumerge.mapper.SubjectMapper;
import com.edumerge.security.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 学科空间服务 — 多文档学习的组织单元。
 * 注意：归属校验以 subject.userId 为准；文档归属通过 DocumentMapper 直接校验，
 * 不依赖 DocumentService，避免与 DocumentService（自动挂默认空间）形成循环依赖。
 */
@Slf4j
@Service
public class SubjectService {

    private final SubjectMapper subjectMapper;
    private final SubjectDocumentMapper subjectDocumentMapper;
    private final DocumentMapper documentMapper;

    @Autowired
    public SubjectService(SubjectMapper subjectMapper,
                          SubjectDocumentMapper subjectDocumentMapper,
                          DocumentMapper documentMapper) {
        this.subjectMapper = subjectMapper;
        this.subjectDocumentMapper = subjectDocumentMapper;
        this.documentMapper = documentMapper;
    }

    // ═══════ CRUD ═══════

    /** 列出当前用户的全部学科（默认空间排最前），附带文档数 */
    @Transactional(readOnly = true)
    public List<SubjectResponse> listMine() {
        Long userId = SecurityUtils.getCurrentUserId();
        List<Subject> subjects = subjectMapper.selectList(
                new LambdaQueryWrapper<Subject>()
                        .eq(Subject::getUserId, userId)
                        .orderByDesc(Subject::getIsDefault)
                        .orderByAsc(Subject::getCreatedAt));
        if (subjects.isEmpty()) return List.of();

        List<Long> subjectIds = subjects.stream().map(Subject::getId).toList();
        List<SubjectDocument> links = subjectDocumentMapper.selectList(
                new LambdaQueryWrapper<SubjectDocument>().in(SubjectDocument::getSubjectId, subjectIds));
        Map<Long, Long> countMap = links.stream()
                .collect(Collectors.groupingBy(SubjectDocument::getSubjectId, Collectors.counting()));

        return subjects.stream().map(s -> toResponse(s, countMap.getOrDefault(s.getId(), 0L).intValue())).toList();
    }

    @Transactional
    public SubjectResponse create(SubjectRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        if (request.getName() == null || request.getName().isBlank()) {
            throw new IllegalArgumentException("学科名称不能为空");
        }
        Subject subject = Subject.builder()
                .userId(userId)
                .name(request.getName().trim())
                .description(request.getDescription())
                .color(request.getColor())
                .targetExamDate(parseDate(request.getTargetExamDate()))
                .status("ACTIVE")
                .isDefault(0)
                .createdAt(LocalDateTime.now())
                .build();
        subjectMapper.insert(subject);
        log.info("学科空间已创建: id={}, userId={}, name={}", subject.getId(), userId, subject.getName());
        return toResponse(subject, 0);
    }

    @Transactional
    public SubjectResponse update(Long id, SubjectRequest request) {
        Subject subject = verifyOwnership(id);
        if (request.getName() != null && !request.getName().isBlank()) {
            subject.setName(request.getName().trim());
        }
        if (request.getDescription() != null) subject.setDescription(request.getDescription());
        if (request.getColor() != null) subject.setColor(request.getColor());
        if (request.getTargetExamDate() != null) {
            subject.setTargetExamDate(request.getTargetExamDate().isBlank() ? null : parseDate(request.getTargetExamDate()));
        }
        if (request.getStatus() != null) {
            String status = request.getStatus().trim().toUpperCase();
            if (!status.equals("ACTIVE") && !status.equals("ARCHIVED")) {
                throw new IllegalArgumentException("非法状态: " + status);
            }
            subject.setStatus(status);
        }
        subjectMapper.updateById(subject);
        return toResponse(subject, countDocuments(id));
    }

    /** 逻辑删除学科；关联关系物理删除（文档本体不受影响） */
    @Transactional
    public void delete(Long id) {
        Subject subject = verifyOwnership(id);
        if (Integer.valueOf(1).equals(subject.getIsDefault())) {
            throw new IllegalArgumentException("默认空间不可删除");
        }
        subjectMapper.deleteById(id);
        subjectDocumentMapper.delete(
                new LambdaQueryWrapper<SubjectDocument>().eq(SubjectDocument::getSubjectId, id));
        log.info("学科空间已删除: id={}, userId={}", id, SecurityUtils.getCurrentUserId());
    }

    /** 校验学科归属当前用户并返回实体，不归属抛 403 */
    @Transactional(readOnly = true)
    public Subject verifyOwnership(Long subjectId) {
        Long userId = SecurityUtils.getCurrentUserId();
        Subject subject = subjectMapper.selectById(subjectId);
        if (subject == null || !subject.getUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此学科空间");
        }
        return subject;
    }

    // ═══════ 文档挂载 ═══════

    /** 批量挂载文档（忽略已存在的引用，幂等）。文档必须归属当前用户。 */
    @Transactional
    public int addDocuments(Long subjectId, List<Long> documentIds) {
        verifyOwnership(subjectId);
        if (documentIds == null || documentIds.isEmpty()) return 0;
        Long userId = SecurityUtils.getCurrentUserId();

        Set<Long> existing = listLinks(subjectId).stream()
                .map(SubjectDocument::getDocumentId).collect(Collectors.toSet());
        int added = 0;
        for (Long docId : new HashSet<>(documentIds)) {
            if (existing.contains(docId)) continue;
            Document doc = documentMapper.selectById(docId);
            // 本人文档可直接挂载；广场已上架文档（官方/共建审核通过）允许引用加入
            boolean allowed = doc != null && (
                    doc.getUserId().equals(userId) || "PUBLIC".equals(doc.getVisibility()));
            if (doc == null || !allowed) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权挂载文档: " + docId);
            }
            subjectDocumentMapper.insert(SubjectDocument.builder()
                    .subjectId(subjectId).documentId(docId).sortOrder(0)
                    .addedAt(LocalDateTime.now()).build());
            added++;
        }
        log.info("学科文档已挂载: subjectId={}, added={}", subjectId, added);
        return added;
    }

    /** 移除引用（不删文档本体） */
    @Transactional
    public void removeDocument(Long subjectId, Long documentId) {
        verifyOwnership(subjectId);
        subjectDocumentMapper.delete(new LambdaQueryWrapper<SubjectDocument>()
                .eq(SubjectDocument::getSubjectId, subjectId)
                .eq(SubjectDocument::getDocumentId, documentId));
        log.info("学科文档已移除: subjectId={}, documentId={}", subjectId, documentId);
    }

    /** 按传入顺序重排学习路径（sort_order = 下标） */
    @Transactional
    public void reorderDocuments(Long subjectId, List<Long> orderedDocumentIds) {
        verifyOwnership(subjectId);
        if (orderedDocumentIds == null) return;
        List<SubjectDocument> links = listLinks(subjectId);
        Map<Long, SubjectDocument> byDocId = links.stream()
                .collect(Collectors.toMap(SubjectDocument::getDocumentId, Function.identity()));
        for (int i = 0; i < orderedDocumentIds.size(); i++) {
            SubjectDocument link = byDocId.get(orderedDocumentIds.get(i));
            if (link != null && !Integer.valueOf(i).equals(link.getSortOrder())) {
                link.setSortOrder(i);
                subjectDocumentMapper.updateById(link);
            }
        }
    }

    /** 列出学科下的文档（按学习路径排序，已逻辑删除的文档自动过滤） */
    @Transactional(readOnly = true)
    public List<Document> listDocuments(Long subjectId) {
        verifyOwnership(subjectId);
        List<SubjectDocument> links = listLinks(subjectId);
        if (links.isEmpty()) return List.of();
        List<Long> docIds = links.stream().map(SubjectDocument::getDocumentId).toList();
        // selectBatchIds 受 @TableLogic 约束，自动过滤已删除文档
        Map<Long, Document> docMap = documentMapper.selectBatchIds(docIds).stream()
                .collect(Collectors.toMap(Document::getId, Function.identity()));
        List<Document> result = new ArrayList<>();
        for (Long docId : docIds) {
            Document doc = docMap.get(docId);
            if (doc != null) result.add(doc);
        }
        return result;
    }

    /** 学科下文档 ID 列表（生成器/统计用，内部方法不重复鉴权） */
    @Transactional(readOnly = true)
    public List<Long> listDocumentIds(Long subjectId) {
        return listLinks(subjectId).stream().map(SubjectDocument::getDocumentId).toList();
    }

    /** 学科下文档的 Milvus UUID 列表（跨文档向量检索用） */
    @Transactional(readOnly = true)
    public List<String> listDocumentUuids(Long subjectId) {
        List<Long> docIds = listDocumentIds(subjectId);
        if (docIds.isEmpty()) return List.of();
        return documentMapper.selectBatchIds(docIds).stream()
                .map(Document::getDocumentId)
                .filter(uuid -> uuid != null && !uuid.isBlank())
                .toList();
    }

    /** 新文档自动挂载到用户默认空间（不存在则创建）。供 DocumentService.create 调用。 */
    @Transactional
    public void attachToDefaultSpace(Long userId, Long documentId) {
        Subject defaultSubject = subjectMapper.selectOne(new LambdaQueryWrapper<Subject>()
                .eq(Subject::getUserId, userId)
                .eq(Subject::getIsDefault, 1)
                .last("LIMIT 1"));
        if (defaultSubject == null) {
            defaultSubject = Subject.builder()
                    .userId(userId).name("默认空间").isDefault(1).status("ACTIVE")
                    .createdAt(LocalDateTime.now()).build();
            subjectMapper.insert(defaultSubject);
            log.info("默认空间已创建: id={}, userId={}", defaultSubject.getId(), userId);
        }
        Long count = subjectDocumentMapper.selectCount(new LambdaQueryWrapper<SubjectDocument>()
                .eq(SubjectDocument::getSubjectId, defaultSubject.getId())
                .eq(SubjectDocument::getDocumentId, documentId));
        if (count == null || count == 0) {
            subjectDocumentMapper.insert(SubjectDocument.builder()
                    .subjectId(defaultSubject.getId()).documentId(documentId)
                    .sortOrder(0).addedAt(LocalDateTime.now()).build());
        }
    }

    // ═══════ 内部工具 ═══════

    private List<SubjectDocument> listLinks(Long subjectId) {
        return subjectDocumentMapper.selectList(new LambdaQueryWrapper<SubjectDocument>()
                .eq(SubjectDocument::getSubjectId, subjectId)
                .orderByAsc(SubjectDocument::getSortOrder)
                .orderByAsc(SubjectDocument::getAddedAt));
    }

    private int countDocuments(Long subjectId) {
        Long count = subjectDocumentMapper.selectCount(new LambdaQueryWrapper<SubjectDocument>()
                .eq(SubjectDocument::getSubjectId, subjectId));
        return count == null ? 0 : count.intValue();
    }

    private LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDate.parse(value.trim());
        } catch (Exception e) {
            throw new IllegalArgumentException("目标考试日期格式应为 yyyy-MM-dd: " + value);
        }
    }

    private SubjectResponse toResponse(Subject s, int documentCount) {
        return SubjectResponse.builder()
                .id(s.getId())
                .name(s.getName())
                .description(s.getDescription())
                .color(s.getColor())
                .targetExamDate(s.getTargetExamDate())
                .status(s.getStatus())
                .isDefault(Integer.valueOf(1).equals(s.getIsDefault()))
                .documentCount(documentCount)
                .createdAt(s.getCreatedAt())
                .build();
    }
}
