import { describe, it, expect } from "vitest";
import { evidenceSourceType, formatMemoryTime, sourceJumpHref } from "./memoryTrace";

describe("evidenceSourceType", () => {
  it("识别三类白名单主键", () => {
    expect(evidenceSourceType("quizAttemptId=5, scorePercent=40.0")).toBe("QUIZ_ATTEMPT");
    expect(evidenceSourceType("flashcardId=3, quality=1, easeFactor=2.10")).toBe("FLASHCARD");
    expect(evidenceSourceType("chatHistoryId=9")).toBe("CHAT_HISTORY");
  });

  it("非法或无来源的 evidence 返回 null", () => {
    expect(evidenceSourceType(undefined)).toBeNull();
    expect(evidenceSourceType("")).toBeNull();
    expect(evidenceSourceType("defaultMode=EXPLAIN")).toBeNull();
    expect(evidenceSourceType("quizAttemptId=abc")).toBeNull();
    expect(evidenceSourceType("quizAttemptId=0")).toBeNull();
    expect(evidenceSourceType("quizAttemptId=5, chatHistoryId=9")).toBeNull();
  });
});

describe("sourceJumpHref / formatMemoryTime", () => {
  it("生成深链到对应文档步骤", () => {
    expect(sourceJumpHref(7, 5)).toBe("/?doc=7&step=5");
  });

  it("时间格式化不经时区换算", () => {
    expect(formatMemoryTime("2024-05-01T10:20:30")).toBe("2024-05-01 10:20");
    expect(formatMemoryTime(null)).toBe("");
  });
});
