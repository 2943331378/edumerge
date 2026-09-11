package com.edumerge.ai.model;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.edumerge.entity.AiModel;
import com.edumerge.mapper.AiModelMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.env.Environment;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 模型清单同步语义测试。
 *
 * <p>锁住「新增走 yml，修改走数据库」这个约定 —— 早期版本只在表为空时 seed，
 * 导致改了 yml 线上不生效、必须手动 UPDATE 数据库。
 */
@ExtendWith(MockitoExtension.class)
class AiModelRegistryTest {

    @Mock private AiModelMapper aiModelMapper;
    @Mock private Environment environment;

    private AiModelProperties properties;
    private AiModelRegistry registry;

    @BeforeEach
    void setUp() {
        properties = new AiModelProperties();
        registry = new AiModelRegistry(aiModelMapper, properties, environment, new ObjectMapper());
        // reload() 走的是带条件的查询，这里统一返回空表
        lenient().when(aiModelMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
    }

    @Test
    void seedMissingModels_insertsOnlyKeysAbsentFromDatabase() {
        when(aiModelMapper.selectList(null)).thenReturn(List.of(entity("deepseek-flash-fast")));
        properties.setModels(List.of(seed("deepseek-flash-fast"), seed("glm-5.1")));

        registry.init();

        ArgumentCaptor<AiModel> captor = ArgumentCaptor.forClass(AiModel.class);
        verify(aiModelMapper, times(1)).insert(captor.capture());
        assertEquals("glm-5.1", captor.getValue().getModelKey(),
                "已存在的条目应以数据库为准，只补齐缺失的 key");
    }

    @Test
    void seedMissingModels_doesNotTouchExistingEntries() {
        when(aiModelMapper.selectList(null)).thenReturn(List.of(entity("a"), entity("b")));
        properties.setModels(List.of(seed("a"), seed("b")));

        registry.init();

        verify(aiModelMapper, never()).insert(any(AiModel.class));
    }

    @Test
    void seedMissingModels_insertsAllWhenTableIsEmpty() {
        when(aiModelMapper.selectList(null)).thenReturn(List.of());
        properties.setModels(List.of(seed("a"), seed("b"), seed("c")));

        registry.init();

        verify(aiModelMapper, times(3)).insert(any(AiModel.class));
    }

    @Test
    void seedMissingModels_skipsBlankKeys() {
        when(aiModelMapper.selectList(null)).thenReturn(List.of());
        AiModelProperties.SeedModel blank = new AiModelProperties.SeedModel();
        blank.setKey("   ");
        properties.setModels(List.of(blank, seed("ok")));

        registry.init();

        verify(aiModelMapper, times(1)).insert(any(AiModel.class));
    }

    private AiModelProperties.SeedModel seed(String key) {
        AiModelProperties.SeedModel s = new AiModelProperties.SeedModel();
        s.setKey(key);
        s.setDisplayName(key);
        s.setModelName("deepseek-flash");
        s.setBaseUrl("https://api.deepseek.com/v1");
        s.setApiKeyEnv("TEST_API_KEY");
        return s;
    }

    private AiModel entity(String key) {
        AiModel m = new AiModel();
        m.setModelKey(key);
        return m;
    }
}
