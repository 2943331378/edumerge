package com.edumerge.ai.tutor;

import com.edumerge.enums.TutorMode;

public record ToolContext(Long userId, Long docId, String docUuid, String sessionId, TutorMode mode) {}
