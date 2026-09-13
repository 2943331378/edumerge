package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("card_decks")
public class CardDeck {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long docId;
    private Long subjectId; // 学科级卡组有值（此时 docId 为 NULL）；单文档卡组为 NULL
    private String title;
    private String type; // FLASHCARD / QUIZ / MIND_MAP / NOTE
    private String sectionId;
    private String studyMode;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
