package com.edumerge.ai;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 主观题批改结果 POJO — 与 LLM 输出的 JSON 结构一一对应
 */
@Data
public class EssayFeedback {

    /** 评分 0-100 */
    private int score;

    /** 采分点核对: [{point, status(FULL|PARTIAL|MISSED), note}] */
    private List<Map<String, String>> pointCheck;

    /** 逐段批注: [{quote, comment}] */
    private List<Map<String, String>> paragraphComments;

    /** 亮点 2-4 条 */
    private List<String> strengths;

    /** 不足 2-4 条 */
    private List<String> weaknesses;

    /** 改进建议 2-4 条 */
    private List<String> suggestions;

    /** 参考要点 (300 字以内) */
    private String referenceAnswer;
}
