package com.edumerge.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 讲解文稿生成器：LLM 只输出结构化讲解场景，不直接输出 HTML。
 */
@Slf4j
@Service
public class LectureGenerator extends AiGeneratorBase {

    /** 成本计量归类：本生成器的模型调用统一记到该 action 下 */
    @Override
    protected com.edumerge.quota.QuotaKind usageKind() {
        return com.edumerge.quota.QuotaKind.LECTURE_GEN;
    }

    private static final Set<String> ALLOWED_TEMPLATES = Set.of(
            "hook", "concept", "flow", "compare", "example", "pitfall", "recap");
    private static final Set<String> ALLOWED_ROLES = Set.of(
            "hook", "concept", "mechanism", "example", "pitfall", "recap");

    @Autowired
    @Qualifier("outlineChatModel")
    private ChatModel outlineModel;

    @Autowired
    @Qualifier("slideChatModel")
    private ChatModel sceneModel;

    /** 讲解路线场景 */
    public record OutlineItem(int no, String title, String role, String template, int durationSec, String keyPoint) {}

    /** 单场景生成结果 */
    public record SceneResult(int no, String title, String role, String template, int durationSec,
                              String visualJson, String narrationJson, String sourceRefsJson, String error) {
        public boolean ok() {
            return error == null;
        }
    }

    @Override
    protected CircuitBreaker breaker() {
        return AI_CIRCUIT_BREAKER;
    }

    /**
     * 生成讲解路线。LLM 失败时使用通用教学路线兜底，保证用户仍可进入确认流程。
     */
    public List<OutlineItem> generateOutline(Long docId, String docUuid, String sectionContext,
                                             Integer startChunk, Integer endChunk,
                                             Integer targetMinutes, String tone, String examTrack) {
        String context = buildSceneContext(docId, docUuid, sectionContext, startChunk, endChunk,
                "核心概念 定义 原理 机制 流程 示例 应用 辨析 易错点");
        try {
            String system = """
                    你是一名面向学生自学的课程大纲设计师。你要把教材内容设计成一条像老师讲课一样的学习路线。

                    要求：
                    - 根据文档章节和知识点数量决定场景数，通常 4~10 个；不要为了凑固定页数强行拆分，也不要漏掉关键章节。
                    - 每个场景必须能对应到文档中的具体知识点或小节，不允许凭空发明讲解主题。
                    - 第一个场景使用 hook，最后使用 recap。
                    - 场景标题必须具体、可讲，不要用"第一章"这种章节编号。
                    - 每个场景必须写清楚要解决的核心问题 keyPoint。
                    - 每个场景给出教学角色 role 和视觉模板 template。
                    - 所有场景的 durationSec 总和应接近目标时长。
                    - 严格基于文档内容，禁止编造。

                    role 取值：hook|concept|mechanism|example|pitfall|recap
                    template 取值：hook|concept|flow|compare|example|pitfall|recap

                    仅输出 JSON 数组，不要输出任何其他文字：
                    [{"title":"场景标题","role":"concept","template":"concept","durationSec":60,"keyPoint":"要解决的核心问题"}]
                    """.replace("{TONE_HINT}", toneHint(tone, examTrack));

            List<ChatMessage> messages = new ArrayList<>();
            messages.add(new SystemMessage(system));
            messages.add(new UserMessage(
                    "# 文档上下文\n" + context +
                    "\n\n# 生成要求\n目标时长：" + (targetMinutes != null ? targetMinutes : 10) + " 分钟。" +
                    (sectionContext != null && !sectionContext.isBlank()
                            ? "\n用户指定范围：" + sectionContext : "")));

            ChatResponse resp = chatJson(outlineModel, messages);
            String raw = resp.aiMessage().text();
            String json = extractJsonArray(raw);
            List<Map<String, Object>> list = objectMapper.readValue(json,
                    new TypeReference<List<Map<String, Object>>>() {});

            List<OutlineItem> items = new ArrayList<>();
            int targetSec = (targetMinutes != null ? targetMinutes : 10) * 60;
            for (Map<String, Object> item : list) {
                String title = item.get("title") instanceof String s ? s.trim() : "";
                if (title.isBlank()) continue;
                items.add(new OutlineItem(
                        items.size() + 1,
                        truncate(title, 80),
                        normalizeRole(item.get("role")),
                        normalizeTemplate(item.get("template")),
                        normalizeDuration(item.get("durationSec"), targetSec / Math.max(5, list.size())),
                        truncate(asText(item.get("keyPoint")), 200)
                ));
                if (items.size() >= 10) break;
            }
            if (items.size() >= 4) {
                log.info("讲解路线生成完成: scenes={}", items.size());
                return items;
            }
            log.warn("讲解路线场景不足，使用兜底路线: count={}", items.size());
            return fallbackOutline(targetMinutes, sectionContext);
        } catch (Exception e) {
            log.warn("讲解路线生成失败，使用兜底路线: {}", e.getMessage());
            return fallbackOutline(targetMinutes, sectionContext);
        }
    }

