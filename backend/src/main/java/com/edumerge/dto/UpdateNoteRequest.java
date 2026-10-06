package com.edumerge.dto;

import lombok.Data;

/** content 与 title 至少传一项（控制器校验） */
@Data
public class UpdateNoteRequest {

    private String content;

    private String title;
}
