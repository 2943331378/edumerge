package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("learner_profiles")
public class LearnerProfile {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private Integer dailyStudyMinutes;
    private String preferredTime;
    private Integer attentionSpanMinutes;
    private LocalDate examDate;
    private String examSubject;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