    /**
     * 生成单个讲解场景。主模型失败且输出可解析时，使用 outline 模型再试一次。
     */
    public SceneResult generateScene(Long docId, String docUuid, String sectionContext,
                                     Integer startChunk, Integer endChunk, String tone, String examTrack,
                                     int sceneNo, int totalScenes, OutlineItem item) {
        String context = buildSceneContext(docId, docUuid, sectionContext, startChunk, endChunk,
                item.title() + " " + item.keyPoint());
        String raw = callSceneLlm(sceneModel, context, tone, examTrack, sceneNo, totalScenes, item);
        SceneResult result = parseScene(raw, sceneNo, item);
        if (!result.ok() && raw != null) {
            log.warn("讲解场景主模型解析失败，使用 outline 模型重试: no={}, title={}", sceneNo, item.title());
            String raw2 = callSceneLlm(outlineModel, context, tone, examTrack, sceneNo, totalScenes, item);
            result = parseScene(raw2, sceneNo, item);
        }
        return result;
    }

    private String callSceneLlm(ChatModel model, String context, String tone, String examTrack,
                                int sceneNo, int totalScenes, OutlineItem item) {
        try {
            String system = """
                    你是一名面向学生自学的讲师。你要把一页讲义内容讲成一段像老师讲课一样的短视频片段。

                    输出必须是一个 JSON 对象，不要输出代码块或其他文字：
                    {
                      "title": "场景标题",
                      "role": "concept",
                      "template": "concept",
                      "durationSec": 60,
                      "visual": {
                        "headline": "画面主标题",
                        "subtitle": "一句话副题",
                        "bullets": ["要点1", "要点2"],
                        "steps": ["步骤1", "步骤2"],
                        "left": ["左侧对比1"],
                        "right": ["右侧对比2"],
                        "columns": [["表头1", "表头2"], ["单元格1", "单元格2"]],
                        "question": "开场问题",
                        "answer": "回答要点",
                        "takeaways": ["关键结论1", "关键结论2"]
                      },
                      "narrationSegments": [
                        {"text": "先说这一句讲解。", "action": "reveal:1", "visualStep": 1, "durationSec": 8}
                      ],
                      "sourceRefs": [{"chunkIndex": 1, "quote": "原文摘录"}]
                    }

                    硬性要求：
                    - narrationSegments 必须 2~5 段，每段 50~140 个中文字符，口语化，像老师对学生讲，不要书面复述。
                    - 每段必须包含 visualStep 整数：从 1 开始，同一画面可连续多段使用同一 visualStep；只有画面新增或切换内容时才加 1；禁止跳过中间步骤；最后一段必须等于该模板总画面步骤数。
                    - compare 模板中，action 的 reveal:N 对应表格第 N 行：reveal:0 只显示表头，reveal:1 显示第 1 行，reveal:2 显示第 2 行，以此类推。
                    - 每一段必须有具体信息增量：讲清"怎么理解、为什么、怎么用"；禁止空话、重复、模板套话和泛泛总结。
                    - 不要按固定顺序机械编排；根据 role 和 template 自由组织内容，但必须逻辑清晰，先让学习者建立问题或概念，再解释机制、应用或辨析。
                    - 事实锚定：所有概念、定义、公式和结论必须来自文档上下文；每条关键结论都要在 sourceRefs 中有对应 quote。
                    - 允许使用类比或补充解释，但旁白中必须明确说"打个比方/类比一下/补充一下"，不得把类比或扩展内容伪装成教材事实。
                    - visual 中所有文本都要精简，适合幻灯片展示。
                    - 根据模板填字段：hook 用 question；concept 用 headline+bullets；flow 用 steps；
                      compare 用 left/right 或 columns；example 用 question+answer+steps；pitfall 用 left/right；
                      recap 用 takeaways。
                    - sourceRefs 必须覆盖所有关键结论，最多 5 条；quote 必须逐字来自文档上下文，禁止改写、拼接或编造原文。

                    {TONE_HINT}
                    """.replace("{TONE_HINT}", toneHint(tone, examTrack));

            List<ChatMessage> messages = new ArrayList<>();
            messages.add(new SystemMessage(system));
            messages.add(new UserMessage(
                    "# 文档上下文\n" + context +
                    "\n\n# 本场景任务\n讲解文稿共 " + totalScenes + " 个场景，本场景是第 " + sceneNo +
                    " 个，标题：" + item.title() +
                    "\n教学角色：" + item.role() +
                    "\n视觉模板：" + item.template() +
                    "\n核心问题：" + item.keyPoint()));

            long start = System.currentTimeMillis();
            ChatResponse resp = chatJson(model, messages);
            long cost = System.currentTimeMillis() - start;
            String text = resp.aiMessage().text();
            log.info("讲解场景 LLM 调用: no={}, title={}, model={}, cost={}ms, outputLen={}",
                    sceneNo, item.title(), model == sceneModel ? "sceneModel" : "outlineModel",
                    cost, text != null ? text.length() : 0);
            return text;
        } catch (Exception e) {
            log.error("讲解场景 LLM 调用失败: no={}, error={}", sceneNo, e.getMessage());
            return null;
        }
    }

