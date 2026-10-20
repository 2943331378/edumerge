package com.edumerge.ai;

import com.edumerge.entity.CardDeck;
import com.edumerge.entity.Quiz;
import com.edumerge.mapper.QuizMapper;
import com.edumerge.service.CardDeckService;
import com.edumerge.service.SectionAttributionService;
import com.edumerge.store.MilvusEmbeddingStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AiQuizGeneratorTest {

    @Mock
    private ChatModel chatModel;

    @Mock
    private QuizMapper quizMapper;

    @Mock
    private CardDeckService cardDeckService;

    @Mock
    private SectionAttributionService sectionAttributionService;

    @Mock
    private EmbeddingModel embeddingModel;

    @Mock
    private MilvusEmbeddingStore embeddingStore;

    @InjectMocks
    private AiQuizGenerator generator;

    private static final String LLM_JSON = """
        {
            "deckTitle": "B+树测试",
            "quizzes": [
                {
                    "question": "B+树的叶子节点存储什么?",
                    "type": "SINGLE",
                    "options": ["A.键值对", "B.只有键", "C.只有值", "D.索引"],
                    "correctAnswer": "B",
                    "explanation": "B+树叶子节点存储键和指向数据的指针",
                    "difficulty": "basic"
                }
            ]
        }
        """;

    @BeforeEach
    void setUp() throws Exception {
        var omField = AiGeneratorBase.class.getDeclaredField("objectMapper");
        omField.setAccessible(true);
        omField.set(generator, new ObjectMapper());

        TextSegment seg = TextSegment.from("测试文档片段",
                dev.langchain4j.data.document.Metadata.from("document_id", "test-uuid")
                        .put("chunk_index", "0"));
        EmbeddingMatch<TextSegment> match = new EmbeddingMatch<>(0.9, "id-0", null, seg);
        EmbeddingSearchResult<TextSegment> searchResult =
                new EmbeddingSearchResult<>(List.of(match));
        lenient().when(embeddingStore.search(any(EmbeddingSearchRequest.class))).thenReturn(searchResult);
    }

    @Test
    void generate_conceptScoped_setsConceptId() {
        @SuppressWarnings("unchecked")
        var embedResp = mock(dev.langchain4j.model.output.Response.class);
        when(embedResp.content()).thenReturn(Embedding.from(new float[1024]));
        when(embeddingModel.embed(anyString())).thenReturn(embedResp);

        ChatResponse chatResp = mock(ChatResponse.class);
        when(chatResp.aiMessage()).thenReturn(AiMessage.from(LLM_JSON));
        when(chatModel.chat(any(java.util.List.class))).thenReturn(chatResp);

        CardDeck deck = CardDeck.builder().id(1L).title("B+树测试").build();
        when(cardDeckService.create(anyLong(), eq("QUIZ"), anyString())).thenReturn(deck);
        doReturn(List.of()).when(quizMapper).insert(anyList(), anyInt());

        List<Quiz> result = generator.generate(1L, 1L, "test-uuid",
                List.of(), null, null, null, 42L);

        assertFalse(result.isEmpty());
        assertEquals(42L, result.get(0).getConceptId());
    }

    @Test
    void generate_nullConceptId_doesNotSetConceptId() {
        @SuppressWarnings("unchecked")
        var embedResp = mock(dev.langchain4j.model.output.Response.class);
        when(embedResp.content()).thenReturn(Embedding.from(new float[1024]));
        when(embeddingModel.embed(anyString())).thenReturn(embedResp);

        ChatResponse chatResp = mock(ChatResponse.class);
        when(chatResp.aiMessage()).thenReturn(AiMessage.from(LLM_JSON));
        when(chatModel.chat(any(java.util.List.class))).thenReturn(chatResp);

        CardDeck deck = CardDeck.builder().id(1L).title("通用").build();
        when(cardDeckService.create(anyLong(), eq("QUIZ"), anyString())).thenReturn(deck);
        doReturn(List.of()).when(quizMapper).insert(anyList(), anyInt());

        List<Quiz> result = generator.generate(1L, 1L, "test-uuid",
                List.of(), null, null, null, null);

        assertFalse(result.isEmpty());
        assertNull(result.get(0).getConceptId());
    }

    @Test
    void generate_emptyContext_returnsEmpty() {
        @SuppressWarnings("unchecked")
        var embedResp = mock(dev.langchain4j.model.output.Response.class);
        when(embedResp.content()).thenReturn(Embedding.from(new float[1024]));
        when(embeddingModel.embed(anyString())).thenReturn(embedResp);
        when(embeddingStore.search(any(EmbeddingSearchRequest.class)))
                .thenReturn(new EmbeddingSearchResult<>(List.of()));

        List<Quiz> result = generator.generate(1L, 1L, "test-uuid",
                List.of(), null, null, null);

        assertTrue(result.isEmpty());
    }
}
