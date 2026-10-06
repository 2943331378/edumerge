package com.edumerge.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

/** 场景部分更新：字段为 null 表示不修改 */
@Data
public class LectureSceneUpdateRequest {

    private String title;

    private String role;

    private String template;

    private Integer durationSec;

    private Map<String, Object> visual;

    private List<Object> narrationSegments;

    private List<Object> sourceRefs;
}