    private SceneResult parseScene(String raw, int sceneNo, OutlineItem item) {
        try {
            if (raw == null || raw.isBlank()) {
                return new SceneResult(sceneNo, item.title(), item.role(), item.template(),
                        item.durationSec(), "{}", "[]", "[]", "模型返回为空");
            }
            String json = extractJsonObject(raw);
            if (json == null) {
                return new SceneResult(sceneNo, item.title(), item.role(), item.template(),
                        item.durationSec(), "{}", "[]", "[]", "模型输出缺少 JSON 对象");
            }
            Map<String, Object> parsed = objectMapper.readValue(json,
                    new TypeReference<Map<String, Object>>() {});

            String title = parsed.get("title") instanceof String s && !s.isBlank()
                    ? truncate(s.trim(), 120) : item.title();
            String role = normalizeRole(parsed.get("role"));
            String template = normalizeTemplate(parsed.get("template"));
            int durationSec = normalizeDuration(parsed.get("durationSec"), item.durationSec());
            Map<String, Object> visual = normalizeVisual(parsed.get("visual"), title, item.keyPoint());
            List<Map<String, Object>> narration = normalizeNarrationWithSteps(
                    parsed.get("narrationSegments"), title, template, visual);
            List<Map<String, Object>> sourceRefs = normalizeSourceRefs(parsed.get("sourceRefs"));

            return new SceneResult(
                    sceneNo,
                    title,
                    role,
                    template,
                    durationSec,
                    objectMapper.writeValueAsString(visual),
                    objectMapper.writeValueAsString(narration),
                    objectMapper.writeValueAsString(sourceRefs),
                    null
            );
        } catch (Exception e) {
            log.warn("讲解场景 JSON 解析失败: no={}, error={}", sceneNo, e.getMessage());
            return new SceneResult(sceneNo, item.title(), item.role(), item.template(),
                    item.durationSec(), "{}", "[]", "[]", "JSON 解析失败，请重试");
        }
    }

    private String buildSceneContext(Long docId, String docUuid, String sectionContext,
                                     Integer startChunk, Integer endChunk, String query) {
        if (startChunk != null && endChunk != null) {
            String rangeContext = buildContextFromRange(docId, startChunk, endChunk);
            if (!rangeContext.isBlank()) return rangeContext;
        }
        if (sectionContext != null && !sectionContext.isBlank()) {
            String sectionContextText = buildContext(retrieveTopChunks(docUuid, 12,
                    sectionContext + " " + query));
            if (!sectionContextText.isBlank()) return sectionContextText;
        }
        return buildContext(retrieveTopChunks(docUuid, 12, query));
    }

