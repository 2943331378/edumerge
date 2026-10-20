package com.edumerge.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * AI 演示文稿生成器 — 分页生成(每页一次 LLM 调用) + 大纲预生成 + 单页重试降级。
 *
 * 设计约束(见 EDUMERGE-TECH-IMPLEMENTATION-PLAN D1/D2/D3)：
 * - D1 分页: contentChatModel maxTokens 8192 装不下 15 页 HTML, 每页独立调用(400-700 token/页)
 * - D2 传输: LLM 直接输出 ```html 代码块(非 JSON 包裹), 规避 HTML 转义损坏
 * - D3 安全: LLM 禁写 script/事件属性, 动画走约定标记; 输出经 HtmlSlideParser 清洗校验
 */
@Slf4j
@Service
public class AiSlideGenerator extends AiGeneratorBase {

    /** 成本计量归类：本生成器的模型调用统一记到该 action 下 */
    @Override
    protected com.edumerge.quota.QuotaKind usageKind() {
        return com.edumerge.quota.QuotaKind.SLIDE_GEN;
    }

    /** 页生成主模型(deepseek-flash, temp 0.3 — P2 提速, 单页耗时约减半) */
    @Autowired
    @Qualifier("slideChatModel")
    private ChatModel contentModel;

    /** 降级模型(deepseek-flash, temp 0.2) */
    @Autowired
    @Qualifier("outlineChatModel")
    private ChatModel outlineModel;

    @Override
    protected CircuitBreaker breaker() {
        return SLIDE_CIRCUIT_BREAKER;
    }

    /** 幻灯片专用熔断器: 连续 5 次失败开启, 30s 冷却 — 与全局熔断器隔离, 幻灯片失败不影响笔记/测验/闪卡 */
    private static final CircuitBreaker SLIDE_CIRCUIT_BREAKER = new CircuitBreaker("AI-Slide", 5, 30_000);

    /** 大纲页 */
    public record OutlineItem(int no, String title) {}

    /** 单页生成结果 */
    public record PageResult(int pageIndex, String title, String html, String animMarkers, String error) {
        public boolean ok() { return error == null; }
    }

    // ═══════════ 大纲生成 ═══════════

    /**
     * 预生成演示文稿页标题大纲(8-12 页, 自动构建上下文)。
     * LLM 失败时降级为默认大纲标题(FALLBACK_OUTLINE), 保证生成流程可继续。
     */
    public List<OutlineItem> generateOutline(Long docId, String docUuid, String sectionContext,
                                             Integer startChunk, Integer endChunk,
                                             String studyMode, String examTrack) {
        String context = buildContextInternal(docId, docUuid, sectionContext, startChunk, endChunk);
        return generateOutlineWithContext(context, studyMode, examTrack);
    }

    /**
     * 大纲生成(使用预构建上下文, 与页生成共享同一份检索结果)。
     */
    public List<OutlineItem> generateOutlineWithContext(String context, String studyMode, String examTrack) {
        try {
            String modeHint = buildModeHint(studyMode, examTrack);

            String system = """
                    你是一名教学演示文稿大纲设计师。基于文档内容，为演示文稿规划【8-12 页】的页标题列表。

                    # 结构要求
                    - 覆盖完整认知链路：概念引入 → 核心定义 → 机制/原理 → 关键流程 → 典型示例 → 易错辨析 → 应用场景 → 总结回顾
                    - 每页一个主题，标题用名词短语(10字以内)，不要用"第X章"等编号前缀
                    - 页标题要具体，例如："供需曲线移动机制" 而非 "经济学"

                    {MODE_HINT}
                    # 输出格式（仅输出JSON数组，不要输出其他文字）
                    [{"title":"页标题1"},{"title":"页标题2"}]
                    """.replace("{MODE_HINT}", modeHint);

            List<dev.langchain4j.data.message.ChatMessage> messages = new ArrayList<>();
            messages.add(new SystemMessage(system));
            messages.add(new UserMessage("# 文档上下文\n" + context));
            ChatResponse resp = chatJson(outlineModel, messages);
            String raw = resp.aiMessage().text();

            String json = extractJsonArray(raw);
            List<Map<String, Object>> list = objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
            List<OutlineItem> items = new ArrayList<>();
            for (int i = 0; i < list.size() && items.size() < 12; i++) {
                Object t = list.get(i).get("title");
                if (t instanceof String s && !s.isBlank()) {
                    items.add(new OutlineItem(items.size() + 1, s.trim()));
                }
            }
            if (items.size() < 8) {
                // 页数不足 8 视为低质量, 截断使用(保留已产出部分, 其余补默认)
                for (int i = items.size(); i < 8 && i < HtmlSlideParser.FALLBACK_OUTLINE.length; i++) {
                    items.add(new OutlineItem(i + 1, HtmlSlideParser.FALLBACK_OUTLINE[i]));
                }
            }
            log.info("演示文稿大纲生成完成: 页数={}", items.size());
            return items;
        } catch (Exception e) {
            log.warn("大纲生成失败, 降级默认标题: {}", e.getMessage());
            List<OutlineItem> items = new ArrayList<>();
            for (int i = 0; i < HtmlSlideParser.FALLBACK_OUTLINE.length; i++) {
                items.add(new OutlineItem(i + 1, HtmlSlideParser.FALLBACK_OUTLINE[i]));
            }
            return items;
        }
    }

    // ═══════════ 单页生成 ═══════════

    /**
     * 构建一次文档上下文(所有页共享, 避免每页重复检索)。
     */
    public String buildContextOnce(Long docId, String docUuid, String sectionContext,
                                   Integer startChunk, Integer endChunk) {
        return buildContextInternal(docId, docUuid, sectionContext, startChunk, endChunk);
    }

    /**
     * 生成单页 HTML 幻灯片(自动构建上下文, 兼容单页调用)。
     * 重试策略: 主模型(contentModel) → 解析/校验失败且输出无危险内容 → 降级模型(outlineModel, temp0.2) 重试 1 次。
     * 危险内容(script/iframe/事件属性)直接判失败, 不重试(避免浪费调用)。
     */
    public PageResult generatePage(Long docId, String docUuid, String sectionContext,
                                   Integer startChunk, Integer endChunk,
                                   String studyMode, String examTrack,
                                   int pageNo, int totalPages, String pageTitle) {
        String context = buildContextInternal(docId, docUuid, sectionContext, startChunk, endChunk);
        return generatePageWithContext(context, docId, docUuid, studyMode, examTrack, pageNo, totalPages, pageTitle);
    }

    /**
     * 生成单页(使用预构建上下文, 供批量并行调用)。
     */
    public PageResult generatePageWithContext(String context, Long docId, String docUuid,
                                              String studyMode, String examTrack,
                                              int pageNo, int totalPages, String pageTitle) {
        // 尝试 1: 主模型
        String raw = callPageLlm(contentModel, context, studyMode, examTrack, pageNo, totalPages, pageTitle);
        String html = processRaw(raw);

        // 尝试 2: 输出无危险内容但解析失败 → 降级模型重试
        if (html == null && raw != null && !HtmlSlideParser.containsDangerous(raw)) {
            log.warn("单页解析失败, 降级模型重试: page={}, title={}", pageNo, pageTitle);
            String raw2 = callPageLlm(outlineModel, context, studyMode, examTrack, pageNo, totalPages, pageTitle);
            html = processRaw(raw2);
        }

        if (html == null) {
            log.warn("单页生成失败: docId={}, page={}, title={}", docId, pageNo, pageTitle);
            return new PageResult(pageNo, pageTitle, null, null,
                    "页面生成失败(模型输出不合规或为空), 请重试");
        }
        String animMarkers = HtmlSlideParser.extractAnimMarkers(html);
        return new PageResult(pageNo, pageTitle, html, animMarkers, null);
    }

    /**
     * 批量生成所有页(逐批回调式) — 共享上下文 + 每批 4 页并行(复用 AiGeneratorBase 的 4 线程池)。
     * 每批生成完成后立即回调 onBatchPage(按页序), 由调用方落库+SSE 推送, 实现真流式:
     * 中断检查通过回调抛异常穿透本循环, LLM 中断粒度从"全部页(2-4 分钟)"降为"单批(20-40s)"。
     * 单页失败不影响其他页(结果带 error, 回调照常触发)。
     * 不足 4 页的批次: 剩余任务传空列表 (() -> List.of()), 合并后无影响。
     */
    public void generatePagesStreaming(String context, Long docId, String docUuid,
                                       String studyMode, String examTrack,
                                       List<OutlineItem> outline,
                                       Consumer<PageResult> onBatchPage) {
        for (int i = 0; i < outline.size(); i += 4) {
            final int a = i;
            final int b = Math.min(i + 1, outline.size() - 1);
            final int c = i + 2;
            final int d = i + 3;
            if (b == a) {
                // 仅剩 1 页: 单页直接生成, 不进入并行批次
                onBatchPage.accept(generatePageWithContext(context, docId, docUuid, studyMode, examTrack,
                        outline.get(a).no(), outline.size(), outline.get(a).title()));
                continue;
            }
            List<PageResult> batch = parallelGenerate4(
                    () -> List.of(generatePageWithContext(context, docId, docUuid, studyMode, examTrack,
                            outline.get(a).no(), outline.size(), outline.get(a).title())),
                    () -> List.of(generatePageWithContext(context, docId, docUuid, studyMode, examTrack,
                            outline.get(b).no(), outline.size(), outline.get(b).title())),
                    c < outline.size()
                            ? () -> List.of(generatePageWithContext(context, docId, docUuid, studyMode, examTrack,
                                    outline.get(c).no(), outline.size(), outline.get(c).title()))
                            : List::of,
                    d < outline.size()
                            ? () -> List.of(generatePageWithContext(context, docId, docUuid, studyMode, examTrack,
                                    outline.get(d).no(), outline.size(), outline.get(d).title()))
                            : List::of,
                    (lists) -> {
                        List<PageResult> merged = new ArrayList<>();
                        for (List<PageResult> l : lists) merged.addAll(l);
                        return merged;
                    }
            );
            for (PageResult r : batch) {
                onBatchPage.accept(r);
            }
        }
    }

    // ═══════════ 内部方法 ═══════════

    /** 构建文档上下文: 优先 chunk 范围, 否则语义检索 */
    private String buildContextInternal(Long docId, String docUuid, String sectionContext,
                                        Integer startChunk, Integer endChunk) {
        String context;
        if (startChunk != null && endChunk != null) {
            context = buildContextFromRange(docId, startChunk, endChunk);
            if (context.isEmpty()) {
                context = buildContext(retrieveTopChunks(docUuid, 12,
                        "核心概念 定义 原理 机制 流程 示例 应用 辨析 易错点"));
            }
        } else {
            context = buildContext(retrieveTopChunks(docUuid, 12,
                    "核心概念 定义 原理 机制 流程 示例 应用 辨析 易错点"));
        }
        return context;
    }

    private String callPageLlm(ChatModel model, String context, String studyMode, String examTrack,
                               int pageNo, int totalPages, String pageTitle) {
        try {
            String modeHint = buildModeHint(studyMode, examTrack);
            String system = """
                    你是一名教学演示文稿设计师。为以下学习材料生成【一页】HTML 幻灯片。

                    【硬性约束】
                    1. 禁止输出 <script>、<style>、<iframe>、<link> 标签及其内容；禁止事件属性(on*)；禁止 http/https 外部图片或链接。
                       代码示例必须用 <pre class="code">…</pre>（不要用 <script> 包裹，不要写 <style>）；强调样式一律用 class 标记或 <mark class="hl">。
                    2. 动画使用约定标记，由播放器执行：
                       - 需要逐步揭示的元素加 class="anim"，播放器按文档顺序分步显示；
                       - 页面级进入动画用 <section data-anim="fade-in"> 或 <section data-anim="slide-up">（二选一）；
                       - 需要强调的数值/词用 <mark class="hl">…</mark>。
                    3. 布局：16:9 单页；可用 <div class="row"> 两栏、<table>、<ul>、<ol>；正文不小于 14px。
                    4. 允许内联 <svg>（流程/数学图形，可用 <animate> 子元素做动画）；Mermaid 图用 <pre class="mermaid">…图定义…</pre> 包裹（图定义中禁止使用分号；sequenceDiagram 消息文本如有分号请用全角；）。
                    5. 内容 300~500 字（整页 HTML 总长度不超过 3KB）；讲清机制/流程/因果，优先分步与图示，不要堆砌文字。
                    6. 第一行必须是 <h2>本页标题</h2>。

                    【动画要求(必须遵守)】
                    - 本页必须包含 2~4 个需要逐步揭示的元素(class="anim")：如分步流程的每一步、表格的每一行、对比要点、推导步骤——播放器按空格逐个揭示；
                    - 本页必须包含 1 个页面级进入动画：<section data-anim="fade-in"> 或 <section data-anim="slide-up"> 包裹主要内容；
                    - 关键结论/公式用 <mark class="hl"> 强调。

                    【旁白要求(必须遵守)】
                    - 在本页 HTML 末尾添加 <div class="narration" hidden>旁白文本</div>：
                      一段 100~200 字的口语化讲解，用"首先/接着/最后"引导，讲"怎么理解"而非复述文字
                      （例如："首先我们看TCP三次握手的第一步，客户端发送SYN报文…"）。

                    【可视化要求(至少满足一项)】
                    - 每页至少一个可视化：内联 <svg>(流程/图形/数学)、<table>(对比/数据)、或 <pre class="mermaid">(图/时序)。
                    - <svg> 设计规范(播放舞台大窗口展示, 需大而清晰; 窄屏会等比缩放):
                      可视化图形必须独立占一行 —— 禁止放入 <div class="row"> 双列内
                      (双列会把图压缩到半宽, 用户反馈图偏小);
                      viewBox 建议宽度 340~400(勿超 430); 文字 font-size ≥14px(标题 ≥16px);
                      图形间距 ≥20px; 横向并排不超过 4 个元素;
                      需要宽图时优先纵向分层而不是横向排满。
                    {MODE_HINT}
                    【输出格式】仅输出一个 ```html 代码块，代码块内是该页完整 HTML。不要输出代码块以外的任何文字。
                    """.replace("{MODE_HINT}", modeHint);

            List<dev.langchain4j.data.message.ChatMessage> messages = new ArrayList<>();
            messages.add(new SystemMessage(system));
            messages.add(new UserMessage(
                    "# 文档上下文\n" + context +
                    "\n\n# 本页任务\n- 演示文稿共 " + totalPages + " 页，本页为第 " + pageNo + " 页，主题：" + pageTitle));
            long start = System.currentTimeMillis();
            ChatResponse resp = chatContent(model, messages);
            long cost = System.currentTimeMillis() - start;
            String text = resp.aiMessage().text();
            log.info("单页 LLM 调用: page={}, title={}, 模型={}, 耗时={}ms, 输出={}字符",
                    pageNo, pageTitle, modelNameOf(model), cost,
                    text != null ? text.length() : 0);
            if (text == null || text.isBlank()) {
                // 空输出多为模型开启 thinking 且 maxTokens 被思维链耗尽, content 无余量
                // (deepseek-flash 默认推理, 见 MilvusVectorStoreConfig slideChatModel 注释)
                log.warn("单页 LLM 返回空 content: page={}, title={}, 模型={}, 耗时={}ms — " +
                        "检查模型是否开启 thinking 或 maxTokens 是否被推理消耗", pageNo, pageTitle, modelNameOf(model), cost);
            }
            return text;
        } catch (Exception e) {
            log.error("单页 LLM 调用失败: page={}, error={}", pageNo, e.getMessage());
            return null;
        }
    }

    /** 诊断: 模型 bean 名(仅用于日志) */
    private String modelNameOf(ChatModel model) {
        if (model == contentModel) return "slideChatModel(flash)";
        if (model == outlineModel) return "outlineChatModel(flash,降级)";
        return model.getClass().getSimpleName();
    }

    /** 原始输出 → 围栏提取 → 清洗 → 校验; 任一环节失败返回 null */
    private String processRaw(String raw) {
        if (raw == null) return null;
        if (HtmlSlideParser.containsDangerous(raw)) {
            log.warn("单页输出含危险内容, 拒绝落库");
            return null;
        }
        String fenced = HtmlSlideParser.extractFencedHtml(raw);
        if (fenced == null) return null;
        String sanitized = HtmlSlideParser.sanitize(fenced);
        HtmlSlideParser.ParseResult result = HtmlSlideParser.validate(sanitized);
        if (!result.ok()) {
            log.warn("单页校验未通过: {}", result.error());
            return null;
        }
        return result.html();
    }

    /** 学习模式/考试方向提示 */
    private String buildModeHint(String studyMode, String examTrack) {
        StringBuilder sb = new StringBuilder();
        if ("EXAM".equalsIgnoreCase(studyMode)) {
            sb.append("当前为应试模式：内容组织偏向考点、采分点、记忆口诀与真题风格。\n");
        }
        if (examTrack != null && !examTrack.isBlank()) {
            sb.append("考试方向：").append(examTrack).append("。\n");
        }
        return sb.toString();
    }
}
