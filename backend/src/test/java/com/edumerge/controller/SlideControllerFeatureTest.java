package com.edumerge.controller;

import com.edumerge.service.DocumentService;
import com.edumerge.service.SlideService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.concurrent.ExecutorService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SlideControllerFeatureTest {
    @Test
    void frozenFeatureCannotSpendTokensViaRetry() {
        SlideService slides = mock(SlideService.class);
        SlideController controller = new SlideController(slides, mock(DocumentService.class), mock(ExecutorService.class));
        ReflectionTestUtils.setField(controller, "slidesEnabled", false);

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> controller.retry(7L, null));

        assertEquals(403, error.getStatusCode().value());
        verify(slides).verifyOwnership(7L);
        verify(slides, never()).regeneratePages(any(), any(), any());
    }

    @Test
    void frozenFeatureRetainsReadAccessToOwnedHistoricalAssets() {
        SlideService slides = mock(SlideService.class);
        SlideController controller = new SlideController(slides, mock(DocumentService.class), mock(ExecutorService.class));
        ReflectionTestUtils.setField(controller, "slidesEnabled", false);
        when(slides.getDetail(7L)).thenReturn(Map.of("id", 7L, "status", "COMPLETE"));

        assertEquals("COMPLETE", controller.getSlideDetail(7L).getData().get("status"));
        verify(slides).getDetail(7L);
    }
}
