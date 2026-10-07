import { useState, useCallback, useEffect } from "react";

const TOTAL_STEPS = 6;
const STEP_STORAGE_KEY = "edumerge_step";

/** 读取持久化的步骤（仅客户端；SSR/存储异常回退 1） */
function readStoredStep(): number {
  try {
    const v = Number(sessionStorage.getItem(STEP_STORAGE_KEY));
    return v >= 1 && v <= TOTAL_STEPS ? v : 1;
  } catch {
    return 1;
  }
}

export function useStepNavigation() {
  // 服务端与首帧渲染 1（与 auth 门禁的 spinner 输出一致，无 hydration 错配窗口）
  const [currentStep, setCurrentStep] = useState(1);

  // 客户端挂载后恢复上次所在步骤（刷新/返回不丢学习位置）
  useEffect(() => {
    const stored = readStoredStep();
    if (stored !== 1) setCurrentStep(stored);
  }, []);

  useEffect(() => {
    try { sessionStorage.setItem(STEP_STORAGE_KEY, String(currentStep)); } catch { /* ignore */ }
  }, [currentStep]);

  const goStep = useCallback((s: number) => {
    if (s >= 1 && s <= TOTAL_STEPS) setCurrentStep(s);
  }, []);

  const goNext = useCallback(() => {
    setCurrentStep((prev) => Math.min(prev + 1, TOTAL_STEPS));
  }, []);

  const goPrev = useCallback(() => {
    setCurrentStep((prev) => Math.max(prev - 1, 1));
  }, []);

  return { currentStep, setCurrentStep, goStep, goNext, goPrev };
}
