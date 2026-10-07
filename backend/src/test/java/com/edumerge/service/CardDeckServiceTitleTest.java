package com.edumerge.service;

import com.edumerge.common.util.TitleUtils;
import com.edumerge.entity.CardDeck;
import com.edumerge.mapper.CardDeckMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 标题写入护栏回归测试：模型输出 / 大纲拼接的超长标题不得直写 card_decks.title(VARCHAR(200))，
 * 否则 MySQL 抛 DataTruncation 让整笔写入失败（生产 2026-10-07 报错）。
 */
@ExtendWith(MockitoExtension.class)
class CardDeckServiceTitleTest {

    @Mock
    private CardDeckMapper cardDeckMapper;

    private CardDeckService cardDeckService;

    @BeforeEach
    void setUp() {
        cardDeckService = new CardDeckService(cardDeckMapper);
    }

    @Test
    void 超长自定义标题写入前被截断到列宽() {
        String longTitle = "网络层功能与IP数据报格式、IPv4地址与子网划分、路由协议与ICMP".repeat(10); // 330+ 字符
        cardDeckService.create(63L, "NOTE", longTitle);

        CardDeck saved = captureInserted();
        assertEquals(63L, saved.getDocId());
        assertTrue(saved.getTitle().length() <= TitleUtils.DB_TITLE_MAX,
                "写入前必须截断到 title 列宽，避免 DataTruncation");
        assertTrue(saved.getTitle().endsWith("…"));
    }

    @Test
    void 学科级卡组标题同样受限() {
        String longTitle = "学科综合测验".repeat(60);
        cardDeckService.createForSubject(7L, "QUIZ", longTitle);

        CardDeck saved = captureInserted();
        assertEquals(7L, saved.getSubjectId());
        assertTrue(saved.getTitle().length() <= TitleUtils.DB_TITLE_MAX);
    }

    @Test
    void 正常标题原样保留() {
        cardDeckService.create(63L, "QUIZ", "变限积分与微积分基本定理");

        assertEquals("变限积分与微积分基本定理", captureInserted().getTitle());
    }

    @Test
    void 空白标题回落到默认标题() {
        cardDeckService.create(63L, "MIND_MAP", "   ");

        String title = captureInserted().getTitle();
        assertNotNull(title);
        assertTrue(title.contains("思维导图"), "空白标题应回落为默认标题，实际: " + title);
    }

    private CardDeck captureInserted() {
        ArgumentCaptor<CardDeck> captor = ArgumentCaptor.forClass(CardDeck.class);
        verify(cardDeckMapper).insert(captor.capture());
        return captor.getValue();
    }
}
