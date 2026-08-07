package com.edumerge.service;

import com.edumerge.ai.AiSlideGenerator;
import com.edumerge.entity.Document;
import com.edumerge.entity.Slide;
import com.edumerge.entity.SlidePage;
import com.edumerge.mapper.SlideMapper;
import com.edumerge.mapper.SlidePageMapper;
import com.edumerge.security.AuthUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * SlideService 单元测试 — 逐批落库(伪流式回归)/中断传播/upsert 重写/元数据刷新/收尾判定/生成锁
 */
@ExtendWith(MockitoExtension.class)
class SlideServiceTest {

    @Mock
    private SlideMapper slideMapper;
    @Mock
    private SlidePageMapper slidePageMapper;
    @Mock
    private DocumentService documentService;
    @Mock
    private AiSlideGenerator slideGenerator;

    @InjectMocks
    private SlideService slideService;

    private static final Long USER_ID = 1L;
    private static final Long DOC_ID = 10L;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        new AuthUser(USER_ID, "testuser", "USER"), null,
                        List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private Slide mockSlide(Long id, String status, int totalPages, int quotaCost) {
        return Slide.builder()
                .id(id)
                .docId(DOC_ID)
                .userId(USER_ID)
                .title("测试文稿")
                .status(status)
                .totalPages(totalPages)
                .quotaCost(quotaCost)
                .build();
    }

    private void mockOwnership(Slide slide) {
        when(slideMapper.selectById(slide.getId())).thenReturn(slide);
        when(documentService.getById(DOC_ID)).thenReturn(Document.builder()
                .id(1L).documentId("test-uuid").userId(USER_ID).build());
    }

    // ═══════ 流式生成: 逐批落库 ═══════

