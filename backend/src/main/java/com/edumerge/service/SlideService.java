package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.edumerge.ai.AiSlideGenerator;
import com.edumerge.common.exception.PreconditionFailedException;
import com.edumerge.entity.Document;
import com.edumerge.entity.Slide;
import com.edumerge.entity.SlidePage;
import com.edumerge.mapper.SlideMapper;
import com.edumerge.mapper.SlidePageMapper;
import com.edumerge.security.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 演示文稿业务服务 — CRUD + 页管理 + 归属校验 + 流式生成编排
 *
 * 生成链路: 大纲预生成 → 逐页生成(每页一次 LLM) → 落库 → 状态机(COMPLETE/PARTIAL/FAILED)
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
    private final AiSlideGenerator slideGenerator;

    @Autowired
    public SlideService(SlideMapper slideMapper,
                        SlidePageMapper slidePageMapper,
                        DocumentService documentService,
                        AiSlideGenerator slideGenerator) {
        this.slideMapper = slideMapper;
        this.slidePageMapper = slidePageMapper;
        this.documentService = documentService;
        this.slideGenerator = slideGenerator;
    }

    /** 单页生成事件(供 SSE 推送) */
    public record SlidePageEvent(int pageIndex, String title, boolean ok, String error) {}

    /** 大纲事件(含 slideId, 供生成中预览) */
    public record SlideOutlineEvent(long slideId, List<AiSlideGenerator.OutlineItem> pages) {}

    // ═══════ 文稿 CRUD ═══════

    /** 创建文稿记录(初始 GENERATING 状态), 返回带 id 的实体; 存储生成参数供重生成/重试 */
    @Transactional
    public Slide create(Long docId, Long userId, Long sectionId, String title, Long deckId,
                        String studyMode, String examTrack,
                        String sectionContext, Integer startChunk, Integer endChunk) {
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
                .sectionContext(sectionContext)
                .startChunk(startChunk)
                .endChunk(endChunk)
                .quotaCost(0)
                .build();
        slideMapper.insert(slide);
        log.info("演示文稿记录已创建: id={}, docId={}, title={}", slide.getId(), docId, title);
        return slide;
    }

    /** 重命名文稿 */
    @Transactional
    public void renameSlide(Long slideId, String title) {
        verifyOwnership(slideId);
        if (title == null || title.isBlank()) throw new IllegalArgumentException("标题不能为空");
        Slide slide = new Slide();
        slide.setId(slideId);
        slide.setTitle(title.trim());
        slideMapper.updateById(slide);
    }

    /** 已生成页数(用于生成中预览判断) — 仅统计 COMPLETE 页, 全 FAILED 时收尾应判 FAILED 而非 PARTIAL */
    @Transactional(readOnly = true)
    public long countGeneratedPages(Long slideId) {
        return slidePageMapper.selectCount(
                new LambdaQueryWrapper<SlidePage>()
                        .eq(SlidePage::getSlideId, slideId)
                        .eq(SlidePage::getStatus, PAGE_STATUS_COMPLETE));
    }

    /** 生成中断/异常时收尾: 有已生成页则 PARTIAL, 否则 FAILED(避免状态停留 GENERATING) */
    @Transactional
    public void finalizeInterrupted(Long slideId) {
        Slide slide = getSlideById(slideId);
        if (slide == null || !STATUS_GENERATING.equals(slide.getStatus())) return;
        long ok = countGeneratedPages(slideId);
        updateStatus(slideId, ok > 0 ? STATUS_PARTIAL : STATUS_FAILED);
        log.warn("演示文稿生成中断收尾: slideId={}, 已生成页={}", slideId, ok);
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

    /** 新增一页(Phase B 生成器逐页落库) — 幂等 upsert, 并发重写最后者胜 */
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
        slidePageMapper.upsertPage(page);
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

    // ═══════ 流式生成编排(Phase D) ═══════

    /**
     * 流式生成演示文稿: 建主表 → 大纲 → 逐页生成落库 → 状态机。
     * 回调(onOutline/onPage)在生成线程内同步触发, 供 Controller 转发 SSE。
     *
     * @return 完成后的 Slide(带 status/totalPages)
     * 注意: 不包长事务(LLM 调用 30-60s 不应占用数据库连接), 内部写操作各自短事务
     */
    public Slide generateStreaming(Long docId, Long userId, Long sectionId, String title,
                                   String sectionContext, Integer startChunk, Integer endChunk,
                                   String studyMode, String examTrack,
                                   Consumer<SlideOutlineEvent> onOutline,
                                   Consumer<SlidePageEvent> onPage) {
        Document doc = documentService.getById(docId);
        if (doc == null || doc.getDocumentId() == null || doc.getDocumentId().isBlank()) {
            throw new PreconditionFailedException("文档不存在或未完成向量化");
        }
        String docUuid = doc.getDocumentId();

        Slide slide = create(docId, userId, sectionId,
                title != null && !title.isBlank() ? title.trim() : "讲解演示文稿",
                null, studyMode, examTrack, sectionContext, startChunk, endChunk);
        log.info("开始流式生成演示文稿: slideId={}, docId={}", slide.getId(), docId);

        // 上下文只构建一次, 大纲与所有页共享(避免每页重复检索, 提速 10-25s)
        String context = slideGenerator.buildContextOnce(docId, docUuid, sectionContext, startChunk, endChunk);

        List<AiSlideGenerator.OutlineItem> outline = slideGenerator.generateOutlineWithContext(context, studyMode, examTrack);
        if (onOutline != null) onOutline.accept(new SlideOutlineEvent(slide.getId(), outline));

        // 大纲确定后立即更新 totalPages, 使生成中前端可预览已生成页(progress 正确)
        updateTotalPages(slide.getId(), outline.size(), 0);

        // 批量生成(逐批回调式): 每批 2 页并行生成完立即落库+onPage → SSE 真流式
        int[] okCount = {0};
        int[] failCount = {0};
        slideGenerator.generatePagesStreaming(context, docId, docUuid, studyMode, examTrack, outline,
                r -> {
                    if (r.ok()) {
                        addPage(slide.getId(), r.pageIndex(), r.title(), r.html(), r.animMarkers());
                        okCount[0]++;
                    } else {
                        markPageFailed(slide.getId(), r.pageIndex(), r.error());
                        failCount[0]++;
                    }
                    if (onPage != null) onPage.accept(new SlidePageEvent(r.pageIndex(), r.title(), r.ok(), r.error()));
                    // 客户端已断开(SSE Broken pipe): Controller 的 onPage 回调抛 RuntimeException 中断生成循环
                });

        String status = failCount[0] == 0 ? STATUS_COMPLETE : (okCount[0] > 0 ? STATUS_PARTIAL : STATUS_FAILED);
        updateStatus(slide.getId(), status);
        updateTotalPages(slide.getId(), outline.size(), okCount[0]);
        slide.setStatus(status);
        slide.setTotalPages(outline.size());
        log.info("演示文稿生成结束: slideId={}, status={}, 成功={}, 失败={}", slide.getId(), status, okCount[0], failCount[0]);
        return slide;
    }

    /**
     * 重试失败页(支持单页续传)。
     * 需要调用方回传原始生成参数(slides 表不存上下文)。
     * 不包长事务, 理由同上。
     */
    /**
     * 重新生成页(重试失败页 / 重做任意页)。
     * 生成参数优先从 slides 表读取(生成时已存储), 调用方回传参数仅作为覆盖项。
     */
    public Map<String, Object> regeneratePages(Long slideId, Long userId,
                                               List<Integer> pageIndexes) {
        verifyOwnership(slideId);
        Slide slide = getSlideById(slideId);
        if (STATUS_GENERATING.equals(slide.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "文稿正在生成中，请稍后再试");
        }
        Document doc = documentService.getById(slide.getDocId());
        if (doc == null || doc.getDocumentId() == null || doc.getDocumentId().isBlank()) {
            throw new PreconditionFailedException("文档不存在或未完成向量化");
        }

        // 从存储的生成参数取(前端无需回传)
        String sectionContext = slide.getSectionContext();
        Integer startChunk = slide.getStartChunk();
        Integer endChunk = slide.getEndChunk();
        String studyMode = slide.getStudyMode();
        String examTrack = slide.getExamTrack();

        List<SlidePage> targets;
        if (pageIndexes != null && !pageIndexes.isEmpty()) {
            // 重做指定页(无论当前状态)
            targets = slidePageMapper.selectList(new LambdaQueryWrapper<SlidePage>()
                    .eq(SlidePage::getSlideId, slideId)
                    .in(SlidePage::getPageIndex, pageIndexes));
        } else {
            // 默认: 仅重试失败页
            targets = listFailedPages(slideId);
        }
        if (targets.isEmpty()) {
            return getDetail(slideId);
        }

        int okCount = 0;
        for (SlidePage p : targets) {
            AiSlideGenerator.PageResult r = slideGenerator.generatePage(
                    slide.getDocId(), doc.getDocumentId(), sectionContext, startChunk, endChunk,
                    studyMode, examTrack, p.getPageIndex(),
                    Math.max(slide.getTotalPages(), p.getPageIndex()), p.getPageTitle());
            if (r.ok()) {
                // 覆盖式重写: upsert 单条原子语句(替代旧"逻辑删除+插入"两段, 崩溃窗口与残行堆积消除)
                addPage(slideId, p.getPageIndex(), p.getPageTitle(), r.html(), r.animMarkers());
                okCount++;
            }
        }
        log.info("演示文稿重新生成: slideId={}, 目标页={}, 成功={}", slideId, targets.size(), okCount);

        // 重做页号可能超过原 total_pages(重做未落库的页), 同步刷新元数据
        int maxIndex = targets.stream().mapToInt(SlidePage::getPageIndex).max().orElse(0);
        int newTotal = Math.max(slide.getTotalPages(), maxIndex);
        updateTotalPages(slideId, newTotal, slide.getQuotaCost() + okCount);

        List<SlidePage> remainFailed = listFailedPages(slideId);
        int remain = remainFailed.size();
        String status = remain == 0 ? STATUS_COMPLETE : STATUS_PARTIAL;
        updateStatus(slideId, status);
        return getDetail(slideId);
    }

    // ═══════ 并发生成防护 ═══════

    /**
     * per-doc 生成锁: 防止同一文档并发多次 /slides/stream。
     * 内存锁仅单实例部署有效(本项目 docker-compose 单机); 多实例部署需升级为
     * Redis setIfAbsent("slide:gen:"+docId, ttl=20min) — RedisConfig 已有 RedisTemplate。
     */
    private final ConcurrentHashMap<Long, AtomicBoolean> generationLocks = new ConcurrentHashMap<>();

    /** 尝试获取文档的生成锁, 成功返回 true(仅一个生成任务可持有) */
    public boolean tryBeginGeneration(Long docId) {
        return generationLocks.computeIfAbsent(docId, k -> new AtomicBoolean(false))
                .compareAndSet(false, true);
    }

    /** 释放生成锁(幂等, 成功/异常/中断路径均须调用) */
    public void endGeneration(Long docId) {
        AtomicBoolean lock = generationLocks.get(docId);
        if (lock != null) lock.set(false);
    }

    /**
     * 兜底清扫: 每 5 分钟将 20 分钟以上仍 GENERATING 的文稿收尾(有 COMPLETE 页则 PARTIAL, 否则 FAILED)。
     * 正常生成全程 ≤10 分钟 + emitter 超时 600s, 20 分钟以上必为异常中断遗留(如 P0-1 的历史伤害)。
     */
    @Scheduled(fixedDelay = 300_000)
    public void sweepStaleGenerating() {
        List<Slide> stale = slideMapper.selectList(
                new LambdaQueryWrapper<Slide>()
                        .eq(Slide::getStatus, STATUS_GENERATING)
                        .lt(Slide::getUpdatedAt, LocalDateTime.now().minusMinutes(20)));
        for (Slide s : stale) {
            try {
                long ok = countGeneratedPages(s.getId());
                updateStatus(s.getId(), ok > 0 ? STATUS_PARTIAL : STATUS_FAILED);
                log.warn("定时清扫卡死文稿: slideId={}, 状态→{}", s.getId(), ok > 0 ? STATUS_PARTIAL : STATUS_FAILED);
            } catch (Exception e) {
                log.error("定时清扫失败: slideId={}", s.getId(), e);
            }
        }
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
        data.put("generatedCount", pageList.size());
        data.put("studyMode", slide.getStudyMode());
        data.put("examTrack", slide.getExamTrack());
        data.put("createdAt", slide.getCreatedAt() != null ? slide.getCreatedAt().toString() : null);
        data.put("pages", pageList);
        return data;
    }
}
