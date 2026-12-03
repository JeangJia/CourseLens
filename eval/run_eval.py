#!/usr/bin/env python3
"""CourseLens 对照实验跑批。

对评测集里的每条样本，分别用 rule（规则基线）和 llm（本地模型）各跑一遍，
收集客观指标并输出报告：

  chapters / summaryPoints / cards / evidenceRate / kpCoverage
  wallMillis / llmCalls / tokensIn / tokensOut

人工指标（可读性、命中率）由报告目录下的 manual_sheet.csv 交给两名评审打分。

用法：
  python3 eval/run_eval.py --limit 2
  python3 eval/run_eval.py --strategies rule,llm --base http://localhost:8080/api
"""

import argparse
import csv
import json
import sys
import time
import urllib.error
import urllib.request
import uuid
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parent
BASE = "http://localhost:8080/api"
TERMINAL = {"COMPLETED", "PARTIAL", "FAILED", "CANCELED"}


def api(method: str, path: str, token: str | None = None, payload: dict | None = None):
    body = json.dumps(payload).encode() if payload is not None else None
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(f"{BASE}{path}", data=body, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=120) as resp:
        result = json.loads(resp.read().decode())
    if result.get("code") != 0:
        raise RuntimeError(f"{method} {path} -> {result}")
    return result.get("data")


def upload(path: str, token: str, file_path: Path):
    boundary = "----cl" + uuid.uuid4().hex
    content = file_path.read_bytes()
    parts = [
        f"--{boundary}\r\n".encode(),
        f'Content-Disposition: form-data; name="file"; filename="{file_path.name}"\r\n'.encode(),
        b"Content-Type: text/plain\r\n\r\n",
        content,
        b"\r\n",
        f"--{boundary}--\r\n".encode(),
    ]
    req = urllib.request.Request(
        f"{BASE}{path}",
        data=b"".join(parts),
        method="POST",
        headers={
            "Authorization": f"Bearer {token}",
            "Content-Type": f"multipart/form-data; boundary={boundary}",
        },
    )
    with urllib.request.urlopen(req, timeout=180) as resp:
        result = json.loads(resp.read().decode())
    if result.get("code") != 0:
        raise RuntimeError(f"upload {path} -> {result}")
    return result.get("data")


def srt_duration_ms(path: Path) -> int:
    last = 0
    for line in path.read_text(encoding="utf-8").splitlines():
        if "-->" not in line:
            continue
        end = line.split("-->")[1].strip().replace(",", ".")
        h, m, s = end.split(":")
        last = int((int(h) * 3600 + int(m) * 60 + float(s)) * 1000)
    return last or 60_000


def wait_task(task_id: int, token: str, timeout_sec: int = 600) -> dict:
    deadline = time.time() + timeout_sec
    while time.time() < deadline:
        detail = api("GET", f"/tasks/{task_id}", token)
        if detail["task"]["status"] in TERMINAL:
            return detail
        time.sleep(3)
    raise TimeoutError(f"task {task_id} 超时未结束")


def collect(task_id: int, video_id: int, token: str) -> dict:
    detail = wait_task(task_id, token)
    metrics = api("GET", f"/tasks/{task_id}/metrics", token)
    outputs = [o for o in api("GET", f"/videos/{video_id}/outputs", token)
               if o["taskId"] == task_id]
    kps = api("GET", f"/videos/{video_id}/knowledge-points", token)

    row = {
        "taskId": task_id,
        "status": detail["task"]["status"],
        "strategy": detail["task"].get("strategy"),
        "chapters": 0,
        "summaryPoints": 0,
        "threeMinute": 0,
        "cards": 0,
        "cardTypes": "",
        "evidenceRate": 0.0,
        "kpCoverage": 0.0,
        "items": 0,
        "kps": len(kps),
        "wallMillis": metrics.get("wallMillis") or 0,
        "llmCalls": metrics.get("llmCalls") or 0,
        "tokensIn": metrics.get("tokensIn") or 0,
        "tokensOut": metrics.get("tokensOut") or 0,
        "strategyUsed": "",
    }

    all_items = []
    for output in outputs:
        full = api("GET", f"/outputs/{output['id']}", token)
        items = full["items"]
        all_items.extend(items)
        if output["outputType"] == "SUMMARY":
            content = json.loads(output.get("content") or "{}")
            row["chapters"] = len(content.get("chapters") or [])
            row["threeMinute"] = len(content.get("threeMinute") or [])
            row["summaryPoints"] = len(items)
            row["strategyUsed"] = content.get("strategy", "")
        elif output["outputType"] == "CARDS":
            row["cards"] = len(items)
            counts = {}
            for item in items:
                counts[item["itemType"]] = counts.get(item["itemType"], 0) + 1
            row["cardTypes"] = "|".join(f"{k}:{v}" for k, v in sorted(counts.items()))
        elif not row["strategyUsed"]:
            row["strategyUsed"] = output.get("modelVersion", "")

    if all_items:
        with_evidence = sum(1 for i in all_items if i.get("sentenceId"))
        row["evidenceRate"] = round(with_evidence / len(all_items), 3)

        # 覆盖率按时间区间判定：规则版和 LLM 版都要能公平比较
        def hit(kp, item):
            ms = item.get("startMs")
            return ms is not None and kp["startMs"] <= ms < kp["endMs"]

        covered = sum(1 for kp in kps if any(hit(kp, i) for i in all_items))
        row["kpCoverage"] = round(covered / max(1, len(kps)), 3)
        row["items"] = len(all_items)

    return row


