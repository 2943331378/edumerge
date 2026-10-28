package com.edumerge.ai;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 检索范围防御（缺口 C 服务层兜底）—— 空/缺失范围必须抛业务异常，
 * 杜绝"缺省范围 → scopeKey=global 的无过滤全库检索"回退路径。
 * 上层 Controller 的同步拒绝由 TutorChatControllerSecurityTest 覆盖。
 */
class AiRagServiceScopeGuardTest {

    private final AiRagService service = new AiRagService(
            null, null, null, null, null, null, null, null, null, null,
            null, null, null, null);

    @Test
    void retrieveByDocUuidsRejectsNullScope() {
        com.edumerge.common.exception.BusinessException ex = assertThrows(
                com.edumerge.common.exception.BusinessException.class,
                () -> service.retrieveMatchesByDocUuids("任意问题", null, null));
        assertTrue(ex.getMessage().contains("全库检索"));
    }

    @Test
    void retrieveByDocUuidsRejectsEmptyScope() {
        assertThrows(com.edumerge.common.exception.BusinessException.class,
                () -> service.retrieveMatchesByDocUuids("任意问题", List.of(), null));
    }

    @Test
    void retrieveMatchesRejectsMissingDocumentId() {
        assertThrows(com.edumerge.common.exception.BusinessException.class,
                () -> service.retrieveMatches("任意问题", null, null));
        assertThrows(com.edumerge.common.exception.BusinessException.class,
                () -> service.retrieveMatches("任意问题", "  ", null));
    }

    @Test
    void syncChatRejectsMissingDocumentId() {
        assertThrows(com.edumerge.common.exception.BusinessException.class,
                () -> service.chat("任意问题", null, "s1"));
    }
}
