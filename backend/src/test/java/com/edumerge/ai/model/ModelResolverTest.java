package com.edumerge.ai.model;

import dev.langchain4j.model.chat.ChatModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 模型解析降级链路测试 —— 覆盖「用户选错也永远能拿到可用模型」这一核心保证。
 */
@ExtendWith(MockitoExtension.class)
class ModelResolverTest {

    private static final Long USER_ID = 7L;

    @Mock private AiModelRegistry registry;
    @Mock private ModelFactory modelFactory;
    @Mock private ModelInstanceCache instanceCache;
    @Mock private UserModelRoutingService routingService;
    @Mock private ChatModel fallback;
    @Mock private ChatModel builtModel;

    private ModelResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new ModelResolver(registry, modelFactory, instanceCache, routingService);
    }

    // ===== 开关 =====

    @Test
    void resolveModel_userSelectionDisabled_returnsEmptyWithoutTouchingRouting() {
        when(registry.isUserSelectionEnabled()).thenReturn(false);

        assertTrue(resolver.resolveModel(USER_ID, AiTaskType.CONTENT).isEmpty());
        verifyNoInteractions(routingService);
    }

    // ===== 用户选择 =====

    @Test
    void resolveModel_taskLevelChoiceWins() {
        givenEnabled();
        ResolvedModel chosen = model("deepseek-v4-pro", Set.of(AiCapability.CHAT, AiCapability.TOOLS), true);
        when(routingService.findModelKey(USER_ID, AiTaskType.CONTENT)).thenReturn(Optional.of("deepseek-v4-pro"));
        when(registry.find("deepseek-v4-pro")).thenReturn(Optional.of(chosen));

        Optional<ResolvedModel> result = resolver.resolveModel(USER_ID, AiTaskType.CONTENT);

        assertEquals("deepseek-v4-pro", result.orElseThrow().modelKey());
        verify(routingService, never()).findModelKey(USER_ID, AiTaskType.DEFAULT);
    }

    @Test
    void resolveModel_fallsBackToUserGlobalDefaultWhenTaskNotOverridden() {
        givenEnabled();
        ResolvedModel globalDefault = model("deepseek-flash-fast", Set.of(AiCapability.CHAT), true);
        when(routingService.findModelKey(USER_ID, AiTaskType.CONTENT)).thenReturn(Optional.empty());
        when(routingService.findModelKey(USER_ID, AiTaskType.DEFAULT)).thenReturn(Optional.of("deepseek-flash-fast"));
        when(registry.find("deepseek-flash-fast")).thenReturn(Optional.of(globalDefault));

        Optional<ResolvedModel> result = resolver.resolveModel(USER_ID, AiTaskType.CONTENT);

        assertEquals("deepseek-flash-fast", result.orElseThrow().modelKey());
    }

    // ===== 降级 =====

    @Test
    void resolveModel_skipsUserChoiceThatIsNoLongerAvailable() {
        givenEnabled();
        ResolvedModel offline = model("retired-model", Set.of(AiCapability.CHAT), false);
        when(routingService.findModelKey(USER_ID, AiTaskType.CONTENT)).thenReturn(Optional.of("retired-model"));
        when(registry.find("retired-model")).thenReturn(Optional.of(offline));
        when(routingService.findModelKey(USER_ID, AiTaskType.DEFAULT)).thenReturn(Optional.empty());
        ResolvedModel platform = model("deepseek-flash-fast", Set.of(AiCapability.CHAT), true);
        when(registry.findPlatformDefault(AiTaskType.CONTENT)).thenReturn(Optional.of(platform));

        Optional<ResolvedModel> result = resolver.resolveModel(USER_ID, AiTaskType.CONTENT);

        assertEquals("deepseek-flash-fast", result.orElseThrow().modelKey());
    }

    @Test
    void resolveModel_skipsUserChoiceMissingRequiredCapability() {
        givenEnabled();
        ResolvedModel noTools = model("deepseek-flash-fast", Set.of(AiCapability.CHAT), true);
        when(routingService.findModelKey(USER_ID, AiTaskType.AGENT)).thenReturn(Optional.of("deepseek-flash-fast"));
        when(registry.find("deepseek-flash-fast")).thenReturn(Optional.of(noTools));
        when(routingService.findModelKey(USER_ID, AiTaskType.DEFAULT)).thenReturn(Optional.empty());
        ResolvedModel withTools = model("deepseek-v4-pro", Set.of(AiCapability.CHAT, AiCapability.TOOLS), true);
        when(registry.findPlatformDefault(AiTaskType.AGENT)).thenReturn(Optional.of(withTools));

        Optional<ResolvedModel> result = resolver.resolveModel(USER_ID, AiTaskType.AGENT);

        assertEquals("deepseek-v4-pro", result.orElseThrow().modelKey());
    }

    @Test
    void resolveModel_skipsUnknownModelKey() {
        givenEnabled();
        when(routingService.findModelKey(USER_ID, AiTaskType.CONTENT)).thenReturn(Optional.of("ghost"));
        when(registry.find("ghost")).thenReturn(Optional.empty());
        when(routingService.findModelKey(USER_ID, AiTaskType.DEFAULT)).thenReturn(Optional.empty());
        ResolvedModel platform = model("deepseek-flash-fast", Set.of(AiCapability.CHAT), true);
        when(registry.findPlatformDefault(AiTaskType.CONTENT)).thenReturn(Optional.of(platform));

        assertEquals("deepseek-flash-fast", resolver.resolveModel(USER_ID, AiTaskType.CONTENT).orElseThrow().modelKey());
    }

    @Test
    void resolveModel_fallsBackToPlatformDefaultForAnonymousUser() {
        givenEnabled();
        ResolvedModel platform = model("deepseek-flash-think", Set.of(AiCapability.CHAT), true);
        when(registry.findPlatformDefault(AiTaskType.OUTLINE)).thenReturn(Optional.of(platform));

        assertEquals("deepseek-flash-think",
                resolver.resolveModel(null, AiTaskType.OUTLINE).orElseThrow().modelKey());
        verifyNoInteractions(routingService);
    }

    @Test
    void resolveModel_usesFirstAvailableWhenPlatformDefaultMissing() {
        givenEnabled();
        when(registry.findPlatformDefault(AiTaskType.EXAM)).thenReturn(Optional.empty());
        ResolvedModel any = model("qwen-plus", Set.of(AiCapability.CHAT), true);
        when(registry.findFirstAvailable(AiTaskType.EXAM)).thenReturn(Optional.of(any));

        assertEquals("qwen-plus", resolver.resolveModel(null, AiTaskType.EXAM).orElseThrow().modelKey());
    }

    // ===== 实例解析 =====

    @Test
    void resolveChatModel_returnsBuiltInstanceForResolvedModel() {
        givenEnabled();
        ResolvedModel chosen = model("deepseek-v4-pro", Set.of(AiCapability.CHAT), true);
        when(routingService.findModelKey(USER_ID, AiTaskType.CONTENT)).thenReturn(Optional.of("deepseek-v4-pro"));
        when(registry.find("deepseek-v4-pro")).thenReturn(Optional.of(chosen));
        when(instanceCache.chatModel(eq(chosen), eq(AiTaskType.CONTENT), any())).thenReturn(builtModel);

        assertSame(builtModel, resolver.resolveChatModel(USER_ID, AiTaskType.CONTENT, fallback));
    }

    @Test
    void resolveChatModel_returnsFallbackWhenInstanceBuildFails() {
        givenEnabled();
        ResolvedModel chosen = model("deepseek-v4-pro", Set.of(AiCapability.CHAT), true);
        when(routingService.findModelKey(USER_ID, AiTaskType.CONTENT)).thenReturn(Optional.of("deepseek-v4-pro"));
        when(registry.find("deepseek-v4-pro")).thenReturn(Optional.of(chosen));
        when(instanceCache.chatModel(eq(chosen), eq(AiTaskType.CONTENT), any()))
                .thenThrow(new IllegalStateException("API Key 未配置"));

        assertSame(fallback, resolver.resolveChatModel(USER_ID, AiTaskType.CONTENT, fallback));
    }

    // ===== 工具 =====

    private void givenEnabled() {
        when(registry.isUserSelectionEnabled()).thenReturn(true);
    }

    private ResolvedModel model(String key, Set<AiCapability> capabilities, boolean available) {
        return new ResolvedModel(
                key, key, null, "DeepSeek",
                "https://api.deepseek.com/v1", "DEEPSEEK_API_KEY", key,
                8192, capabilities, Map.of(), Set.of(), "BASIC", false, 10, 1, available);
    }
}