def write_reports(out_dir: Path, rows: list[dict], cases: list[dict]):
    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / "report.json").write_text(
        json.dumps({"generatedAt": datetime.now().isoformat(), "cases": cases, "rows": rows},
                   ensure_ascii=False, indent=2), encoding="utf-8")

    fields = ["case", "type", "strategy", "status", "strategyUsed", "chapters", "summaryPoints",
              "threeMinute", "cards", "cardTypes", "evidenceRate", "kpCoverage",
              "wallMillis", "llmCalls", "tokensIn", "tokensOut", "taskId"]
    with (out_dir / "report.csv").open("w", newline="", encoding="utf-8") as fh:
        writer = csv.DictWriter(fh, fieldnames=fields)
        writer.writeheader()
        for row in rows:
            writer.writerow({k: row.get(k, "") for k in fields})

    # 人工评分表：可读性 / 命中率 / 可核查性 各 1-4 分，两名评审独立打分
    with (out_dir / "manual_sheet.csv").open("w", newline="", encoding="utf-8") as fh:
        writer = csv.writer(fh)
        writer.writerow(["case", "strategy", "reviewer", "可读性(1-4)", "命中率(1-4)",
                         "可核查性(1-4)", "备注"])
        for row in rows:
            for reviewer in ("R1", "R2"):
                writer.writerow([row["case"], row["strategy"], reviewer, "", "", "", ""])


def main() -> int:
    global BASE
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default=BASE)
    parser.add_argument("--username", default="admin")
    parser.add_argument("--password", default="admin123")
    parser.add_argument("--limit", type=int, default=0, help="只跑前 N 条样本")
    parser.add_argument("--strategies", default="rule,llm")
    parser.add_argument("--out", default="")
    args = parser.parse_args()

    BASE = args.base
    strategies = [s.strip() for s in args.strategies.split(",") if s.strip()]

    config = json.loads((ROOT / "cases.json").read_text(encoding="utf-8"))
    cases = config["cases"]
    if args.limit:
        cases = cases[: args.limit]

    login = api("POST", "/auth/login", payload={"username": args.username, "password": args.password})
    token = login["token"]

    stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
    out_dir = Path(args.out) if args.out else ROOT / "reports" / stamp
    rows = []

    for case in cases:
        transcript = ROOT / case["transcript"]
        duration = srt_duration_ms(transcript)

        video = api("POST", "/videos/link", token, {
            "title": case["title"],
            "sourceUrl": f"eval://{case['id']}",
            "durationMs": duration,
            "licenseType": "CC",
            "licenseNote": "评测集自带语料",
        })
        upload(f"/videos/{video['id']}/transcript", token, transcript)
        print(f"[case] {case['id']} videoId={video['id']} {duration // 1000}s", flush=True)

        for strategy in strategies:
            task = api("POST", "/tasks", token, {
                "videoId": video["id"],
                "outputs": ["SUMMARY", "CARDS"],
                "strategy": strategy,
            })
            task_id = task["task"]["id"]
            started = time.time()
            row = collect(task_id, video["id"], token)
            row.update({"case": case["id"], "type": case["type"]})
            rows.append(row)
            print(f"  [{strategy}] task={task_id} {row['status']} "
                  f"chapters={row['chapters']} points={row['summaryPoints']} "
                  f"cards={row['cards']} evidence={row['evidenceRate']} "
                  f"cover={row['kpCoverage']} {int(time.time() - started)}s", flush=True)

    write_reports(out_dir, rows, cases)
    print(f"\n报告已写入 {out_dir}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
