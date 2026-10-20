package com.edumerge.ai;

import com.edumerge.entity.DocumentChunk;
import com.edumerge.entity.Quiz;
import com.edumerge.mapper.DocumentChunkMapper;
import com.edumerge.mapper.DocumentMapper;
import com.edumerge.mapper.QuizMapper;
import com.edumerge.service.CardDeckService;
import com.edumerge.store.MilvusEmbeddingStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.embedding.EmbeddingModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 错题变式生成器单测（LLM / 向量库 / 数据库全部 mock）。
 * 证明：上下文只来自原章节范围或原题片段（不做全文检索）、题型与章节继承、题型不符即丢弃。
 */
@ExtendWith(MockitoExtension.class)
class AiQuizGeneratorVariantTest {

    @Mock private ChatModel chatModel;
    @Mock private QuizMapper quizMapper;
    @Mock private CardDeckService cardDeckService;
    @Mock private EmbeddingModel embeddingModel;
    @Mock private MilvusEmbeddingStore embeddingStore;
    @Mock private DocumentChunkMapper documentChunkMapper;
    @Mock private DocumentMapper documentMapper;

    @InjectMocks
    private AiQuizGenerator generator;

    private static final String MULTI_JSON = """
        {"deckTitle":"变式","quizzes":[{"type":"MULTI","question":"变式多选题干",
          "options":["A. 一","B. 二","C. 三","D. 四"],"correctAnswer":"A,C",
          "explanation":"【正确原因】...","difficulty":"application"}]}
        """;

    private static final String SINGLE_JSON = """
        {"deckTitle":"变式","quizzes":[{"type":"SINGLE","question":"变式单选题干",
          "options":["A. 一","B. 二","C. 三","D. 四"],"correctAnswer":"A. 一",
          "explanation":"【正确原因】...","difficulty":"basic"}]}
        """;

    @BeforeEach
    void setUp() throws Exception {
        var omField = AiGeneratorBase.class.getDeclaredField("objectMapper");
        omField.setAccessible(true);
        omField.set(generator, new ObjectMapper());
    }

    private Quiz seed(String type, String sourceSegment) {
        return Quiz.builder().id(42L).docId(1L).sectionId("s1-2").quizType(type)
                .question("原题题干").answer("A. 一").options("[\"A. 一\",\"B. 二\",\"C. 三\",\"D. 四\"]")
                .sourceSegment(sourceSegment).status("ACTIVE").build();
    }

    private void llmReturns(String json) {
        ChatResponse resp = mock(ChatResponse.class);
        when(resp.aiMessage()).thenReturn(AiMessage.from(json));
        when(chatModel.chat(anyList())).thenReturn(resp);
    }

    @Test
    void generateVariant_noRangeAndNoSourceSegment_returnsEmptyWithoutLlmOrRetrieval() {
        List<Quiz> result = generator.generateVariant(1L, 7L, seed("SINGLE", null),
                "第二章", null, null, List.of());

        assertTrue(result.isEmpty(), "无章节上下文时不得臆造题目");
        verifyNoInteractions(chatModel, embeddingStore, embeddingModel, documentChunkMapper);
    }

    @Test
    void generateVariant_sectionRange_readsOwnChunksAndInheritsSectionAndType() {
        when(documentChunkMapper.selectList(any())).thenReturn(List.of(
                DocumentChunk.builder().documentId(1L).chunkIndex(3).content("本章正文A").build()));
        llmReturns(MULTI_JSON);

        List<Quiz> result = generator.generateVariant(1L, 7L, seed("MULTI", "原题片段"),
                "第二章 数据结构", 3, 7, List.of("原题题干"));

        assertEquals(1, result.size());
        Quiz v = result.get(0);
        assertEquals("MULTI", v.getQuizType(), "题型必须与原题一致");
        assertEquals("s1-2", v.getSectionId(), "sectionId 继承原题");
        assertNull(v.getDeckId(), "生成器不落库，deckId 由服务层短事务挂载");
        assertEquals("A. 一,C. 三", v.getAnswer(), "多选字母答案按选项文本归一化");
        assertTrue(v.getSourceSegment().contains("本章正文A"), "上下文来自章节 chunk 范围");
        verifyNoInteractions(embeddingStore);
        verify(cardDeckService, never()).create(anyLong(), anyString(), anyString());
        verify(quizMapper, never()).insert(anyList(), anyInt());

        // 提示词必须注入：章节约束 + 换数据/换问法 + 原题不得复用 + 已有题去重
        ArgumentCaptor<List<ChatMessage>> msgs = ArgumentCaptor.forClass(List.class);
        verify(chatModel).chat(msgs.capture());
        String all = msgs.getValue().toString();
        assertTrue(all.contains("换数据或换问法"));
        assertTrue(all.contains("第二章 数据结构"));
        assertTrue(all.contains("原题题干"));
    }

    @Test
    void generateVariant_typeMismatch_discarded() {
        when(documentChunkMapper.selectList(any())).thenReturn(List.of(
                DocumentChunk.builder().documentId(1L).chunkIndex(3).content("本章正文A").build()));
        llmReturns(SINGLE_JSON);

        List<Quiz> result = generator.generateVariant(1L, 7L, seed("MULTI", null),
                "第二章", 3, 7, List.of());

        assertTrue(result.isEmpty(), "模型返回题型不符时直接丢弃，不混入不同结构的题");
    }

    @Test
    void generateVariant_noRange_fallsBackToSeedSourceSegmentOnly() {
        llmReturns(SINGLE_JSON);

        List<Quiz> result = generator.generateVariant(1L, 7L, seed("SINGLE", "原题原文片段"),
                null, null, null, List.of());

        assertEquals(1, result.size());
        assertEquals("原题原文片段", result.get(0).getSourceSegment());
        verifyNoInteractions(documentChunkMapper, embeddingStore);
    }
}
