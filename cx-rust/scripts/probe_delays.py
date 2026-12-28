"""Check slow touches and refuse to confirm a fallback that later reverses."""
import argparse
from datetime import datetime, timedelta, timezone
import json
import os
from pathlib import Path
import re

from playwright.sync_api import sync_playwright

from project import CORE, EXERCISE, require
from web_bundle import expressions


def observe(tab, body, probe, html, intervals, delay):
    tab.set_content(html)
    tab.evaluate("ms => display({test:'mobile_multi_delay',kind:'multiple',count:0,delay:ms})", delay)
    require(tab.evaluate(probe), "Fixture not eligible")

    def run(phase, **extra):
        return tab.evaluate(body, dict(phase=phase, seq="1", **extra))

    # Starts with B, wants AB. Only A can change, so any second toggle is observable.
    require(run("start")["page"]["kind"] == "multiple", "Wrong type")
    require(run("apply", action=dict(kind="multiple", indices=[0, 1])) == "option_touch", "No touch")
    consecutive = 0
    for ms in intervals:
        tab.clock.run_for(ms)
        signal = run("check")
        consecutive = consecutive + 1 if signal == "confirmed" else 0
        if consecutive == 2:
            break
    run("drop")
    tab.clock.run_for(delay + 100)
    state = tab.evaluate("read()")
    require(not state["submits"] and not state["moves"], "Unexpected navigation")
    return dict(delay_ms=delay, check_result=signal, touches=state["touches"], clicks=state["clicks"],
                changes=state["paints"], final_matches=state["chosen"] == state["hidden"] == "AB",
                confirmed_twice=consecutive == 2)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--browser", type=Path, default=os.getenv("CX_BROWSER"))
    parser.add_argument("--report", type=Path)
    args = parser.parse_args()
    body, probe = expressions()
    html = EXERCISE.read_text("utf8")
    rust = (CORE / "src/session.rs").read_text("utf8")
    intervals = json.loads(re.search(r"const DELAYS_MS: .*? = (\[.*?\]);", rust)[1])
    rows = []
    with sync_playwright() as pw:
        browser = pw.chromium.launch(headless=True, executable_path=str(args.browser) if args.browser else None)
        delays = (145, 400, 495, 650, 900, 1650, 1995, 2500, 2646, 2750, 3100, 3295)
        reversals = (3296, 3800, 4200)
        for delay in delays + reversals:
            tab = browser.new_page(offline=True, viewport={"width": 390, "height": 700})
            start = datetime(2026, 1, 1, tzinfo=timezone.utc)
            tab.clock.install(time=start)
            tab.clock.pause_at(start + timedelta(seconds=1))
            rows.append(observe(tab, body, probe, html, intervals, delay))
            tab.close()
        browser.close()
    output = json.dumps(rows, indent=2) + "\n"
    if args.report:
        args.report.write_text(output, encoding="utf8")
    for row in rows[:len(delays)]:
        require(row["final_matches"] and row["confirmed_twice"] and row["touches"] == row["changes"] == 1
                and row["clicks"] == 0, f"Delayed touch was not applied exactly once: {row}")
    for row in rows[len(delays):]:
        require(row["confirmed_twice"] == row["final_matches"], f"Incorrect fallback confirmation: {row}")
    print(f"PASS {len(delays)} delayed touches through {delays[-1]} ms, one toggle each, "
          f"{len(reversals)} late-response checks")


if __name__ == "__main__":
    main()
