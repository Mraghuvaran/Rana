#!/usr/bin/env python3
"""Measure the deployed Laya model against the held-out eval set, and calibrate the
completion rule from that evidence.

Why this exists
---------------
The planner decides "the goal is complete" partly from the model's `is_goal_achieved`
head, with thresholds that were **picked by hand** (0.45 / 0.30). This script replaces
guesswork with measurement: it runs the *same ONNX file the phone runs* over the
held-out cases (`ds_test.json`, 400 real device trajectories) and reports

  * how often the model's action/target/risk match the recorded gold labels, and
  * how well `is_goal_achieved` separates the cases where the goal really is complete
    from those where it is not — i.e. whether that head can carry the completion
    decision at all, and at what threshold.

It is a host-side analysis tool: it measures the *model*, not the phone. Timing numbers
from here are desktop CPU and must never be quoted as device performance (see
BENCHMARKS.md for the on-device figures).

Usage
-----
    tools/bench/eval_laya_accuracy.py [--limit N] [--onnx PATH] [--out PATH]
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import time
from collections import Counter, defaultdict

import numpy as np

MODEL_DIR = os.environ.get(
    "LAYA_MODEL_DIR",
    os.path.expanduser("~/laya-android-phone-use/final_output/laya_android_phone_use_model"),
)
DEFAULT_ONNX = os.path.join(MODEL_DIR, "onnx", "laya.encoder.int8.256.onnx")
DEFAULT_DS = os.path.expanduser("~/laya-android-phone-use/final_output/ds_test.json")
REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

N, L, K = 5, 256, 9


# The app's previous element style, applied to a training-style description, so the 400
# gold-labelled cases can be scored under both formats. Approximation of what the old
# builder would have produced for the same screen — it is a simulation of the old format,
# not a device capture, and is reported as such.
LEGACY_ROLE_MAP = [
    ("input field", "Input field"), ("input box", "Input field"), ("input bar", "Input field"),
    ("search bar", "Input field"), ("search here bar", "Input field"),
    ("toggle", "Toggle (OFF)"), ("switch", "Toggle (OFF)"),
    ("tab", "Button"), ("icon", "Icon button"), ("button", "Button"),
    ("carousel", "Scrollable list"), ("grid", "Scrollable list"), ("list", "Scrollable list"),
    ("menu", "Scrollable list"), ("chip", "Button"), ("bar", "Button"), ("box", "Button"),
]


def legacy_element(desc: str) -> str:
    """Rewrites one training-style description in the app's old mechanical style."""
    text = desc.strip()
    active = "(active)" in text.lower() or " active" in text.lower()
    on = "(on)" in text.lower()
    quoted = ""
    if ":" in text:
        head, _, tail = text.partition(":")
        quoted, text = tail.strip().strip("'"), head.strip()
    low = text.lower()
    for role, prefix in LEGACY_ROLE_MAP:
        if low.endswith(role) or f" {role} " in low or f" {role}(" in low:
            label = text[:low.rfind(role)].strip(" -:(")
            label = label or text
            if role == "tab" and active:
                prefix = "Selected tab"
            if role in ("toggle", "switch"):
                prefix = "Toggle (ON)" if on else "Toggle (OFF)"
            return f"{prefix}: {label}"
    label = text or desc
    return f"Text: {label}"


def to_legacy_state(state_json: str) -> str:
    st = json.loads(state_json)
    els = st.get("visible_elements") or {}
    st["visible_elements"] = {k: legacy_element(v) for k, v in els.items()}
    return json.dumps(st, separators=(", ", ": "))


def load_model(onnx_path: str, model_dir: str):
    """Loads the tokenizer + ONNX session exactly as the reference wrapper does."""
    import onnxruntime as ort
    from laya.common import build_sequence, collate_items, QTYPES
    from laya.onnx_agent import ONNXAgent
    import laya.agent as la

    with open(os.path.join(model_dir, "rl_agent_config.json")) as f:
        cfg = json.load(f)
    tok = la._load_tokenizer(os.path.join(model_dir, "tokenizer"), cfg)
    sess = ort.InferenceSession(onnx_path, providers=["CPUExecutionProvider"])
    return {
        "sess": sess, "tok": tok, "cfg": cfg, "temps": cfg.get("temperature", [1.0, 1.0, 1.0]),
        "build_sequence": build_sequence, "collate_items": collate_items, "QTYPES": QTYPES,
        "to_internal": ONNXAgent._to_internal,
    }


