package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("learner_memory")
public class LearnerMemory {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long docId;

    /** PREF=偏好 WEAK=薄弱点 FACT=学习事实 GOAL=目标 */
    private String kind;

    private String content;

    private String evidence;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