    private List<OutlineItem> fallbackOutline(Integer targetMinutes, String sectionContext) {
        int targetSec = (targetMinutes != null ? targetMinutes : 10) * 60;
        int scenes = 6;
        int duration = Math.max(45, targetSec / scenes);
        String scope = sectionContext != null && !sectionContext.isBlank() ? sectionContext : "本节";
        List<OutlineItem> items = new ArrayList<>();
        items.add(new OutlineItem(1, scope + "先看什么", "hook", "hook", duration,
                "用问题引出本节要解决的核心困惑"));
        items.add(new OutlineItem(2, scope + "核心概念", "concept", "concept", duration,
                "准确理解本节最核心的概念和定义"));
        items.add(new OutlineItem(3, scope + "机制与流程", "mechanism", "flow", duration,
                "把核心机制拆成可讲解的步骤"));
        items.add(new OutlineItem(4, scope + "典型示例", "example", "example", duration,
                "用具体例子演示概念和机制怎么用"));
        items.add(new OutlineItem(5, scope + "常见误区", "pitfall", "pitfall", duration,
                "辨析容易混淆或写错的点"));
        items.add(new OutlineItem(6, scope + "本节小结", "recap", "recap", duration,
                "总结关键结论并留下记忆提示"));
        return items;
    }

    private String normalizeRole(Object value) {
        String role = asText(value);
        return ALLOWED_ROLES.contains(role) ? role : "concept";
    }

    private String normalizeTemplate(Object value) {
        String template = asText(value);
        return ALLOWED_TEMPLATES.contains(template) ? template : "concept";
    }

    private int normalizeDuration(Object value, int fallback) {
        if (value instanceof Number n) {
            int sec = n.intValue();
            return Math.max(25, Math.min(300, sec));
        }
        return Math.max(25, Math.min(300, fallback));
    }

