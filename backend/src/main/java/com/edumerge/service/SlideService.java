package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.Document;
import com.edumerge.entity.Slide;
import com.edumerge.entity.SlidePage;
import com.edumerge.mapper.SlideMapper;
import com.edumerge.mapper.SlidePageMapper;
import com.edumerge.security.SecurityUtils;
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

/**
 * 演示文稿业务服务 — CRUD + 页管理 + 归属校验
 *
 * 生成链路(AiSlideGenerator)在 Phase B 接入, 本类先提供数据层骨架。
 */
@Slf4j
@Service
public class SlideService {

    /** 文稿状态 */
    public static final String STATUS_GENERATING = "GENERATING";
    public static final String STATUS_COMPLETE = "COMPLETE";
    public static final String STATUS_PARTIAL = "PARTIAL";
    public static final String STATUS_FAILED = "FAILED";
    /** 页状态 */
    public static final String PAGE_STATUS_COMPLETE = "COMPLETE";
    public static final String PAGE_STATUS_FAILED = "FAILED";

    private final SlideMapper slideMapper;
    private final SlidePageMapper slidePageMapper;
    private final DocumentService documentService;

    @Autowired
    public SlideService(SlideMapper slideMapper,
                        SlidePageMapper slidePageMapper,
                        DocumentService documentService) {
        this.slideMapper = slideMapper;
        this.slidePageMapper = slidePageMapper;
        this.documentService = documentService;
    }

    // ═══════ 文稿 CRUD ═══════

    /** 创建文稿记录(初始 GENERATING 状态), 返回带 id 的实体 */
    @Transactional
    public Slide create(Long docId, Long userId, Long sectionId, String title, Long deckId,
                        String studyMode, String examTrack) {
        Slide slide = Slide.builder()
                .docId(docId)
                .userId(userId)
                .sectionId(sectionId)
                .title(title)
                .deckId(deckId)
                .status(STATUS_GENERATING)
                .totalPages(0)
                .studyMode(studyMode)
                .examTrack(examTrack)
                .quotaCost(0)
                .build();
        slideMapper.insert(slide);
        log.info("演示文稿记录已创建: id={}, docId={}, title={}", slide.getId(), docId, title);
        return slide;
    }

    @Transactional(readOnly = true)
    public Slide getSlideById(Long slideId) {
        return slideMapper.selectById(slideId);
    }

    @Transactional(readOnly = true)
    public List<Slide> listByDocId(Long docId) {
        return slideMapper.selectList(
                new LambdaQueryWrapper<Slide>()
                        .eq(Slide::getDocId, docId)
                        .orderByDesc(Slide::getCreatedAt));
    }

    @Transactional
    public void updateStatus(Long slideId, String status) {
        Slide slide = new Slide();
        slide.setId(slideId);
        slide.setStatus(status);
        slideMapper.updateById(slide);
    }

    @Transactional
    public void updateTotalPages(Long slideId, int totalPages, int quotaCost) {
        Slide slide = new Slide();
        slide.setId(slideId);
        slide.setTotalPages(totalPages);
        slide.setQuotaCost(quotaCost);
        slideMapper.updateById(slide);
    }

    /**
     * 删除文稿(级联逻辑删除全部页)
     */
    @Transactional
    public void deleteSlide(Long slideId) {
        verifyOwnership(slideId);
        slidePageMapper.delete(
                new LambdaQueryWrapper<SlidePage>()
                        .eq(SlidePage::getSlideId, slideId));
        slideMapper.deleteById(slideId);
        log.info("演示文稿已删除: slideId={}", slideId);
    }

    // ═══════ 页管理 ═══════

    /** 新增一页(Phase B 生成器逐页落库) */
    @Transactional
    public SlidePage addPage(Long slideId, int pageIndex, String pageTitle,
                             String htmlContent, String animMarkers) {
        SlidePage page = SlidePage.builder()
                .slideId(slideId)
                .pageIndex(pageIndex)
                .pageTitle(pageTitle)
                .htmlContent(htmlContent)
                .animMarkers(animMarkers)
                .status(PAGE_STATUS_COMPLETE)
                .build();
        slidePageMapper.insert(page);
        return page;
    }

    /** 标记某页失败(支持单页重试) */
    @Transactional
    public void markPageFailed(Long slideId, int pageIndex, String errorMsg) {
        slidePageMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SlidePage>()
                        .eq(SlidePage::getSlideId, slideId)
                        .eq(SlidePage::getPageIndex, pageIndex)
                        .set(SlidePage::getStatus, PAGE_STATUS_FAILED)
                        .set(SlidePage::getErrorMsg, errorMsg != null && errorMsg.length() > 500
                                ? errorMsg.substring(0, 500) : errorMsg));
    }

    @Transactional(readOnly = true)
    public SlidePage getPageHtml(Long slideId, int pageIndex) {
        return slidePageMapper.selectOne(
                new LambdaQueryWrapper<SlidePage>()
                        .eq(SlidePage::getSlideId, slideId)
                        .eq(SlidePage::getPageIndex, pageIndex)
                        .last("LIMIT 1"));
    }

    @Transactional(readOnly = true)
    public List<SlidePage> listFailedPages(Long slideId) {
        return slidePageMapper.selectList(
                new LambdaQueryWrapper<SlidePage>()
                        .eq(SlidePage::getSlideId, slideId)
                        .eq(SlidePage::getStatus, PAGE_STATUS_FAILED)
                        .orderByAsc(SlidePage::getPageIndex));
    }

    // ═══════ 归属校验 ═══════

    /**
     * 校验当前用户是否拥有该文稿所属文档
     */
    public void verifyOwnership(Long slideId) {
        Slide slide = getSlideById(slideId);
        if (slide == null) {
            throw new IllegalArgumentException("演示文稿不存在: " + slideId);
        }
        Long userId = SecurityUtils.getCurrentUserId();
        Document doc = documentService.getById(slide.getDocId());
        if (doc == null || !doc.getUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权操作此演示文稿");
        }
    }

    // ═══════ 数据转换 ═══════

    /**
     * 文稿详情: 元数据 + 页列表(不含 html 全文, 单页按需拉取)
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getDetail(Long slideId) {
        verifyOwnership(slideId);
        Slide slide = getSlideById(slideId);
        List<SlidePage> pages = slidePageMapper.selectList(
                new LambdaQueryWrapper<SlidePage>()
                        .eq(SlidePage::getSlideId, slideId)
                        .orderByAsc(SlidePage::getPageIndex));

        List<Map<String, Object>> pageList = new ArrayList<>();
        for (SlidePage p : pages) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("pageIndex", p.getPageIndex());
            item.put("pageTitle", p.getPageTitle());
            item.put("status", p.getStatus());
            item.put("errorMsg", p.getErrorMsg());
            if (p.getAnimMarkers() != null) item.put("animMarkers", p.getAnimMarkers());
            pageList.add(item);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", slide.getId());
        data.put("docId", slide.getDocId());
        data.put("sectionId", slide.getSectionId());
        data.put("title", slide.getTitle());
        data.put("status", slide.getStatus());
        data.put("totalPages", slide.getTotalPages());
        data.put("studyMode", slide.getStudyMode());
        data.put("examTrack", slide.getExamTrack());
        data.put("createdAt", slide.getCreatedAt() != null ? slide.getCreatedAt().toString() : null);
        data.put("pages", pageList);
        return data;
    }
}
