import { render, screen, fireEvent } from "@testing-library/react";
import { describe, it, expect } from "vitest";
import { LearningPath, type StepDef } from "./learning-path";
import { BookOpen, Upload, NotebookText, GitFork, Layers, HelpCircle } from "lucide-react";

const STEPS: StepDef[] = [
  { id: 1, label: "文档大纲", icon: Upload },
  { id: 2, label: "生成笔记", icon: NotebookText },
  { id: 3, label: "查看导图", icon: GitFork },
  { id: 4, label: "练卡片", icon: Layers },
  { id: 5, label: "做测验", icon: HelpCircle },
  { id: 6, label: "学习日志", icon: BookOpen },
];

describe("LearningPath 生成中呼吸环（Batch 3）", () => {
  it("折叠态：生成中的步骤圆点呼吸（animate-tab-glow）", () => {
    const { container } = render(
      <LearningPath
        steps={STEPS}
        currentStep={1}
        completedSteps={new Set()}
        generatingSteps={new Set([4])}
        onStepClick={() => {}}
      />,
    );
    expect(container.querySelectorAll(".animate-tab-glow").length).toBeGreaterThan(0);
  });

  it("展开态：生成中步骤的指示条呼吸且 aria-label 标注「生成中」", () => {
    render(
      <LearningPath
        steps={STEPS}
        currentStep={1}
        completedSteps={new Set()}
        generatingSteps={new Set([4])}
        onStepClick={() => {}}
      />,
    );
    // 折叠态默认，先展开
    fireEvent.click(screen.getByTitle("展开学习路径"));
    const stepBtn = screen.getByRole("button", { name: /步骤 4：练卡片（生成中）/ });
    expect(stepBtn).toBeInTheDocument();
    // 图标容器呼吸
    expect(stepBtn.querySelector(".animate-tab-glow")).not.toBeNull();
  });

  it("无生成中步骤时不出现呼吸元素", () => {
    const { container } = render(
      <LearningPath
        steps={STEPS}
        currentStep={1}
        completedSteps={new Set()}
        onStepClick={() => {}}
      />,
    );
    expect(container.querySelector(".animate-tab-glow")).toBeNull();
  });
});
