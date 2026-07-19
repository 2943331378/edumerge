package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("agent_run_state")
public class AgentRunState {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private String runId;
    private String currentStep;
    private String stateJson;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
