package com.edumerge.ai;

import com.edumerge.enums.TutorMode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 提示词契约锁定（T1.2）—— 只验证静态指令包含关键条款，防止未来误删；
 * <b>不</b>构成对真实模型引用遵循度的验证（那需要固定问题集的真实模型对照，
 * 见 docs/research/notebooklm-implementation-report.md 的评估协议）。
 */
class PedagogyPolicyTest {

    private final PedagogyPolicy policy = new PedagogyPolicy();

    @Test
    void explainPromptRequiresClaimLevelCitationsAndForbidsFabricatedNumbers() {
        String prompt = policy.systemPromptFor(TutorMode.EXPLAIN, true);
        // 论断级引用指令存在
        assertTrue(prompt.contains("论断级引用"), "缺少论断级引用指令");
        // 禁止编造标号 + 保持连贯（避免机械逐句标注）
        assertTrue(prompt.contains("禁止编造标号"), "缺少禁止编造标号约束");
        assertTrue(prompt.contains("过渡句"), "缺少非机械标注的连贯性约束");
        // 末尾参考区保留且不新增未引用编号
        assertTrue(prompt.contains("参考"), "缺少末尾参考区");
        assertTrue(prompt.contains("不新增未引用的编号"), "缺少汇总约束");
        // 拒答指令未被破坏
        assertTrue(prompt.contains("未找到相关内容"), "拒答指令丢失");
    }

    @Test
    void socraticPromptAnchorsFactsButNotQuestions() {
        String prompt = policy.systemPromptFor(TutorMode.SOCRATIC, true);
        assertTrue(prompt.contains("论断级引用"));
        assertTrue(prompt.contains("引导性问题本身不标注"));
        assertTrue(prompt.contains("未找到相关内容"));
    }

    @Test
    void examPromptKeepsOriginalEvidenceSectionWithClaimCitations() {
        String prompt = policy.systemPromptFor(TutorMode.EXAM, true);
        assertTrue(prompt.contains("论断级引用"));
        assertTrue(prompt.contains("【原文依据】"));
        assertTrue(prompt.contains("不新增未引用的编号"));
    }

    @Test
    void noContextRefusalPromptIsPreserved() {
        String prompt = policy.systemPromptFor(TutorMode.EXPLAIN, false);
        assertTrue(prompt.contains("未找到相关内容"));
        assertTrue(prompt.contains("不要猜测或编造"));
        // 无上下文路径不出现引用指令（没有可引用的段落）
        assertFalse(prompt.contains("[段落"), "无上下文提示词不应含引用指令");
    }
}
