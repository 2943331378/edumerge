package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户模型选择实体。
 *
 * <p>只存用户「显式选择」——选择「跟随默认」时直接物理删除该行，不存空值。
 * 因此本实体不使用逻辑删除，{@code taskType} 为 {@code DEFAULT} 时表示全局默认。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("user_model_routing")
public class UserModelRouting {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 任务类型，DEFAULT 表示用户全局默认 */
    private String taskType;

    /** 选中的模型标识 */
    private String modelKey;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