    private Map<String, Object> normalizeVisual(Object value, String title, String keyPoint) {
        Map<String, Object> visual = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() instanceof String key) {
                    visual.put(key, entry.getValue());
                }
            }
        }
        visual.putIfAbsent("headline", title);
        visual.putIfAbsent("subtitle", keyPoint);
        visual.putIfAbsent("bullets", List.of(keyPoint != null && !keyPoint.isBlank() ? keyPoint : title));
        visual.putIfAbsent("steps", List.of("先理解背景", "再拆解机制", "最后看应用"));
        visual.putIfAbsent("left", List.of("常见理解"));
        visual.putIfAbsent("right", List.of("准确理解"));
        visual.putIfAbsent("columns", List.of(
                List.of("对比项", "说明"),
                List.of("示例", "结果")
        ));
        visual.putIfAbsent("question", title + "，我们该怎么理解？");
        visual.putIfAbsent("answer", keyPoint);
        visual.putIfAbsent("takeaways", List.of(keyPoint));
        return visual;
    }

    private List<Map<String, Object>> normalizeNarration(Object value, String fallbackTitle) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> map)) continue;
                Map<String, Object> segment = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (entry.getKey() instanceof String key) segment.put(key, entry.getValue());
                }
                String text = asText(segment.get("text"));
                if (text.isBlank()) continue;
                segment.put("text", truncate(text, 280));
                segment.putIfAbsent("action", "reveal:" + (result.size() + 1));
                segment.putIfAbsent("durationSec", 8);
                result.add(segment);
                if (result.size() >= 5) break;
            }
        }
        if (result.isEmpty()) {
            Map<String, Object> segment = new LinkedHashMap<>();
            segment.put("text", truncate(fallbackTitle + "。我们先从一个问题出发，再逐步拆解其中的关键机制。", 280));
            segment.put("action", "reveal:1");
            segment.put("durationSec", 8);
            result.add(segment);
        }
        return result;
    }

    private List<Map<String, Object>> normalizeNarrationWithSteps(
            Object value, String fallbackTitle, String template, Map<String, Object> visual) {
        List<Map<String, Object>> narration = normalizeNarration(value, fallbackTitle);
        if (narration == null || narration.isEmpty()) return narration;

        int maxStep = templateMaxStep(template, visual);
        int previous = 1;
        for (int i = 0; i < narration.size(); i++) {
            Map<String, Object> segment = narration.get(i);
            int step = parseVisualStep(
                    template, segment.get("visualStep"),
                    asText(segment.get("action")), i + 1, maxStep);
            if (step < previous) step = previous;
            if (step > previous + 1) step = previous + 1;
            if (step > maxStep) step = maxStep;
            segment.put("visualStep", step);
            previous = step;
        }
        if (previous < maxStep) {
            narration.get(narration.size() - 1).put("visualStep", maxStep);
        }
        return narration;
    }

    private int parseVisualStep(Object value, String action, int index, int maxStep) {
        if (value instanceof Number n) {
            return Math.max(1, Math.min(maxStep, n.intValue()));
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                int step = Integer.parseInt(s.trim());
                return Math.max(1, Math.min(maxStep, step));
            } catch (NumberFormatException ignored) {}
        }
        if ("reveal:all".equalsIgnoreCase(action)) return maxStep;
        if ("reveal:question".equalsIgnoreCase(action)) return 1;
        if (action != null && action.startsWith("reveal:")) {
            try {
                int step = Integer.parseInt(action.substring("reveal:".length()).trim());
                return Math.max(1, Math.min(maxStep, step == 0 ? 1 : step));
            } catch (NumberFormatException ignored) {}
        }
        return Math.max(1, Math.min(maxStep, index));
    }

    private int parseVisualStep(String template, Object value, String action, int index, int maxStep) {
        if ("compare".equals(template) && action != null && action.startsWith("reveal:")) {
            if ("reveal:all".equalsIgnoreCase(action)) return maxStep;
            try {
                int row = Integer.parseInt(action.substring("reveal:".length()).trim());
                // Step 1 is the table header; reveal:N targets row N+1.
                return Math.max(1, Math.min(maxStep, row + 1));
            } catch (NumberFormatException ignored) {
                return parseVisualStep(value, action, index, maxStep);
            }
        }
        return parseVisualStep(value, action, index, maxStep);
    }

    private int templateMaxStep(String template, Map<String, Object> visual) {
        int bullets = listSize(visual.get("bullets"));
        int steps = listSize(visual.get("steps"));
        int left = listSize(visual.get("left"));
        int right = listSize(visual.get("right"));
        int columns = listSize(visual.get("columns"));
        int takeaways = listSize(visual.get("takeaways"));
        String t = template == null ? "concept" : template;
        return switch (t) {
            case "hook", "concept" -> 1 + Math.max(1, bullets);
            case "flow" -> 1 + Math.max(1, steps);
            case "compare" -> columns > 1 ? columns : 1 + Math.max(1, Math.max(left, right));
            case "example" -> 2 + Math.max(0, steps);
            case "pitfall" -> 1 + Math.max(1, Math.max(left, right));
            case "recap" -> 1 + Math.max(1, takeaways);
            default -> 1 + Math.max(1, bullets);
        };
    }

    private int listSize(Object value) {
        return value instanceof List<?> list ? list.size() : 0;
    }

    private List<Map<String, Object>> normalizeSourceRefs(Object value) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> map)) continue;
                Map<String, Object> ref = new LinkedHashMap<>();
                ref.put("chunkIndex", map.get("chunkIndex"));
                ref.put("quote", truncate(asText(map.get("quote")), 300));
                result.add(ref);
                if (result.size() >= 8) break;
            }
        }
        return result;
    }

    private String asText(Object value) {
        if (value == null) return "";
        if (value instanceof String s) return s.trim();
        return String.valueOf(value).trim();
    }

    private String toneHint(String tone, String examTrack) {
        if ("EXAM".equalsIgnoreCase(tone)) {
            return "当前是应试讲解。"
                    + (examTrack != null && !examTrack.isBlank()
                            ? "考试赛道：" + examTrackLabel(examTrack) + "。"
                            : "")
                    + "按该赛道的真题语感组织讲解，突出考点、采分点、易混辨析、常见陷阱和考试问法；结论要直接可作答，不要停留在泛泛理解。";
        }
        return "当前是理解型讲解：先讲懂原理和直觉，再在合适位置自然点出考点、常考问法和易错点，避免堆砌术语。";
    }

    private String examTrackLabel(String track) {
        return switch (track) {
            case "KAOYAN_ZHUANYE" -> "考研专业课";
            case "KAOGONG_GONGJI" -> "考公公共基础";
            case "KAOGONG_XINGCE" -> "考公行测";
            case "KAOGONG_SHENLUN" -> "考公申论";
            case "KAOYAN_ZHENGZHI" -> "考研政治";
            case "KAOYAN_ENGLISH" -> "考研英语";
            case "KAOYAN_MATH" -> "考研数学";
            default -> "自定义考试";
        };
    }
}
