import { renderHook, act } from "@testing-library/react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { useUploadState } from "./useUploadState";

const uploadDocumentMock = vi.fn();
const listSessionsMock = vi.fn();

vi.mock("@/lib/api", () => ({
  uploadDocument: (...args: unknown[]) => uploadDocumentMock(...args),
  listSessions: (...args: unknown[]) => listSessionsMock(...args),
}));

const SESSION = { id: 1, fileName: "新讲义.pdf", docStatus: "COMPLETED" };

function setup(hasActiveSession: boolean) {
  const loadSessions = vi.fn().mockResolvedValue(undefined);
  const setActiveSession = vi.fn();
  const setCurrentStep = vi.fn();
  const onUploadComplete = vi.fn();
  const { result } = renderHook(() =>
    useUploadState(loadSessions, setActiveSession, setCurrentStep, onUploadComplete, hasActiveSession),
  );
  return { result, loadSessions, setActiveSession, setCurrentStep, onUploadComplete };
}

/** Batch 3：上传完成不再劫持用户正在学习的上下文 */
describe("useUploadState 上传不劫持", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    uploadDocumentMock.mockResolvedValue({ fileName: "新讲义.pdf", sessionId: 2 });
    listSessionsMock.mockResolvedValue([SESSION]);
  });

  it("有正在学习的会话时：只刷新列表，不切换 activeSession/步骤", async () => {
    const { result, setActiveSession, setCurrentStep, onUploadComplete } = setup(true);
    await act(async () => {
      await result.current.handleUpload(new File(["x"], "新讲义.pdf"));
    });
    expect(setActiveSession).not.toHaveBeenCalled();
    expect(setCurrentStep).not.toHaveBeenCalled();
    // 完成回调仍正常触发（folder 建议等后续流程不受影响）
    expect(onUploadComplete).toHaveBeenCalledWith({ fileName: "新讲义.pdf", sessionId: 2 });
  });

  it("无会话时：维持自动选中新文档的既有行为", async () => {
    const { result, setActiveSession, setCurrentStep } = setup(false);
    await act(async () => {
      await result.current.handleUpload(new File(["x"], "新讲义.pdf"));
    });
    expect(setActiveSession).toHaveBeenCalledWith(SESSION);
    expect(setCurrentStep).toHaveBeenCalledWith(1);
  });
});
