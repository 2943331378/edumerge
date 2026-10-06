package com.edumerge.dto;

import lombok.Data;

import java.util.List;

/** pageIndexes 为 null/空 = 仅重试失败页 */
@Data
public class SlideRetryRequest {

    private List<Integer> pageIndexes;
}
