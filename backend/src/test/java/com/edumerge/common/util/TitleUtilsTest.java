package com.edumerge.common.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 标题清洗与长度约束：防止超长标题导致 MySQL DataTruncation（生产事故回归测试）。
 */
class TitleUtilsTest {

    @Test
    void 超长标题截断到上限且以省略号结尾() {
        String raw = "网络层功能与IP数据报格式".repeat(40); // 520 字符
        String title = TitleUtils.sanitize(raw, TitleUtils.DB_TITLE_MAX);
        assertNotNull(title);
        assertTrue(title.length() <= TitleUtils.DB_TITLE_MAX, "截断后长度必须不超过列宽");
        assertTrue(title.endsWith("…"));
        assertFalse(title.startsWith("…"));
    }

    @Test
    void 优先在标点处断开() {
        String raw = "传输层功能与UDP协议特征，端口号分类，TCP首部格式，"
                + "滑动窗口与流量控制，拥塞控制算法，连接管理状态机，可靠传输机制，超时重传策略";
        String title = TitleUtils.sanitize(raw, 40);
        assertNotNull(title);
        assertTrue(title.length() <= 40);
        assertTrue(title.endsWith("…"));
        // 断点在标点处，不会把词切断后紧跟省略号
        assertFalse(title.endsWith("，…"));
    }

    @Test
    void 清理Markdown装饰与换行() {
        String title = TitleUtils.sanitize("  ## **网络层核心机制**  \n\t 全景解析 `CODE`  ", 200);
        assertEquals("网络层核心机制 全景解析 CODE", title);
    }

    @Test
    void 保留标题内部合法符号() {
        assertEquals("C# 与 A* 算法入门", TitleUtils.sanitize("C# 与 A* 算法入门", 200));
    }

    @Test
    void 多章节大纲上下文去掉编号并合并() {
        String raw = "s1 传输层功能与UDP协议特征; s1-1 传输层核心功能; s1-2 UDP与TCP特性对比";
        String title = TitleUtils.sanitize(raw, 200);
        assertEquals("传输层功能与UDP协议特征、传输层核心功能、UDP与TCP特性对比", title);
    }

    @Test
    void 空值与空白返回null() {
        assertNull(TitleUtils.sanitize(null, 200));
        assertNull(TitleUtils.sanitize("   \n  ", 200));
        assertNull(TitleUtils.sanitize("# ", 200));
        assertNull(TitleUtils.sanitize("标题", 0));
    }

    @Test
    void 短标题保持原样() {
        assertEquals("变限积分与微积分基本定理", TitleUtils.sanitize("变限积分与微积分基本定理", 200));
    }

    @Test
    void exceeds只判断长度() {
        assertFalse(TitleUtils.exceeds("短标题", 200));
        assertTrue(TitleUtils.exceeds("a".repeat(201), 200));
        assertFalse(TitleUtils.exceeds(null, 200));
    }
}
