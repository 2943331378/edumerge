import type { LectureScene, LectureVisual, NarrationSegment } from "./lecture";

/**
 * Visual step model:
 * - step 1 is the base/title state.
 * - each following step reveals one more item/row.
 * - narration segments may stay on the same step while they explain the same picture.
 */

function listSize(value: unknown): number {
  return Array.isArray(value) ? value.length : 0;
}

export function getTemplateMaxStep(
  template: string | undefined,
  visual: LectureVisual,
): number {
  const bullets = listSize(visual.bullets);
  const steps = listSize(visual.steps);
  const left = listSize(visual.left);
  const right = listSize(visual.right);
  const columns = listSize(visual.columns);
  const takeaways = listSize(visual.takeaways);

  switch (template) {
    case "hook":
    case "concept":
      return 1 + Math.max(1, bullets);
    case "flow":
      return 1 + Math.max(1, steps);
    case "compare":
      return columns > 1 ? columns : 1 + Math.max(1, Math.max(left, right));
    case "example":
      return 2 + Math.max(0, steps);
    case "pitfall":
      return 1 + Math.max(1, Math.max(left, right));
    case "recap":
      return 1 + Math.max(1, takeaways);
    default:
      return 1 + Math.max(1, bullets);
  }
}

export function getSceneFinalStep(scene: LectureScene): number {
  return getTemplateMaxStep(scene.template, scene.visual ?? {});
}

export function resolveVisualStep(
  scene: LectureScene,
  segment: NarrationSegment | undefined,
  segmentIndex: number,
): number {
  const max = getSceneFinalStep(scene);
  if (segmentIndex >= scene.narrationSegments.length) return max;
  const action = segment?.action ?? "";
  if (scene.template === "compare") {
    if (action === "reveal:all") return max;
    const rowMatch = action.match(/^reveal:(\d+)$/);
    if (rowMatch) {
      return Math.min(max, Math.max(1, Number(rowMatch[1]) + 1));
    }
  }
  if (segment && typeof segment.visualStep === "number" && segment.visualStep > 0) {
    return Math.min(max, Math.max(1, Math.round(segment.visualStep)));
  }

  if (action === "reveal:all") return max;
  if (action === "reveal:question") return 1;
  const match = action.match(/^reveal:(\d+)$/);
  if (match) {
    const step = Number(match[1]);
    return Math.min(max, Math.max(1, step === 0 ? 1 : step));
  }
  return Math.min(max, Math.max(1, segmentIndex + 1));
}