def decide(m, state: str, questions: dict) -> dict:
    """One model call over the five questions; returns decoded answers + raw probabilities."""
    ids = list(questions.keys())[:N]
    internal = {qid: m["to_internal"](questions[qid]) for qid in ids}
    items = []
    for qid in ids:
        q = internal[qid]
        seq, markers = m["build_sequence"](m["tok"], state, q, L, 192)
        items.append({"ids": seq, "markers": markers, "qtype": m["QTYPES"][q["t"]]})

    b = m["collate_items"]([items], m["tok"].pad_token_id)
    Ii = np.full((N, L), m["tok"].pad_token_id, dtype=np.int64)
    Am = np.zeros((N, L), dtype=np.int64)
    Mp = np.zeros((N, K), dtype=np.int64)
    Mm = np.zeros((N, K), dtype=bool)
    Qt = np.zeros((N,), dtype=np.int64)
    n = b["input_ids"].shape[0]
    Ii[:n, :b["input_ids"].shape[1]] = b["input_ids"]
    Am[:n, :b["attention_mask"].shape[1]] = b["attention_mask"]
    Mp[:n, :b["marker_pos"].shape[1]] = b["marker_pos"]
    Mm[:n, :b["marker_mask"].shape[1]] = b["marker_mask"]
    Qt[:n] = b["qtype"]

    logits, _act = m["sess"].run(["logits", "act_logits"], {
        "input_ids": Ii, "attention_mask": Am, "marker_pos": Mp,
        "marker_mask": Mm, "qtype": Qt,
    })

    answers = {}
    for r, qid in enumerate(ids):
        q = internal[qid]
        k = len(items[r]["markers"])
        z = logits[r, :k] / m["temps"][m["QTYPES"][q["t"]]]
        p = np.exp(z - z.max())
        p /= p.sum()
        if q["t"] == "choice":
            keys = list(q["crit"].keys())
            answers[qid] = {"choice": keys[int(p.argmax())], "confidence": float(p.max())}
        elif q["t"] == "noul":
            answers[qid] = {"noul": float(p[1])}
        else:
            answers[qid] = {"score": float((np.arange(k) * p).sum())}
    return answers


def auc(scores: list[float], labels: list[int]) -> float:
    """Rank-based AUC (probability a positive outranks a negative)."""
    pos = [s for s, y in zip(scores, labels) if y == 1]
    neg = [s for s, y in zip(scores, labels) if y == 0]
    if not pos or not neg:
        return float("nan")
    wins = sum((p > n) + 0.5 * (p == n) for p in pos for n in neg)
    return wins / (len(pos) * len(neg))


def best_threshold(scores: list[float], labels: list[int]) -> tuple[float, float, float, float]:
    """Threshold maximising F1 for predicting `labels` from `scores`, with its P/R/F1."""
    best = (0.5, 0.0, 0.0, 0.0)
    for t in [i / 100 for i in range(1, 100)]:
        tp = sum(1 for s, y in zip(scores, labels) if s >= t and y == 1)
        fp = sum(1 for s, y in zip(scores, labels) if s >= t and y == 0)
        fn = sum(1 for s, y in zip(scores, labels) if s < t and y == 1)
        prec = tp / (tp + fp) if tp + fp else 0.0
        rec = tp / (tp + fn) if tp + fn else 0.0
        f1 = 2 * prec * rec / (prec + rec) if prec + rec else 0.0
        if f1 > best[3]:
            best = (t, prec, rec, f1)
    return best


