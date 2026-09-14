package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.CardDeckResponse;
import com.edumerge.dto.DtoMapper;
import com.edumerge.entity.CardDeck;
import com.edumerge.service.CardDeckService;
import com.edumerge.service.DocumentService;
import com.edumerge.service.SubjectService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/decks")
public class DeckController {

    private final CardDeckService cardDeckService;
    private final DocumentService documentService;
    private final SubjectService subjectService;

    @Autowired
    public DeckController(CardDeckService cardDeckService, DocumentService documentService,
                          SubjectService subjectService) {
        this.cardDeckService = cardDeckService;
        this.documentService = documentService;
        this.subjectService = subjectService;
    }

    @GetMapping
    public Result<List<CardDeckResponse>> list(@RequestParam(required = false) Long docId,
                                                @RequestParam(required = false) Long subjectId,
                                                @RequestParam(required = false) String type,
                                                @RequestParam(required = false, defaultValue = "false") boolean aggregated) {
        if (subjectId != null) {
            subjectService.verifyOwnership(subjectId);
            if (aggregated) {
                // 聚合视图：学科级卡组 + 学科内各文档的单文档卡组
                List<Long> docIds = subjectService.listDocumentIds(subjectId);
                return Result.success(DtoMapper.toDeckResponseList(
                        cardDeckService.listBySubjectScope(subjectId, docIds, type)));
            }
            return Result.success(DtoMapper.toDeckResponseList(cardDeckService.listBySubjectIdAndType(subjectId, type)));
        }
        if (docId != null) documentService.verifyOwnership(docId);
        return Result.success(DtoMapper.toDeckResponseList(cardDeckService.listByDocIdAndType(docId, type)));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        CardDeck deck = cardDeckService.getById(id);
        if (deck != null) {
            if (deck.getSubjectId() != null) {
                subjectService.verifyOwnership(deck.getSubjectId());
            } else {
                documentService.verifyOwnership(deck.getDocId());
            }
        }
        cardDeckService.delete(id);
        return Result.success("卡片组已删除", null);
    }
}
