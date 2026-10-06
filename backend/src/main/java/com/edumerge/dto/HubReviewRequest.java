package com.edumerge.dto;

import lombok.Data;

/** approve/official 缺省视为 false，与既有行为一致 */
@Data
public class HubReviewRequest {

    private Boolean approve;

    private String reason;

    private Boolean official;
}
