package com.edumerge.dto;

import com.edumerge.ai.EssayFeedback;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 主观题批改记录响应
 */
@Data
public class EssayGradeResponse {

    private Long id;

    private Long docId;

    private String question;

    /** 列表模式下截断至 2000 字 */
    private String answer;

    private Integer score;

    private EssayFeedback feedback;

    private String sourceSegment;

    private String sectionId;

    private LocalDateTime createdAt;
}
