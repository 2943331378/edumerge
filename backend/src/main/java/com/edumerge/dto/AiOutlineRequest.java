package com.edumerge.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class AiOutlineRequest {

    @NotBlank(message = "topic 不能为空")
    private String topic;
}
