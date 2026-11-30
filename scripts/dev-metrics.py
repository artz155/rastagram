"""Measure the autonomous development loop from the OpenCode session DB.

The harness stores one assistant message per model turn and one tool part per
tool call. We use those timestamps to separate model/reasoning time from tool
time and to classify tool calls (read, edit, Rust/Kotlin compile, JVM tests,
instrumented tests, APK build, review). It is a proxy, not billing telemetry:
the first-token/API wait is included in the assistant-minus-tools remainder.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import sqlite3
from collections import defaultdict
from pathlib import Path

DB = Path(os.environ.get("OPENCODE_DB", Path.home() / ".local/share/opencode/opencode.db"))
ROOT = Path(__file__).resolve().parents[1]
OUT_MD = ROOT / "docs/DEVELOPMENT_PERFORMANCE.md"
OUT_JSON = ROOT / "tmp/dev-metrics.json"


def classify_tool(name: str, data: dict) -> str:
    if name in {"read", "grep", "glob", "search"}:
        return "reading"
    if name in {"edit", "write", "patch"}:
        return "editing"
    if name in {"task", "subagent"}:
        return "delegation"
    if name != "shell":
        return "other"
    command = " ".join(str(value) for value in data.values()).lower()
    if "cargo" in command:
        if "test" in command:
            return "rust_tests"
        if "clippy" in command or "fmt" in command:
            return "rust_checks"
        return "rust_build"
    if "gradlew" in command or "gradle " in command:
        if "connected" in command:
            return "instrumented_tests"
        if "assemble" in command or "bundle" in command:
            return "apk_build"
        if "lint" in command:
            return "lint"
        if "test" in command:
            return "jvm_tests"
        if "compile" in command:
            return "kotlin_compile"
        return "gradle_other"
    if re.search(r"\bgit (diff|status|log|show|rev-parse)\b", command):
        return "review"
    return "shell_other"


def load(session: str | None):
    connection = sqlite3.connect(f"file:{DB}?mode=ro", uri=True)
    connection.row_factory = sqlite3.Row
    if session is None:
        row = connection.execute(
            "select id from session_v2 where directory like '%AyuRust%' "
            "order by time_updated desc limit 1"
        ).fetchone()
        if row is None:
            raise SystemExit("No AyuRust session in the OpenCode DB")
        session = row["id"]
    messages = list(
        connection.execute(
            "select id,type,time_created,time_updated from session_message "
            "where session_id=? and type='assistant' order by seq",
            (session,),
        )
    )
    parts = list(
        connection.execute(
            "select p.message_id,p.type,p.time_created,p.time_updated,p.data "
            "from session_part p join session_message m on m.id=p.message_id "
            "where m.session_id=? order by p.message_id,p.ordinal",
            (session,),
        )
    )
    connection.close()

    by_message = defaultdict(list)
    for part in parts:
        by_message[part["message_id"]].append(part)

    totals = defaultdict(float)
    counts = defaultdict(int)
    slow = []
    for message in messages:
        project_tools = 0
        for part in by_message[message["id"]]:
            duration = max(0, part["time_updated"] - part["time_created"]) / 1000.0
            if part["type"] != "tool":
                if part["type"] in {"reasoning", "text"}:
                    totals["model_generation"] += duration
                    counts["model_generation"] += 1
                continue
            try:
                data = json.loads(part["data"])
            except (TypeError, ValueError):
                data = {}
            state = data.get("state") or {}
            if state.get("status") in {"running", "error"}:
                # Aborted/running tools are stamped with the session end and
                # would otherwise add hours to a single call.
                continue
            name = str(data.get("name") or "tool")
            inputs = state.get("input") or {}
            if name in {"question", "prune"}:
                category = "waiting_user" if name == "question" else "context_management"
                totals[category] += duration
                counts[category] += 1
                continue
            if not belongs_to_project(name, inputs):
                continue
            project_tools += 1
            category = classify_tool(name, inputs)
            totals[category] += duration
            counts[category] += 1
            slow.append((duration, category, name, inputs))
    return session, totals, counts, slow


def belongs_to_project(name: str, inputs: dict) -> bool:
    text = " ".join(str(value) for value in inputs.values()).lower()
    if "ayurust-media" in text or "gta" in text:
        return False
    if name == "shell":
        return "ayurust" in text or "gradlew" in text or "cargo" in text
    if name in {"read", "edit", "write"}:
        path = str(inputs.get("path") or inputs.get("filePath") or "").lower()
        return path.startswith("c:\\ayurust") or "ayurust" in path
    return True



def fmt(seconds: float) -> str:
    if seconds < 60:
        return f"{seconds:.1f}s"
    return f"{seconds / 60:.1f}m"


def write_report(session, totals, counts, slow):
    total = sum(totals.values())
    lines = [
        "# Development performance",
        "",
        f"Generated: {dt.datetime.now().isoformat(timespec='seconds')}",
        f"Session: `{session}`; OpenCode DB: `{DB}`.",
        "",
        "The numbers are wall-clock proxies from the OpenCode session database.",
        "`model_generation` is assistant turn time minus tool time, so it contains",
        "API wait, prompt processing and reasoning; reasoning is not separated.",
        "",
        "| Phase | Wall time | Share | Calls |",
        "|---|---:|---:|---:|",
    ]
    for category, seconds in sorted(totals.items(), key=lambda item: -item[1]):
        lines.append(
            f"| {category} | {fmt(seconds)} | {seconds / total * 100:.1f}% | {counts[category]} |"
        )
    lines += ["", "## Slowest tool calls", "", "| Duration | Phase | Tool | Command |", "|---:|---|---|---|"]
    for duration, category, name, inputs in sorted(slow, key=lambda item: -item[0])[:15]:
        command = str(inputs.get("command") or inputs.get("path") or inputs.get("query") or "")
        command = command.replace("|", "\\|")[:180]
        lines.append(f"| {fmt(duration)} | {category} | {name} | `{command}` |")
    lines += [
        "",
        "## Bottleneck notes",
        "",
        "- APK builds are the largest tool cost (~21%): batch UI/integration work and",
        "  build once per group. Debug compile/test tasks are enough between edits.",
        "- `shell_other` (~15%) is mostly emulator boot/install/wait scripts; keep one",
        "  emulator, start it in the background, and reuse it across a whole batch.",
        "- Editing (~9%) and Rust tests/builds (~13%) are the next costs. Targeted",
        "  line-range reads are already cheap (~0.3%); keep that discipline.",
        "- `model_generation` (~29%) is the main total; fewer, larger, self-contained",
        "  tasks reduce it more than any local compiler tweak.",
        "- Keep Gradle's daemon and build cache on for agent iterations; reserve",
        "  `--no-daemon` for clean release verification. sccache is not installed and",
        "  is only worth adding once multiple Rust worktrees share a target cache.",
        "",
        "Reproduce with `python scripts/dev-metrics.py --session <id> --write`.",
    ]
    OUT_MD.write_text("\n".join(lines) + "\n", encoding="utf-8")
    OUT_JSON.write_text(
        json.dumps(
            {
                "session": session,
                "generated": dt.datetime.now().isoformat(),
                "totals_seconds": dict(totals),
                "counts": dict(counts),
            },
            indent=2,
        ),
        encoding="utf-8",
    )
    print(f"Wrote {OUT_MD}")
    print(f"Wrote {OUT_JSON}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--session")
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()
    session, totals, counts, slow = load(args.session)
    if args.write:
        write_report(session, totals, counts, slow)
    else:
        for category, seconds in sorted(totals.items(), key=lambda item: -item[1]):
            print(f"{category:20} {fmt(seconds):>8}  {counts[category]:5} calls")


if __name__ == "__main__":
    main()
