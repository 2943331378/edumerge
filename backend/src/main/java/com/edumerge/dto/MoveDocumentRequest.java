package com.edumerge.dto;

import lombok.Data;

/** folderId 为 null 表示移动到根目录 */
@Data
public class MoveDocumentRequest {

    private Long folderId;
}
