package com.edumerge.dto;

import lombok.Data;

/** 开关类字段：null 视为 false，与既有行为一致 */
@Data
public class ToggleAutoPrepareRequest {

    private Boolean enabled;
}
