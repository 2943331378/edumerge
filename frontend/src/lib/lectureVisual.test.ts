import { describe, expect, it } from "vitest";
import type { LectureScene } from "./lecture";
import { getSceneFinalStep, resolveVisualStep } from "./lectureVisual";

function scene(narrationSegments: LectureScene["narrationSegments"]): LectureScene {
  return {
    sceneNo: 1,
    title: "测试场景",
    role: "concept",
    template: "concept",
    durationSec: 60,
    status: "COMPLETE",
    visual: {
      headline: "核心概念",
      bullets: ["要点一", "要点二"],
    },
    narrationSegments,
    sourceRefs: [],
  };
}

function compareScene(narrationSegments: LectureScene["narrationSegments"]): LectureScene {
  return {
    sceneNo: 2,
    title: "对比场景",
    role: "concept",
    template: "compare",
    durationSec: 60,
    status: "COMPLETE",
    visual: {
      headline: "四型鉴别",
      columns: [
        ["证型", "主症"],
        ["气滞血瘀", "刺痛固定"],
        ["寒湿痹阻", "冷痛遇寒"],
        ["痰湿阻络", "沉重僵硬"],
        ["肝肾亏虚", "酸软无力"],
      ],
    },
    narrationSegments,
    sourceRefs: [],
  };
}

describe("lectureVisual", () => {
  it("keeps the same visual step across multiple narration segments", () => {
    const s = scene([
      { text: "第一段", visualStep: 1 },
      { text: "第二段仍讲同一画面", visualStep: 1 },
      { text: "第三段切到新画面", visualStep: 2 },
    ]);

    expect(resolveVisualStep(s, s.narrationSegments[0], 0)).toBe(1);
    expect(resolveVisualStep(s, s.narrationSegments[1], 1)).toBe(1);
    expect(resolveVisualStep(s, s.narrationSegments[2], 2)).toBe(2);
    expect(getSceneFinalStep(s)).toBe(3);
    expect(resolveVisualStep(s, s.narrationSegments[2], 3)).toBe(3);
  });

  it("falls back to legacy action hints when visualStep is missing", () => {
    const s = scene([
      { text: "先看问题", action: "reveal:question" },
      { text: "再看要点", action: "reveal:2" },
    ]);

    expect(resolveVisualStep(s, s.narrationSegments[0], 0)).toBe(1);
    expect(resolveVisualStep(s, s.narrationSegments[1], 1)).toBe(2);
  });

  it("maps compare table rows from reveal:N even when visualStep is stale", () => {
    const s = compareScene([
      { text: "总起", action: "reveal:0", visualStep: 1 },
      { text: "气滞血瘀", action: "reveal:1", visualStep: 1 },
      { text: "寒湿痹阻", action: "reveal:2", visualStep: 2 },
      { text: "痰湿阻络", action: "reveal:3", visualStep: 3 },
      { text: "肝肾亏虚", action: "reveal:4", visualStep: 5 },
    ]);

    expect(resolveVisualStep(s, s.narrationSegments[0], 0)).toBe(1);
    expect(resolveVisualStep(s, s.narrationSegments[1], 1)).toBe(2);
    expect(resolveVisualStep(s, s.narrationSegments[2], 2)).toBe(3);
    expect(resolveVisualStep(s, s.narrationSegments[3], 3)).toBe(4);
    expect(resolveVisualStep(s, s.narrationSegments[4], 4)).toBe(5);
  });
});
