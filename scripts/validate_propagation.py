#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
EduMerge Agent Phase 1 — 掌握度传播算法 手工验证脚本

用法:
  1. 从 MySQL 导出 quiz_attempts 最近30天数据为 CSV
  2. 手动标记 10+ 个知识图谱概念之间的 prerequisite 依赖关系
  3. 运行: python validate_propagation.py

输出: 预测准确率 (Agent 推荐的 Top-3 概念中, 学生下次测验确实出错的比例)
"""

import json
import math
import sys
from collections import defaultdict

# Force UTF-8 on Windows
if sys.platform == "win32":
    import io
    sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8")

# ============================================================
# 模拟数据 —— 替换为你的真实数据
# ============================================================

# quiz_attempts 模拟: [{quizId, conceptId, correct}]
# 一个学生做了 50 道题, 涉及 12 个概念
QUIZ_ATTEMPTS = [
    # 概念1: 线性表 (掌握好)
    {"quizId": 1, "conceptId": 1, "correct": True},
    {"quizId": 2, "conceptId": 1, "correct": True},
    {"quizId": 3, "conceptId": 1, "correct": True},
    {"quizId": 4, "conceptId": 1, "correct": False},
    # 概念2: 栈与队列 (掌握一般)
    {"quizId": 5, "conceptId": 2, "correct": True},
    {"quizId": 6, "conceptId": 2, "correct": False},
    {"quizId": 7, "conceptId": 2, "correct": True},
    {"quizId": 8, "conceptId": 2, "correct": False},
    # 概念3: 二叉树 (薄弱!)
    {"quizId": 9,  "conceptId": 3, "correct": False},
    {"quizId": 10, "conceptId": 3, "correct": False},
    {"quizId": 11, "conceptId": 3, "correct": False},
    {"quizId": 12, "conceptId": 3, "correct": True},
    # 概念4: 二叉搜索树 (薄弱)
    {"quizId": 13, "conceptId": 4, "correct": False},
    {"quizId": 14, "conceptId": 4, "correct": True},
    {"quizId": 15, "conceptId": 4, "correct": False},
    {"quizId": 16, "conceptId": 4, "correct": False},
    # 概念5: 平衡树/AVL (未测验, 但依赖概念3,4)
    # 概念6: B/B+树 (未测验, 但依赖概念3,4,5)
    # 概念7: 图的基本概念 (掌握好)
    {"quizId": 17, "conceptId": 7, "correct": True},
    {"quizId": 18, "conceptId": 7, "correct": True},
    {"quizId": 19, "conceptId": 7, "correct": True},
    {"quizId": 20, "conceptId": 7, "correct": True},
    # 概念8: 图的遍历 (掌握好)
    {"quizId": 21, "conceptId": 8, "correct": True},
    {"quizId": 22, "conceptId": 8, "correct": True},
    {"quizId": 23, "conceptId": 8, "correct": False},
    {"quizId": 24, "conceptId": 8, "correct": True},
    # 概念9: 最小生成树 (未测验, 依赖概念7,8)
    # 概念10: 最短路径 (未测验, 依赖概念7,8,9)
    # 概念11: 散列表 (掌握一般)
    {"quizId": 25, "conceptId": 11, "correct": True},
    {"quizId": 26, "conceptId": 11, "correct": False},
    {"quizId": 27, "conceptId": 11, "correct": True},
    # 概念12: 排序算法 (中等)
    {"quizId": 28, "conceptId": 12, "correct": True},
    {"quizId": 29, "conceptId": 12, "correct": True},
    {"quizId": 30, "conceptId": 12, "correct": False},
    {"quizId": 31, "conceptId": 12, "correct": True},
    {"quizId": 32, "conceptId": 12, "correct": False},
]

# 概念名称
CONCEPT_NAMES = {
    1: "线性表", 2: "栈与队列", 3: "二叉树",
    4: "二叉搜索树", 5: "平衡树/AVL", 6: "B/B+树",
    7: "图的基本概念", 8: "图的遍历", 9: "最小生成树",
    10: "最短路径", 11: "散列表", 12: "排序算法"
}

# prerequisite 边: source → target (source 是 target 的前置知识)
# 即: 要学 target, 必须先掌握 source
PREREQUISITE_EDGES = [
    (1, 2),   # 线性表 → 栈与队列
    (1, 3),   # 线性表 → 二叉树
    (3, 4),   # 二叉树 → 二叉搜索树
    (4, 5),   # 二叉搜索树 → 平衡树
    (5, 6),   # 平衡树 → B/B+树
    (4, 6),   # 二叉搜索树 → B/B+树
    (7, 8),   # 图的基本概念 → 图的遍历
    (7, 9),   # 图的基本概念 → 最小生成树
    (8, 9),   # 图的遍历 → 最小生成树
    (9, 10),  # 最小生成树 → 最短路径
    (8, 10),  # 图的遍历 → 最短路径
    (1, 11),  # 线性表 → 散列表
    (11, 12), # 散列表 → 排序算法
]

# "真实"未来测验结果 (模拟下次测验 TOP-5 错题)
# 用于验证预测准确率
NEXT_QUIZ_WRONG = {3, 4, 5, 6, 10}  # 二叉树, 二叉搜索树, 平衡树, B+树, 最短路径


# ============================================================
# 算法核心
# ============================================================

MASTERY_THRESHOLD = 0.80
MAX_PROPAGATION_DEPTH = 3


def compute_mastery(attempts: list[dict]) -> dict[int, dict]:
    """计算每个概念的掌握度"""
    stats = defaultdict(lambda: {"total": 0, "correct": 0})
    for a in attempts:
        cid = a["conceptId"]
        stats[cid]["total"] += 1
        if a["correct"]:
            stats[cid]["correct"] += 1

    mastery = {}
    for cid, s in stats.items():
        score = s["correct"] / s["total"] if s["total"] > 0 else 0
        mastery[cid] = {"total": s["total"], "correct": s["correct"], "score": score}
    return mastery


def build_adjacency(edges: list[tuple[int, int]]):
    """构建邻接表"""
    prerequisites = defaultdict(list)  # target → [sources]
    dependents = defaultdict(list)     # source → [targets]
    for src, tgt in edges:
        prerequisites[tgt].append(src)
        dependents[src].append(tgt)
    return prerequisites, dependents


def propagate_weakness(mastery: dict[int, dict],
                       prerequisites: dict[int, list[int]],
                       dependents: dict[int, list[int]]) -> dict[int, float]:
    """两阶段传播"""
    scores = {cid: m["score"] for cid, m in mastery.items()}
    for cid in set(prerequisites.keys()) | set(dependents.keys()):
        scores.setdefault(cid, 1.0)

    # 阶段1: 反向传播找根因 (BFS, maxDepth=2)
    visited = set()
    queue = [(cid, 0) for cid, m in mastery.items() if m["score"] < MASTERY_THRESHOLD]

    while queue:
        cid, depth = queue.pop(0)
        if depth >= 2 or cid in visited:
            continue
        visited.add(cid)
        for pre in prerequisites.get(cid, []):
            failed_score = max(0, mastery.get(cid, {}).get("score", 0.5) - 0.2)
            scores[pre] = min(scores.get(pre, 1.0), failed_score)
            queue.append((pre, depth + 1))

    # 阶段2: 前向传播预测风险 (BFS, maxDepth=3)
    visited = set()
    queue = [(cid, 0) for cid, s in scores.items()
             if s < MASTERY_THRESHOLD and cid in mastery]

    while queue:
        cid, depth = queue.pop(0)
        if depth >= 3 or cid in visited:
            continue
        visited.add(cid)
        weak_score = scores.get(cid, 0.5)
        for dep in dependents.get(cid, []):
            scores[dep] = min(scores.get(dep, 1.0), weak_score)
            queue.append((dep, depth + 1))

    return scores


def rank_recommendations(scores: dict[int, float],
                         dependents: dict[int, list[int]],
                         concept_names: dict[int, str]) -> list[dict]:
    """排序推荐: (1 - mastery) * downstream_impact"""
    downstream_count = {cid: len(deps) for cid, deps in dependents.items()}
    weak = [
        {
            "conceptId": cid,
            "name": concept_names.get(cid, f"Unknown#{cid}"),
            "masteryScore": s,
            "downstreamImpact": downstream_count.get(cid, 0),
            "priorityScore": (1 - s) * downstream_count.get(cid, 0)
        }
        for cid, s in scores.items()
        if s < MASTERY_THRESHOLD
    ]
    return sorted(weak, key=lambda x: x["priorityScore"], reverse=True)


# ============================================================
# 主流程
# ============================================================

def main():
    print("=" * 60)
    print("EduMerge Agent — 掌握度传播算法验证")
    print("=" * 60)

    # 1. 计算掌握度
    mastery = compute_mastery(QUIZ_ATTEMPTS)
    print("\n[掌握度] 概念掌握度:")
    for cid, m in sorted(mastery.items()):
        bar = "█" * int(m["score"] * 10) + "░" * (10 - int(m["score"] * 10))
        print(f"  {CONCEPT_NAMES.get(cid, f'#{cid}'):12s} [{bar}] "
              f"{m['score']:.0%} ({m['correct']}/{m['total']})")

    # 2. 传播
    prerequisites, dependents = build_adjacency(PREREQUISITE_EDGES)
    propagated = propagate_weakness(mastery, prerequisites, dependents)

    print("\n[传播] 传播后掌握度 (向下箭头表示被降级):")
    for cid in sorted(propagated.keys()):
        orig = mastery.get(cid, {}).get("score", None)
        new = propagated[cid]
        name = CONCEPT_NAMES.get(cid, f"#{cid}")
        if orig is None:
            print(f"  {name:12s} → {new:.0%}  (未测验, 纯传播推断)")
        elif abs(orig - new) > 0.01:
            arrow = "↓" if new < orig else "↑"
            print(f"  {name:12s}   {orig:.0%} {arrow} {new:.0%}  (被{'下游' if new < orig else '上游'}传播影响)")
        else:
            print(f"  {name:12s}   {orig:.0%}  (无变化)")

    # 3. 推荐排序
    recommendations = rank_recommendations(propagated, dependents, CONCEPT_NAMES)
    print(f"\n[推荐] Agent Top-5 推荐 (按优先级排序):")
    for i, r in enumerate(recommendations[:5], 1):
        star = "**" if r["priorityScore"] > 1.0 else "  "
        print(f"  {star} #{i}: {r['name']:12s}  "
              f"掌握度={r['masteryScore']:.0%}  "
              f"下游影响={r['downstreamImpact']}个概念  "
              f"优先级={r['priorityScore']:.2f}")

    # 4. 验证准确率
    rec_ids = {r["conceptId"] for r in recommendations[:3]}
    hits = len(rec_ids & NEXT_QUIZ_WRONG)
    precision = hits / 3 if rec_ids else 0

    print(f"\n[验证] 准确率验证:")
    print(f"  Agent Top-3 推荐: {sorted(rec_ids)} = "
          f"{[CONCEPT_NAMES.get(i, str(i)) for i in sorted(rec_ids)]}")
    print(f"  下次测验实际出错: {sorted(NEXT_QUIZ_WRONG)} = "
          f"{[CONCEPT_NAMES.get(i, str(i)) for i in sorted(NEXT_QUIZ_WRONG)]}")
    print(f"  命中: {hits}/3 = {precision:.0%}")

    if precision >= 0.67 - 1e-9:  # floating-point safe
        print(f"\n[PASS] 通过! 准确率 {precision:.0%} >= 67%, 传播算法有效")
    else:
        print(f"\n[FAIL] 不通过. 准确率 {precision:.0%} < 67%")
        print("  建议: 检查 prerequisite 边是否准确, 或调整传播阈值")

    print("\n" + "=" * 60)
    print("下一步: 用真实 quiz_attempts + 知识图谱数据替换模拟数据")
    print("=" * 60)


if __name__ == "__main__":
    main()
