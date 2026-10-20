package com.edumerge.quota;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 成本落库状态判定。
 *
 * <p>背景：Phase A 上线后发现对话链路零记录（绕过了基类埋点），
 * 而修复后仍有同类风险——供应商不返回 usage 时 token 为 0，记录会以
 * "OK + 零成本" 落库，看板看起来正常，实际在漏账。
 * 因此正常调用必须有非零 token，全零必须显式标成 NO_USAGE。
 */
class UsageMeterTest {

    @Test
    void normalCall_keepsOk() {
        assertEquals("OK", UsageMeter.resolveStatus(120, 350, "OK"));
    }

    @Test
    void missingUsage_isMarkedNoUsage() {
        assertEquals("NO_USAGE", UsageMeter.resolveStatus(0, 0, "OK"));
        assertEquals("NO_USAGE", UsageMeter.resolveStatus(0, 0, null));
    }

    @Test
    void failureStatus_isPreservedEvenWithoutTokens() {
        // 调用失败也要留痕（失败同样可能已消耗 token），不能被 NO_USAGE 覆盖掉
        assertEquals("FAILED", UsageMeter.resolveStatus(0, 0, "FAILED"));
    }

    @Test
    void partialUsage_isNotTreatedAsMissing() {
        // 只有输入没有输出也属异常但已有计量数据，保持原状态即可
        assertEquals("OK", UsageMeter.resolveStatus(500, 0, "OK"));
        assertEquals("OK", UsageMeter.resolveStatus(0, 12, null));
    }
}
