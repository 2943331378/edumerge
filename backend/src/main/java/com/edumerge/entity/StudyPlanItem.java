package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 学习计划任务实体
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("study_plan_items")
public class StudyPlanItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 计划ID */
    private Long planId;

    /** 第几天(1-based) */
    private Integer dayIndex;

    /** 当天排序 */
    private Integer sortOrder;

    /** 关联文档ID(可空) */
    private Long docId;

    /** 概念/考点名 */
    private String conceptName;

    /** READ_NOTE|REVIEW_CARDS|TAKE_QUIZ|WRITE_ESSAY */
    private String activityType;

    /** 任务标题 */
    private String title;

    /** 预计分钟 */
    private Integer estimatedMinutes;

    /** PENDING|DONE|SKIPPED */
    private String status;

    /** 完成时间 */
    private LocalDateTime completedAt;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;
}
