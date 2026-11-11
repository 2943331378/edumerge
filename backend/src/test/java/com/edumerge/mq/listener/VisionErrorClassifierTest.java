package com.edumerge.mq.listener;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 视觉模型错误分类测试 —— 锁住「永久性失败必须识别出来」这条约定。
 *
 * <p>识别不出来的代价很具体：2026-11-11 同一份 86 页扫描件被逐页重试，
 * 进程随内存限额被 OOM 杀掉后被 broker 重投 10 轮。
 */
class VisionErrorClassifierTest {

    @Test
    void modelNotFound_isPermanent() {
        assertThat(VisionErrorClassifier.isPermanent(
                "{\"error\":{\"message\":\"Model not exist.\",\"code\":\"model_not_found\"}}")).isTrue();
    }

    @Test
    void accessDenied_isPermanent() {
        assertThat(VisionErrorClassifier.isPermanent(
                "Access denied. For details, see: https://help.aliyun.com/zh/model-studio/")).isTrue();
    }

    @Test
    void invalidApiKey_isPermanent() {
        assertThat(VisionErrorClassifier.isPermanent("Incorrect API key provided: sk-xxx")).isTrue();
    }

    @Test
    void insufficientQuota_isPermanent() {
        assertThat(VisionErrorClassifier.isPermanent("insufficient_quota")).isTrue();
    }

    @Test
    void rateLimit_isTransient() {
        assertThat(VisionErrorClassifier.isPermanent("429 Too Many Requests")).isFalse();
    }

    @Test
    void timeout_isTransient() {
        assertThat(VisionErrorClassifier.isPermanent("Read timed out after 120s")).isFalse();
    }

    @Test
    void emptyMessage_isTransient() {
        assertThat(VisionErrorClassifier.isPermanent(null)).isFalse();
        assertThat(VisionErrorClassifier.isPermanent("  ")).isFalse();
    }
}
