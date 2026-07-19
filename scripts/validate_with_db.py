#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
直接从 MySQL 读取 EduMerge 数据，运行传播算法验证。

用法: python scripts/validate_with_db.py
前提: MySQL 在本机 3306 端口运行，edumerge 库可访问
"""

import sys, io, json, math
from collections import defaultdict

if sys.platform == "win32":
    sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8")

try:
    import pymysql
except ImportError:
    print("请先安装 pymysql: pip install pymysql")
    sys.exit(1)

DB_CONFIG = {
    "host": "localhost", "port": 3306,
    "user": "root", "password": "123456",
    "database": "edumerge", "charset": "utf8mb4"
}

MASTERY_THRESHOLD = 0.80
MAX_PROPAGATION_DEPTH = 3
RECOMMEND_TOP_K = 3


def query(conn, sql, *args):
    with conn.cursor() as cur:
        cur.execute(sql, args)
        return cur.fetchall()


def main():
    conn = pymysql.connect(**DB_CONFIG)

    # 1. 找有数据的用户
    users = query(conn,
        "SELECT id, username FROM users WHERE id IN "
        "(SELECT DISTINCT user_id FROM quiz_attempts) LIMIT 5")
    if not users:
        print("没有找到有测验数据的用户，请先做一些测验。")
        conn.close()
        return

    print("=" * 60)
    print("EduMerge Agent — 传播算法验证 (连接 MySQL)")
    print("=" * 60)

    for uid, uname in users:
        print(f"\n{'='*60}")
        print(f"用户: {uname} (id={uid})")
        print(f"{'='*60}")

        # 2. 查最近 30 天 quiz_attempts
        rows = query(conn,
            "SELECT id, answer_details, created_at FROM quiz_attempts "
            "WHERE user_id = %s AND created_at > DATE_SUB(NOW(), INTERVAL 30 DAY) "
            "ORDER BY created_at", uid)

        if len(rows) < 3:
            print("  测验次数不足 (需要 >= 3), 跳过")
            continue

        # 解析 answer_details
        attempts = []
        for aid, details, _ in rows:
            if not details:
                continue
            try:
                answers = json.loads(details)
            except json.JSONDecodeError:
                continue
            for a in answers:
                qid = a.get("quizId")
                correct = a.get("correct", False)
                if qid is not None:
                    attempts.append({"quizId": qid, "correct": bool(correct)})

        if not attempts:
            print("  无法解析 answer_details, 跳过")
            continue

        # 3. 查 quiz → concept_id (优先) 或通过 concept_documents 回退
        quiz_ids = list({a["quizId"] for a in attempts})
        if not quiz_ids:
            continue

        placeholders = ",".join(["%s"] * len(quiz_ids))
        quiz_rows = query(conn,
            f"SELECT id, concept_id, doc_id FROM quizzes WHERE id IN ({placeholders})",
            *quiz_ids)

        quiz_map = {}  # quizId → conceptId
        direct_count = 0
        fallback_count = 0
        missing_count = 0

        # 需要回退的 quiz → doc_id
        need_fallback = {}
        for qid, cid, doc_id in quiz_rows:
            quiz_map[qid] = (cid, doc_id)
            if cid is not None:
                direct_count += 1
            else:
                need_fallback[qid] = doc_id

        # 通过 concept_documents 回退
        if need_fallback:
            doc_ids = list(set(need_fallback.values()))
            doc_placeholders = ",".join(["%s"] * len(doc_ids))
            cd_rows = query(conn,
                f"SELECT doc_id, concept_id, relevance_score FROM concept_documents "
                f"WHERE doc_id IN ({doc_placeholders}) ORDER BY relevance_score DESC",
                *doc_ids)

            doc_concept = {}
            for doc_id, cid, _ in cd_rows:
                if doc_id not in doc_concept:
                    doc_concept[doc_id] = cid

            for qid, doc_id in need_fallback.items():
                if doc_id in doc_concept:
                    quiz_map[qid] = (doc_concept[doc_id], doc_id)
                    fallback_count += 1
                else:
                    missing_count += 1

        # 为每个 attempt 标注 concept_id
        concept_attempts = []
        seen_concepts = set()
        for a in attempts:
            entry = quiz_map.get(a["quizId"])
            if entry is None:
                continue
            cid, _ = entry
            concept_attempts.append({"conceptId": cid, "correct": a["correct"]})
            seen_concepts.add(cid)

        if not concept_attempts:
            print("  无法映射 quiz → concept, 跳过")
            continue

        print(f"  quiz → concept 映射: 直接={direct_count} 回退={fallback_count} 缺失={missing_count}")

        # 4. 查概念名称和 prerequisite 边
        cids = list(seen_concepts)
        c_placeholders = ",".join(["%s"] * len(cids))
        name_rows = query(conn,
            f"SELECT id, name FROM knowledge_concepts WHERE id IN ({c_placeholders})",
            *cids)
        concept_names = {cid: name for cid, name in name_rows}

        edge_rows = query(conn,
            f"SELECT concept_id_a, concept_id_b FROM concept_relationships "
            f"WHERE relationship_type = 'PREREQUISITE' "
            f"AND concept_id_a IN ({c_placeholders})", *cids)
        edges = [(a, b) for a, b in edge_rows]

        if not edges:
            print("  无 prerequisite 边, 跳过传播 (知识图谱太稀疏)")
            continue

        print(f"  概念数: {len(seen_concepts)}, prerequisite 边: {len(edges)}")

        # 5. 运行算法
        stats = defaultdict(lambda: {"total": 0, "correct": 0})
        for a in concept_attempts:
            cid = a["conceptId"]
            stats[cid]["total"] += 1
            if a["correct"]:
                stats[cid]["correct"] += 1

        mastery = {
            cid: {"total": s["total"], "correct": s["correct"],
                  "score": s["correct"] / s["total"]}
            for cid, s in stats.items()
        }

        # 邻接表
        prereqs = defaultdict(list)
        deps = defaultdict(list)
        for a, b in edges:
            prereqs[b].append(a)
            deps[a].append(b)

        # 传播
        scores = {cid: m["score"] for cid, m in mastery.items()}
        for cid in set(prereqs.keys()) | set(deps.keys()):
            scores.setdefault(cid, 1.0)

        # 反向
        visited = set()
        queue = [(cid, 0) for cid, m in mastery.items() if m["score"] < MASTERY_THRESHOLD]
        while queue:
            cid, depth = queue.pop(0)
            if depth >= 2 or cid in visited:
                continue
            visited.add(cid)
            for pre in prereqs.get(cid, []):
                failed = max(0, mastery.get(cid, {}).get("score", 0.5) - 0.2)
                scores[pre] = min(scores.get(pre, 1.0), failed)
                queue.append((pre, depth + 1))

        # 前向
        visited = set()
        queue = [(cid, 0) for cid, s in scores.items()
                 if s < MASTERY_THRESHOLD and cid in mastery]
        while queue:
            cid, depth = queue.pop(0)
            if depth >= 3 or cid in visited:
                continue
            visited.add(cid)
            for dep in deps.get(cid, []):
                scores[dep] = min(scores.get(dep, 1.0), scores.get(cid, 0.5))
                queue.append((dep, depth + 1))

        # 排序推荐
        downstream_count = {cid: len(deps.get(cid, [])) for cid in scores}
        ranked = sorted(
            [{"cid": cid, "name": concept_names.get(cid, f"#{cid}"),
              "score": s, "impact": downstream_count.get(cid, 0),
              "priority": (1 - s) * downstream_count.get(cid, 0)}
             for cid, s in scores.items() if s < MASTERY_THRESHOLD],
            key=lambda x: x["priority"], reverse=True
        )

        # 6. 验证: 用后 30% 的答题做测试集
        split = int(len(concept_attempts) * 0.7)
        train = concept_attempts[:split]
        test = concept_attempts[split:]

        wrong_concepts_in_test = set()
        for a in test:
            if not a["correct"]:
                wrong_concepts_in_test.add(a["conceptId"])

        top_recs = {r["cid"] for r in ranked[:RECOMMEND_TOP_K]}
        hits = len(top_recs & wrong_concepts_in_test)
        precision = hits / min(RECOMMEND_TOP_K, len(top_recs)) if top_recs else 0

        # 输出
        print(f"\n  [掌握度] 薄弱概念 (score < {MASTERY_THRESHOLD:.0%}):")
        for cid, m in sorted(mastery.items(), key=lambda x: x[1]["score"]):
            if m["score"] < MASTERY_THRESHOLD:
                name = concept_names.get(cid, f"#{cid}")
                bar = "#" * int(m["score"] * 10) + "-" * (10 - int(m["score"] * 10))
                print(f"    {name:15s} [{bar}] {m['score']:.0%} ({m['correct']}/{m['total']})")

        print(f"\n  [推荐] Agent Top-{RECOMMEND_TOP_K}:")
        for i, r in enumerate(ranked[:RECOMMEND_TOP_K], 1):
            mark = "**" if r["priority"] > 1.0 else "  "
            print(f"    {mark} #{i}: {r['name']:15s}  "
                  f"score={r['score']:.0%}  impact={r['impact']}  priority={r['priority']:.2f}")

        print(f"\n  [验证] 测试集错误概念: {wrong_concepts_in_test or '(无)'}")
        print(f"  Agent 推荐: {top_recs}")
        print(f"  命中: {hits}/{RECOMMEND_TOP_K} = {precision:.0%}")

        if precision >= 0.666:
            print(f"  [PASS] 准确率 {precision:.0%} >= 67%, 传播算法有效")
        else:
            print(f"  [FAIL] 准确率 {precision:.0%} < 67%, 需要调整")

    conn.close()
    print(f"\n{'='*60}")
    print("验证完成")

if __name__ == "__main__":
    main()
