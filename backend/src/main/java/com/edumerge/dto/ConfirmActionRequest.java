package com.edumerge.dto;

import lombok.Data;

/** actionId 缺失时以 SSE error 事件响应（而非 HTTP 400），保留既有前端行为 */
@Data
public class ConfirmActionRequest {

    private String actionId;
}
