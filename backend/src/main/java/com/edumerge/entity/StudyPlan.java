package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 学习计划实体
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("study_plans")
public class StudyPlan {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 用户ID */
    private Long userId;

    /** 计划标题 */
    private String title;

    /** 目标考试日期 */
    private LocalDate targetDate;

    /** 每日计划时长(分钟) */
    private Integer dailyMinutes;

    /** 计划天数 */
    private Integer days;

    /** ACTIVE|COMPLETED */
    private String status;

    /** 完整计划JSON备份 */
    private String planJson;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
