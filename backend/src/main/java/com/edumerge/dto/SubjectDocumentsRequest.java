package com.edumerge.dto;

import lombok.Data;

import java.util.List;

/**
 * 学科文档挂载/排序请求。
 */
@Data
public class SubjectDocumentsRequest {

    private List<Long> documentIds;
}
