package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** 系统操作日志（含管理员操作审计） */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("system_logs")
public class SystemLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 操作者用户ID */
    private Long userId;

    /** 操作类型，如 ADMIN_UPDATE_ROLE / ADMIN_REVIEW_DOC */
    private String action;

    /** 资源类型（HTTP method + 路径） */
    private String resourceType;

    /** 资源ID（路径变量） */
    private Long resourceId;

    /** 请求数据摘要（截断存储） */
    private String requestData;

    /** 响应状态码 */
    private Integer status;

    /** 异常信息 */
    private String errorMessage;

    /** 客户端 IP */
    private String ipAddress;

    /** User-Agent */
    private String userAgent;

    /** 耗时（毫秒） */
    private Long durationMs;

    private LocalDateTime createdAt;
}
