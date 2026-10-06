package com.edumerge.dto;

import lombok.Data;

@Data
public class AgentPlanRequest {

    /** 触发来源：manual（默认） / auto */
    private String trigger;
}
