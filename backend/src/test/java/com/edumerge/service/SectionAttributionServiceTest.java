package com.edumerge.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SectionAttributionServiceTest {
    private final SectionAttributionService service = new SectionAttributionService(null, null, null, null, new ObjectMapper());
    private static final String OUTLINE = """
            {"sections":[{"id":"s1","title":"概率","startChunk":0,"endChunk":4,
              "children":[{"id":"s1-1","title":"条件概率","startChunk":0,"endChunk":1}]},
              {"id":"s2","title":"方差","startChunk":5,"endChunk":8}]}
            """;

    @Test
    void singleChapterUsesStoredIdAndMatchingRange() {
        assertEquals("s1-1", service.resolveSection(OUTLINE, "s1-1 条件概率", 0, 1));
        assertEquals("s2", service.resolveSection(OUTLINE, "s2 方差", 5, 8));
    }

    @Test
    void multiChapterAndWholeBookAreNotMisattributed() {
        assertNull(service.resolveSection(OUTLINE, "s1 概率; s2 方差", 0, 8));
        assertNull(service.resolveSection(OUTLINE, "", null, null));
        assertNull(service.resolveSection(OUTLINE, null, null, null));
    }

    @Test
    void unknownIdsMismatchedRangeAndBrokenJsonAreUnmapped() {
        assertNull(service.resolveSection(OUTLINE, "other 不存在", 0, 1));
        assertNull(service.resolveSection(OUTLINE, "s1-1 条件概率", 0, 4));
        assertNull(service.resolveSection("not-json", "s1 概率", 0, 4));
        assertNull(service.resolveSection("null", "s1 概率", 0, 4));
    }

    @Test
    void duplicateOutlineIdsAreAmbiguous() {
        assertNull(service.resolveSection("{\"sections\":[{\"id\":\"s1\"},{\"id\":\"s1\"}]}", "s1 概率", null, null));
    }
}
