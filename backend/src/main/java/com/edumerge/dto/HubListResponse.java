package com.edumerge.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 资料广场分页响应 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class HubListResponse {

    private List<DocumentResponse> items;
    private long total;
    private int page;
    private int size;
    private boolean hasMore;
}
