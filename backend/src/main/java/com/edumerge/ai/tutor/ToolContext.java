package com.edumerge.ai.tutor;

import com.edumerge.enums.TutorMode;

import java.util.List;

/**
 * 工具执行上下文。
 * 学科模式：subjectId 有值且 subjectDocUuids 为学科内全部文档 UUID，
 * 此时 docId/docUuid 为 null，工具内部按 subjectId 分支（跨文档检索/学科统计）。
 */
public record ToolContext(Long userId, Long docId, String docUuid, String sessionId, TutorMode mode,
                          Long subjectId, List<String> subjectDocUuids) {

    /** 单文档模式构造（兼容既有调用） */
    public static ToolContext ofDoc(Long userId, Long docId, String docUuid, String sessionId, TutorMode mode) {
        return new ToolContext(userId, docId, docUuid, sessionId, mode, null, null);
    }

    /** 学科模式构造 */
    public static ToolContext ofSubject(Long userId, Long subjectId, List<String> subjectDocUuids,
                                        String sessionId, TutorMode mode) {
        return new ToolContext(userId, null, null, sessionId, mode, subjectId, subjectDocUuids);
    }
}
