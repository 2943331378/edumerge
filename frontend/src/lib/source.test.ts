import { describe, it, expect } from "vitest";
import {
  buildSourceHref,
  classifySourceError,
  findChunk,
  hasTrustworthyScore,
  isOutlineMissingError,
  isValidChunkIndex,
  locateSection,
  parseSourceParams,
  resolveDocId,
} from "./source";
import type { OutlineSection } from "./api";

const UUID = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";

describe("buildSourceHref", () => {
  it("accepts the compact UUID emitted by the real upload pipeline", () => {
    const id = "2a61265544ed4ac6a89654080580ef76";
    expect(buildSourceHref(id, 0)).toBe(`/source?documentId=${id}&chunk=0`);
    expect(parseSourceParams({ documentId: id, chunk: "0" })).toEqual({
      ok: true, target: { documentId: id, chunkIndex: 0 },
    });
  });

  it("builds a stable deep link with documentId and chunk", () => {
    expect(buildSourceHref(UUID, 7)).toBe(`/source?documentId=${UUID}&chunk=7`);
  });

  it("returns null for invalid uuid or chunk index instead of defaulting", () => {
    expect(buildSourceHref("not-a-uuid", 1)).toBeNull();
    expect(buildSourceHref(UUID, undefined)).toBeNull();
    expect(buildSourceHref(UUID, null)).toBeNull();
    expect(buildSourceHref(UUID, -1)).toBeNull();
    expect(buildSourceHref(UUID, 1.5)).toBeNull();
    expect(buildSourceHref(UUID, Number.NaN)).toBeNull();
  });
});

describe("parseSourceParams", () => {
  it("accepts a valid uuid and numeric chunk", () => {
    expect(parseSourceParams({ documentId: UUID, chunk: "12" })).toEqual({
      ok: true,
      target: { documentId: UUID, chunkIndex: 12 },
    });
  });

  it("rejects missing chunk rather than falling back to 0", () => {
    expect(parseSourceParams({ documentId: UUID, chunk: null })).toEqual({ ok: false, reason: "invalid-chunk" });
    expect(parseSourceParams({ documentId: UUID })).toEqual({ ok: false, reason: "invalid-chunk" });
  });

  it("rejects non-numeric, negative, or fractional chunk values", () => {
    for (const chunk of ["abc", "-1", "1.5", "1e3", "", " 2"]) {
      expect(parseSourceParams({ documentId: UUID, chunk })).toEqual({ ok: false, reason: "invalid-chunk" });
    }
  });

  it("reports missing or malformed documentId", () => {
    expect(parseSourceParams({ documentId: null, chunk: "1" })).toEqual({ ok: false, reason: "missing-document" });
    expect(parseSourceParams({ documentId: "abc", chunk: "1" })).toEqual({ ok: false, reason: "invalid-document" });
  });

  it("normalizes uuid case so it matches session docUuid", () => {
    const parsed = parseSourceParams({ documentId: UUID.toUpperCase(), chunk: "0" });
    expect(parsed).toEqual({ ok: true, target: { documentId: UUID, chunkIndex: 0 } });
  });
});

describe("resolveDocId", () => {
  const sessions = [
    { docId: 10, docUuid: UUID },
    { docId: 11, docUuid: null },
  ];

  it("resolves documentId to numeric docId", () => {
    expect(resolveDocId(sessions, UUID)).toBe(10);
    expect(resolveDocId(sessions, UUID.toUpperCase())).toBe(10);
  });

  it("returns null when no session matches (not found, not 0)", () => {
    expect(resolveDocId(sessions, "00000000-0000-0000-0000-000000000000")).toBeNull();
    expect(resolveDocId([], UUID)).toBeNull();
  });
});

describe("findChunk", () => {
  const chunks = [
    { chunkIndex: 0, content: "a" },
    { chunkIndex: 2, content: "c" },
  ];

  it("matches exact chunkIndex only", () => {
    expect(findChunk(chunks, 2)?.content).toBe("c");
    expect(findChunk(chunks, 1)).toBeNull();
  });
});

describe("locateSection", () => {
  const tree: OutlineSection[] = [
    {
      id: "1", title: "第一章", level: 1, startChunk: 0, endChunk: 9, children: [
        { id: "1.1", title: "1.1 概念", level: 2, startChunk: 0, endChunk: 4, children: [
          { id: "1.1.1", title: "1.1.1 定义", level: 3, startChunk: 3, endChunk: 4, children: [] },
        ] },
        { id: "1.2", title: "1.2 方法", level: 2, startChunk: 5, endChunk: 9, children: [] },
      ] },
    { id: "2", title: "第二章", level: 1, startChunk: 10, endChunk: 19, children: [] },
  ];

  it("returns the deepest section containing the chunk with its title path", () => {
    const loc = locateSection(tree, 3);
    expect(loc?.section.id).toBe("1.1.1");
    expect(loc?.titles).toEqual(["第一章", "1.1 概念", "1.1.1 定义"]);
  });

  it("uses closed intervals on both ends", () => {
    expect(locateSection(tree, 9)?.section.id).toBe("1.2");
    expect(locateSection(tree, 10)?.section.id).toBe("2");
  });

  it("returns null when no section covers the chunk or outline is absent", () => {
    expect(locateSection(tree, 25)).toBeNull();
    expect(locateSection(undefined, 1)).toBeNull();
  });

  it("ignores sections without numeric chunk bounds", () => {
    const sparse: OutlineSection[] = [{ id: "x", title: "无区间", level: 1, children: [] }];
    expect(locateSection(sparse, 0)).toBeNull();
  });
});

describe("hasTrustworthyScore", () => {
  it("hides score for lexical fallback results", () => {
    expect(hasTrustworthyScore({ score: 1, retrievalMode: "lexical_fallback" })).toBe(false);
    expect(hasTrustworthyScore({ score: 0.9, retrievalMode: null })).toBe(true);
    expect(hasTrustworthyScore({ score: 0.9 })).toBe(true);
    expect(hasTrustworthyScore({ score: Number.NaN })).toBe(false);
  });
});

describe("error classification", () => {
  it("classifies permission and auth failures as forbidden", () => {
    expect(classifySourceError(new Error("无权访问此文档")).kind).toBe("forbidden");
    expect(classifySourceError(new Error("登录已过期，请重新登录")).kind).toBe("forbidden");
  });

  it("treats other failures as retryable network errors", () => {
    expect(classifySourceError(new Error("Failed to fetch")).kind).toBe("network");
    expect(classifySourceError(new TypeError("boom")).kind).toBe("network");
    expect(classifySourceError("unknown").kind).toBe("network");
  });

  it("distinguishes outline-not-generated from outline failure", () => {
    expect(isOutlineMissingError(new Error("文档大纲尚未生成"))).toBe(true);
    expect(isOutlineMissingError(new Error("Failed to fetch"))).toBe(false);
  });
});

describe("isValidChunkIndex", () => {
  it("accepts only non-negative safe integers", () => {
    expect(isValidChunkIndex(0)).toBe(true);
    expect(isValidChunkIndex(-0.5)).toBe(false);
    expect(isValidChunkIndex("1")).toBe(false);
  });
});