    @Test
    void generateStreaming_persistsAndNotifiesPerBatch() {
        when(documentService.getById(DOC_ID)).thenReturn(Document.builder()
                .id(1L).documentId("test-uuid").userId(USER_ID).build());
        when(slideMapper.insert(any(Slide.class))).thenAnswer(inv -> {
            inv.<Slide>getArgument(0).setId(99L); // create() 后需要 id
            return 1;
        });
        when(slideGenerator.buildContextOnce(anyLong(), anyString(), isNull(), isNull(), isNull()))
                .thenReturn("共享上下文");
        List<AiSlideGenerator.OutlineItem> outline = List.of(
                new AiSlideGenerator.OutlineItem(1, "页一"),
                new AiSlideGenerator.OutlineItem(2, "页二"),
                new AiSlideGenerator.OutlineItem(3, "页三"));
        when(slideGenerator.generateOutlineWithContext(anyString(), isNull(), isNull())).thenReturn(outline);

        // 模拟逐批回调: 3 页全部成功
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Consumer<AiSlideGenerator.PageResult> sink =
                    inv.getArgument(6);
            sink.accept(new AiSlideGenerator.PageResult(1, "页一", "<h2>页一</h2>", null, null));
            sink.accept(new AiSlideGenerator.PageResult(2, "页二", "<h2>页二</h2>", null, null));
            sink.accept(new AiSlideGenerator.PageResult(3, "页三", "<h2>页三</h2>", null, null));
            return null;
        }).when(slideGenerator).generatePagesStreaming(
                anyString(), anyLong(), anyString(), isNull(), isNull(), anyList(), any());

        List<Integer> onPageNos = new ArrayList<>();
        Slide result = slideService.generateStreaming(
                DOC_ID, USER_ID, null, "标题", null, null, null, null, null,
                evt -> {}, evt -> onPageNos.add(evt.pageIndex()));

        // 每批回调即落库: upsert 3 次 + onPage 3 次(顺序保持)
        verify(slidePageMapper, times(3)).upsertPage(any(SlidePage.class));
        // markPageFailed 未触发: 无失败页(内部走 slidePageMapper.update(null, wrapper))
        verify(slidePageMapper, never()).update(isNull(), any());
        assertEquals(List.of(1, 2, 3), onPageNos);
        assertEquals(SlideService.STATUS_COMPLETE, result.getStatus());
        // updateTotalPages(大纲后) + updateStatus + updateTotalPages(结束) 共 3 次
        // (updateById(T) 与 updateById(Collection) 重载冲突, 用 captor 消歧)
        org.mockito.ArgumentCaptor<Slide> captor = org.mockito.ArgumentCaptor.forClass(Slide.class);
        verify(slideMapper, times(3)).updateById(captor.capture());
        assertTrue(captor.getAllValues().stream().anyMatch(s -> s.getStatus() != null));
    }

    @Test
    void generateStreaming_callbackThrows_propagatesAndInterrupts() {
        when(documentService.getById(DOC_ID)).thenReturn(Document.builder()
                .id(1L).documentId("test-uuid").userId(USER_ID).build());
        when(slideMapper.insert(any(Slide.class))).thenAnswer(inv -> {
            inv.<Slide>getArgument(0).setId(99L);
            return 1;
        });
        when(slideGenerator.buildContextOnce(anyLong(), anyString(), isNull(), isNull(), isNull()))
                .thenReturn("共享上下文");
        List<AiSlideGenerator.OutlineItem> outline = List.of(
                new AiSlideGenerator.OutlineItem(1, "页一"),
                new AiSlideGenerator.OutlineItem(2, "页二"));
        when(slideGenerator.generateOutlineWithContext(anyString(), isNull(), isNull())).thenReturn(outline);

        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Consumer<AiSlideGenerator.PageResult> sink =
                    inv.getArgument(6);
            sink.accept(new AiSlideGenerator.PageResult(1, "页一", "<h2>页一</h2>", null, null));
            return null;
        }).when(slideGenerator).generatePagesStreaming(
                anyString(), anyLong(), anyString(), isNull(), isNull(), anyList(), any());

        // Controller 的 onPage 回调在客户端断开时抛异常 → 必须向上传播(否则收尾无法触发)
        RuntimeException boom = new RuntimeException("client disconnected");
        assertThrows(RuntimeException.class, () -> slideService.generateStreaming(
                DOC_ID, USER_ID, null, null, null, null, null, null, null,
                evt -> {}, evt -> { throw boom; }));
    }

    // ═══════ regeneratePages: upsert 覆盖 + 元数据刷新 ═══════

    @Test
    void regeneratePages_usesUpsertWithoutDelete() {
        Slide slide = mockSlide(5L, SlideService.STATUS_PARTIAL, 8, 6);
        mockOwnership(slide);
        SlidePage failed = SlidePage.builder()
                .slideId(5L).pageIndex(3).pageTitle("页三").status(SlideService.PAGE_STATUS_FAILED).build();
        when(slidePageMapper.selectList(any())).thenReturn(List.of(failed));
        when(slideGenerator.generatePage(anyLong(), anyString(), isNull(), isNull(), isNull(),
                isNull(), isNull(), anyInt(), anyInt(), anyString()))
                .thenReturn(new AiSlideGenerator.PageResult(3, "页三", "<h2>页三</h2>", null, null));

        slideService.regeneratePages(5L, USER_ID, null);

        // 覆盖式重写: upsert 而非 delete+insert(原子, 无崩溃窗口/残行)
        verify(slidePageMapper, times(1)).upsertPage(any(SlidePage.class));
        verify(slidePageMapper, never()).delete(any());
    }

    @Test
    void regeneratePages_pageBeyondTotal_updatesMetadata() {
        Slide slide = mockSlide(6L, SlideService.STATUS_COMPLETE, 8, 8);
        mockOwnership(slide);
        SlidePage redo = SlidePage.builder()
                .slideId(6L).pageIndex(9).pageTitle("页九").status(SlideService.PAGE_STATUS_COMPLETE).build();
        when(slidePageMapper.selectList(any())).thenReturn(List.of(redo));
        when(slideGenerator.generatePage(anyLong(), anyString(), isNull(), isNull(), isNull(),
                isNull(), isNull(), anyInt(), anyInt(), anyString()))
                .thenReturn(new AiSlideGenerator.PageResult(9, "页九", "<h2>页九</h2>", null, null));

        slideService.regeneratePages(6L, USER_ID, List.of(9));

        // 重做页号 > totalPages: total_pages 与 quota_cost 一并刷新
        org.mockito.ArgumentCaptor<Slide> captor = org.mockito.ArgumentCaptor.forClass(Slide.class);
        verify(slideMapper, atLeastOnce()).updateById(captor.capture());
        assertTrue(captor.getAllValues().stream().anyMatch(s ->
                s.getTotalPages() != null && s.getTotalPages() == 9
                        && s.getQuotaCost() != null && s.getQuotaCost() == 9));
    }

    // ═══════ 收尾判定 ═══════

    @Test
    void finalizeInterrupted_allPagesFailed_marksFailed() {
        Slide slide = mockSlide(7L, SlideService.STATUS_GENERATING, 8, 0);
        when(slideMapper.selectById(7L)).thenReturn(slide);
        // 无 COMPLETE 页(全 FAILED) → 判 FAILED 而非 PARTIAL
        when(slidePageMapper.selectCount(any())).thenReturn(0L);

        slideService.finalizeInterrupted(7L);

        org.mockito.ArgumentCaptor<Slide> captor = org.mockito.ArgumentCaptor.forClass(Slide.class);
        verify(slideMapper).updateById(captor.capture());
        assertTrue(captor.getAllValues().stream()
                .anyMatch(s -> SlideService.STATUS_FAILED.equals(s.getStatus())));
    }

    @Test
    void finalizeInterrupted_someComplete_marksPartial() {
        Slide slide = mockSlide(8L, SlideService.STATUS_GENERATING, 8, 0);
        when(slideMapper.selectById(8L)).thenReturn(slide);
        when(slidePageMapper.selectCount(any())).thenReturn(2L);

        slideService.finalizeInterrupted(8L);

        org.mockito.ArgumentCaptor<Slide> captor = org.mockito.ArgumentCaptor.forClass(Slide.class);
        verify(slideMapper).updateById(captor.capture());
        assertTrue(captor.getAllValues().stream()
                .anyMatch(s -> SlideService.STATUS_PARTIAL.equals(s.getStatus())));
    }

    // ═══════ 并发生成锁 ═══════

    @Test
    void generationLock_exclusiveUntilReleased() {
        assertTrue(slideService.tryBeginGeneration(DOC_ID));
        assertFalse(slideService.tryBeginGeneration(DOC_ID)); // 并发第二次被拒
        slideService.endGeneration(DOC_ID);
        assertTrue(slideService.tryBeginGeneration(DOC_ID)); // 释放后可再取
        slideService.endGeneration(DOC_ID);
    }
}
