package com.edumerge.service;

import com.edumerge.ai.LectureGenerator;
import com.edumerge.entity.Document;
import com.edumerge.entity.Lecture;
import com.edumerge.entity.LectureScene;
import com.edumerge.entity.User;
import com.edumerge.mapper.LectureMapper;
import com.edumerge.mapper.LectureSceneMapper;
import com.edumerge.mapper.UserMapper;
import com.edumerge.security.AuthUser;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LectureServiceTest {

    @Mock private LectureMapper lectureMapper;
    @Mock private LectureSceneMapper sceneMapper;
    @Mock private DocumentService documentService;
    @Mock private LectureGenerator lectureGenerator;
    @Mock private ObjectMapper objectMapper;
    @Mock private RedisTemplate<String, Object> redisTemplate;
    @Mock private UserMapper userMapper;

    @InjectMocks
    private LectureService lectureService;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        new AuthUser(1L, "testuser", "USER"), null, List.of()));
        ReflectionTestUtils.setField(lectureService, "dailyQuota", 5);
    }

    @Test
    void generateStreaming_resumesOnlyMissingScenes() throws Exception {
        Lecture lecture = Lecture.builder()
                .id(1L).docId(10L).userId(1L)
                .status(LectureService.STATUS_PARTIAL)
                .totalScenes(2)
                .outlineJson("OUTLINE")
                .build();
        when(lectureMapper.selectById(1L)).thenReturn(lecture);
        when(lectureMapper.updateById(any(Lecture.class))).thenAnswer(invocation -> {
            Lecture update = invocation.getArgument(0);
            if (update.getId().equals(lecture.getId())) {
                if (update.getStatus() != null) lecture.setStatus(update.getStatus());
                if (update.getTotalScenes() != null) lecture.setTotalScenes(update.getTotalScenes());
            }
            return 1;
        });
        when(documentService.getById(10L)).thenReturn(
                Document.builder().id(10L).documentId("uuid").userId(1L).build());

        List<Map<String, Object>> outline = List.of(
                Map.of("no", 1, "title", "场景一", "role", "hook", "template", "hook",
                        "durationSec", 45, "keyPoint", "k"),
                Map.of("no", 2, "title", "场景二", "role", "concept", "template", "concept",
                        "durationSec", 45, "keyPoint", "k"));
        when(objectMapper.readValue(anyString(), any(TypeReference.class))).thenAnswer(invocation -> {
            String json = invocation.getArgument(0);
            if ("OUTLINE".equals(json)) return outline;
            if ("{}".equals(json)) return Map.of();
            return List.of();
        });

        LectureScene existing = LectureScene.builder()
                .sceneNo(1).title("场景一").role("hook").template("hook").durationSec(45)
                .visualJson("{}").narrationJson("[]").sourceRefsJson("[]")
                .status(LectureService.SCENE_STATUS_COMPLETE)
                .build();
        when(sceneMapper.selectOne(any())).thenReturn(existing, null);
        when(lectureGenerator.generateScene(
                anyLong(), anyString(), isNull(), isNull(), isNull(), isNull(), isNull(),
                anyInt(), anyInt(), any(LectureGenerator.OutlineItem.class)))
                .thenReturn(new LectureGenerator.SceneResult(
                        2, "场景二", "concept", "concept", 45,
                        "{}", "[]", "[]", null));

        List<Integer> events = new java.util.ArrayList<>();
        Lecture result = lectureService.generateStreaming(1L, evt -> events.add(evt.sceneNo()));

        verify(lectureGenerator, times(1)).generateScene(
                anyLong(), anyString(), isNull(), isNull(), isNull(), isNull(), isNull(),
                anyInt(), anyInt(), any(LectureGenerator.OutlineItem.class));
        verify(sceneMapper, times(1)).upsertScene(any(LectureScene.class));
        assertEquals(List.of(1, 2), events);
        assertEquals(LectureService.STATUS_COMPLETE, result.getStatus());
    }

    @Test
    void createDraft_persistsExamTrackAndForwardsToGenerator() {
        Document doc = Document.builder().id(10L).documentId("uuid").userId(1L).title("教材").build();
        when(documentService.getById(10L)).thenReturn(doc);
        List<LectureGenerator.OutlineItem> outline = List.of(
                new LectureGenerator.OutlineItem(1, "概念", "concept", "concept", 45, "k"));
        when(lectureGenerator.generateOutline(
                anyLong(), anyString(), anyString(), anyInt(), anyInt(), anyInt(),
                anyString(), anyString()))
                .thenReturn(outline);

        Lecture created = lectureService.createDraft(
                10L, "Title", List.of("s1"), "range", "ctx", 1, 2, 10, "EXAM", "KAOGONG_XINGCE");

        verify(lectureGenerator).generateOutline(
                anyLong(), anyString(), anyString(), anyInt(), anyInt(), anyInt(),
                eq("EXAM"), eq("KAOGONG_XINGCE"));
        assertEquals("EXAM", created.getTone());
        assertEquals("KAOGONG_XINGCE", created.getExamTrack());
    }

    @Test
    void quota_allowsWithinLimitAndBlocksAfterLimit() {
        @SuppressWarnings("unchecked")
        ValueOperations<String, Object> ops = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);

        when(ops.increment(anyString())).thenReturn(1L);
        assertTrue(lectureService.tryConsumeGenerationQuota(1L));
        verify(redisTemplate).expire(anyString(), anyLong(), any(TimeUnit.class));

        when(ops.increment(anyString())).thenReturn(6L);
        assertFalse(lectureService.tryConsumeGenerationQuota(1L));
    }

    @Test
    void redisLock_acquiresAndReleasesOnlyOwnToken() {
        @SuppressWarnings("unchecked")
        ValueOperations<String, Object> ops = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        ArgumentCaptor<String> tokenCaptor = ArgumentCaptor.forClass(String.class);

        when(ops.setIfAbsent(anyString(), tokenCaptor.capture(), eq(45L), any(TimeUnit.class)))
                .thenReturn(true);
        assertTrue(lectureService.tryBeginGeneration(10L));

        String token = tokenCaptor.getValue();
        assertNotNull(token);
        when(ops.get(anyString())).thenReturn(token);
        lectureService.endGeneration(10L);

        verify(redisTemplate).delete(anyString());
    }

    @Test
    void redisLock_rejectsSecondAcquireWhileHeld() {
        @SuppressWarnings("unchecked")
        ValueOperations<String, Object> ops = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        ArgumentCaptor<String> tokenCaptor = ArgumentCaptor.forClass(String.class);

        when(ops.setIfAbsent(anyString(), tokenCaptor.capture(), eq(45L), any(TimeUnit.class)))
                .thenReturn(true, false);
        assertTrue(lectureService.tryBeginGeneration(10L));
        assertFalse(lectureService.tryBeginGeneration(10L));

        String token = tokenCaptor.getAllValues().get(0);
        when(ops.get(anyString())).thenReturn(token);
        lectureService.endGeneration(10L);
        verify(redisTemplate).delete(anyString());
    }

    @Test
    void redisLock_doesNotReleaseOtherOwnersToken() {
        @SuppressWarnings("unchecked")
        ValueOperations<String, Object> ops = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        ArgumentCaptor<String> tokenCaptor = ArgumentCaptor.forClass(String.class);

        when(ops.setIfAbsent(anyString(), tokenCaptor.capture(), eq(45L), any(TimeUnit.class)))
                .thenReturn(true);
        assertTrue(lectureService.tryBeginGeneration(10L));

        when(ops.get(anyString())).thenReturn("stale-other-owner-token");
        lectureService.endGeneration(10L);

        verify(redisTemplate, never()).delete(anyString());
    }

    @Test
    void quotaLimit_updateTakesEffectImmediately() {
        @SuppressWarnings("unchecked")
        ValueOperations<String, Object> ops = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenReturn(3L, 8L);

        lectureService.updateQuotaLimit(1L, 8);
        Map<String, Object> quota = lectureService.getQuota(1L);

        assertEquals(8, quota.get("limit"));
        assertEquals(3L, quota.get("used"));
        assertEquals(5L, quota.get("remaining"));
        verify(ops).set(startsWith("lecture:quota:limit:user:"), eq(8));
    }

    @Test
    void listQuotaUsers_includesUsageAndLimit() {
        User user = User.builder().id(1L).username("testuser").displayName("Test").build();
        when(userMapper.selectList(any())).thenReturn(List.of(user));
        @SuppressWarnings("unchecked")
        ValueOperations<String, Object> ops = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenReturn(3L, null);

        List<Map<String, Object>> result = lectureService.listQuotaUsers();

        assertEquals(1, result.size());
        assertEquals(1L, result.get(0).get("userId"));
        assertEquals(3L, result.get(0).get("used"));
        assertEquals(5, result.get(0).get("limit"));
        assertEquals(2L, result.get(0).get("remaining"));
    }
}
