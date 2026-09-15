package com.edumerge.ai.prompt;

/**
 * 数学公式输出规范 — 供各 Prompt 装配器共享。
 *
 * 前端统一用 remark-math + rehype-katex 渲染（见 frontend MathMarkdown / MessageBubble），
 * LLM 输出必须遵守本规范才能正确渲染：
 * - 仅支持 $ / $$ 定界符（前端会把 \( \) \[ \] 兜底转换，但禁止生成可减少歧义）；
 * - 花括号字面量必须转义，否则渲染时被当作分组吞掉（如 \max\{\Delta x_i\}）；
 * - 微分前用薄空格 \,，LLM 常误写成逗号导致积分式出现多余逗号。
 */
public final class MathFormatRules {

    private MathFormatRules() {}

    public static final String RULES = """
            # 数学公式规范（内容含公式时必须遵守）
            - 行内公式用 $...$，独立公式块用 $$...$$；禁止使用 \\(...\\) 和 \\[...\\] 分隔符
            - LaTeX 命令的反斜杠必须完整输出，如 \\int、\\sum、\\Delta、\\xi、\\cdots、\\lim、\\to、\\frac
            - 公式中的字面花括号必须转义：写 \\{ \\}，例如 \\max\\{\\Delta x_i\\}；仅作分组的 {} 不需要转义
            - 积分/求和与微分之间用薄空格 \\,，例如 \\int_a^b f(x)\\,dx；禁止写成逗号
            - 独立公式块（$$...$$）前后各留一个空行，不要嵌在列表项或表格单元格内部
            """;
}
