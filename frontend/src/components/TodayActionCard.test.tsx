import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { TodayActionCard } from "./TodayActionCard";

const getLearnerDashboardMock = vi.fn();

vi.mock("@/lib/api", () => ({
  getLearnerDashboard: (...args: unknown[]) => getLearnerDashboardMock(...args),
}));

function renderCard(hasSessions = true) {
  return render(
    <TodayActionCard hasSessions={hasSessions} onAction={vi.fn()} />,
  );
}

describe("TodayActionCard", () => {
  beforeEach(() => {
    getLearnerDashboardMock.mockReset();
    localStorage.clear();
    localStorage.removeItem("edumerge_today_action_dismissed");
  });

  it("renders nothing when user has no sessions", () => {
    const { container } = renderCard(false);
    expect(container.firstChild).toBeNull();
  });

  it("shows visible error with retry when dashboard load fails（错误不伪装成「没有到期」）", async () => {
    getLearnerDashboardMock.mockRejectedValue(new Error("network"));
    const { container } = renderCard(true);
    expect(await screen.findByText("复习提醒加载失败")).toBeInTheDocument();
    // 骨架期间不显示正文卡片
    expect(container.textContent).not.toContain("闪卡待复习");
  });

  it("clicking retry calls the API again", async () => {
    getLearnerDashboardMock.mockRejectedValueOnce(new Error("network"));
    renderCard(true);
    await screen.findByText("复习提醒加载失败");
    getLearnerDashboardMock.mockResolvedValue({
      dueDocs: [{ docId: 1, docName: "讲义", dueCount: 5 }],
    });
    fireEvent.click(screen.getByRole("button", { name: /重试/ }));
    await waitFor(() => {
      expect(getLearnerDashboardMock).toHaveBeenCalledTimes(2);
    });
  });

  it("shows due-card action when data has due flashcards", async () => {
    getLearnerDashboardMock.mockResolvedValue({
      dueDocs: [{ docId: 1, docName: "操作系统讲义", dueCount: 5 }],
    });
    renderCard(true);
    expect(await screen.findByText(/5 张/)).toBeInTheDocument();
    expect(screen.getByText(/闪卡待复习/)).toBeInTheDocument();
  });

  it("renders nothing when there are no due flashcards", async () => {
    getLearnerDashboardMock.mockResolvedValue({ dueDocs: [] });
    const { container } = renderCard(true);
    // 等待请求落定后仍不应渲染任何内容
    await waitFor(() => expect(getLearnerDashboardMock).toHaveBeenCalledTimes(1));
    expect(container.firstChild).toBeNull();
  });
});