def main() -> int:
    p = argparse.ArgumentParser(description=__doc__,
                                formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--limit", type=int, default=0, help="evaluate only the first N cases")
    p.add_argument("--onnx", default=DEFAULT_ONNX)
    p.add_argument("--ds", default=DEFAULT_DS)
    p.add_argument("--out", default=os.path.join(REPO, ".bench", "out", "laya_eval.json"))
    p.add_argument("--legacy-elements", action="store_true",
                   help="re-render element descriptions in the app's previous mechanical style "
                        "to measure the cost of that format mismatch")
    args = p.parse_args()

    with open(args.ds) as f:
        cases = json.load(f)
    if args.limit:
        cases = cases[:args.limit]
    print(f"model: {args.onnx}")
    print(f"cases: {len(cases)} from {args.ds}")

    m = load_model(args.onnx, MODEL_DIR)
    correct = Counter()
    total = Counter()
    goal_scores: list[float] = []
    goal_labels: list[int] = []
    confirm_scores: list[float] = []
    confirm_labels: list[int] = []
    latencies: list[float] = []
    rows = []

    for i, case in enumerate(cases):
        state = case["state"]
        if args.legacy_elements:
            state = to_legacy_state(state)
        questions = json.loads(case["questions"])
        gold = json.loads(case["gold"])
        t0 = time.perf_counter()
        ans = decide(m, state, questions)
        latencies.append((time.perf_counter() - t0) * 1000)

        gold_action = gold["action_type"].get("label") or max(
            gold["action_type"]["probabilities"].items(), key=lambda kv: kv[1])[0]
        pred_action = ans["action_type"]["choice"]
        total["action"] += 1
        correct["action"] += int(pred_action == gold_action)

        gold_target = gold["target_element"].get("label") or max(
            gold["target_element"]["probabilities"].items(), key=lambda kv: kv[1])[0]
        total["target"] += 1
        correct["target"] += int(ans["target_element"]["choice"] == gold_target)

        gold_risk = max(gold["action_risk"]["probabilities"].items(), key=lambda kv: kv[1])[0]
        pred_risk = round(ans["action_risk"]["score"])
        total["risk"] += 1
        correct["risk"] += int(str(pred_risk) == str(gold_risk))

        # Completion: gold says the goal is achieved exactly when the action is task_complete.
        goal_scores.append(ans["is_goal_achieved"]["noul"])
        goal_labels.append(1 if gold_action == "task_complete" else 0)
        # Escalation: gold needs_human_confirmation vs the model's own head.
        gold_conf = gold["needs_human_confirmation"].get("noul", 0.0)
        confirm_scores.append(ans["needs_human_confirmation"]["noul"])
        confirm_labels.append(1 if gold_conf >= 0.5 else 0)

        rows.append({"id": case["id"], "gold_action": gold_action, "pred_action": pred_action,
                     "gold_target": gold_target, "pred_target": ans["target_element"]["choice"],
                     "goal_achieved": ans["is_goal_achieved"]["noul"]})
        if (i + 1) % 50 == 0:
            print(f"  {i+1}/{len(cases)} …")

    report = {
        "model": os.path.basename(args.onnx),
        "legacy_elements": bool(args.legacy_elements),
        "cases": len(cases),
        "accuracy": {k: {"correct": correct[k], "n": total[k],
                         "pct": round(100 * correct[k] / max(1, total[k]), 1)}
                     for k in ("action", "target", "risk")},
        "gold_action_distribution": dict(Counter(r["gold_action"] for r in rows)),
        "latency_ms_desktop": {
            "p50": round(float(np.percentile(latencies, 50)), 1),
            "p90": round(float(np.percentile(latencies, 90)), 1),
            "note": "desktop CPU — never quote as device performance",
        },
        "completion_head": {
            "auc": round(auc(goal_scores, goal_labels), 4),
            "positives": sum(goal_labels),
            "negatives": len(goal_labels) - sum(goal_labels),
            "threshold_f1_optimal": None,
            "note": ("Does is_goal_achieved separate complete from incomplete cases? "
                     "AUC ~0.5 means it cannot carry the completion decision."),
        },
        "confirmation_head": {
            "auc": round(auc(confirm_scores, confirm_labels), 4),
            "positives": sum(confirm_labels),
            "negatives": len(confirm_labels) - sum(confirm_labels),
        },
        "cases_detail": rows,
    }
    t, prec, rec, f1 = best_threshold(goal_scores, goal_labels)
    report["completion_head"]["threshold_f1_optimal"] = {
        "threshold": t, "precision": round(prec, 3), "recall": round(rec, 3), "f1": round(f1, 3)}

    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w") as f:
        json.dump(report, f, indent=2)

    print("\n=== accuracy ===")
    for k, v in report["accuracy"].items():
        print(f"  {k:8s} {v['pct']:5.1f}%  ({v['correct']}/{v['n']})")
    print("\n=== gold action distribution ===")
    for k, v in sorted(report["gold_action_distribution"].items(), key=lambda kv: -kv[1]):
        print(f"  {v:4d}  {k}")
    print("\n=== completion head (is_goal_achieved) ===")
    ch = report["completion_head"]
    print(f"  AUC {ch['auc']}  positives={ch['positives']} negatives={ch['negatives']}")
    print(f"  best threshold {ch['threshold_f1_optimal']['threshold']} "
          f"P={ch['threshold_f1_optimal']['precision']} "
          f"R={ch['threshold_f1_optimal']['recall']} F1={ch['threshold_f1_optimal']['f1']}")
    print("\n=== confirmation head (needs_human_confirmation) ===")
    cf = report["confirmation_head"]
    print(f"  AUC {cf['auc']}  positives={cf['positives']} negatives={cf['negatives']}")
    print(f"\nreport: {args.out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
