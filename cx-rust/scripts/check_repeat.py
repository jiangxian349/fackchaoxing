"""Offline checks for a queued multi-choice request on the same live question."""
from datetime import datetime, timedelta, timezone
import os

from playwright.sync_api import sync_playwright

from project import EXERCISE, require
from web_bundle import expressions

CASES = {
    "same": "", "changed": "", "early": "", "once": "", "wrong_seq": "", "dropped": "",
    "stem": "q('h2').textContent='另一题'",
    "id": "root.setAttribute('data','8')",
    "clone": "root.replaceWith(root.cloneNode(true))",
    "manual": "q('[data-row=C]').classList.toggle('cur')",
    "hidden": "q('#bound').value='C'",
    "card": """q('main').insertAdjacentHTML('beforeend','<div role="dialog">答题卡</div>')""",
}


def check(tab, body, name, change):
    def run(phase, seq=1, **args):
        return tab.evaluate(body, dict(phase=phase, seq=str(seq), **args))

    start = datetime(2026, 1, 1, tzinfo=timezone.utc)
    tab.clock.install(time=start)
    tab.clock.pause_at(start + timedelta(seconds=1))
    tab.set_content(EXERCISE.read_text("utf8"))
    tab.evaluate("display({test:'mobile_multi_delay',kind:'multiple',count:0,delay:145})")
    answer = dict(kind="multiple", indices=[0, 1])
    require(run("start")["page"]["kind"] == "multiple", name)
    require(run("apply", action=answer) == "option_touch", name)
    tab.clock.run_for(80)
    if name != "early":
        for delay, expected in [(10, "wait"), (160, "confirmed"), (245, "confirmed")]:
            tab.clock.run_for(delay)
            require(run("check") == expected, name)
            if name == "once" and expected == "confirmed":
                break
    if change:
        tab.evaluate(change)
    if name == "dropped":
        run("drop")
    next_page = run("start", 2, prev="0" if name == "wrong_seq" else "1")
    if name not in ("same", "changed"):
        require(next_page in ("stale", "covered"), name)
        if name == "card":
            tab.evaluate("q('[role=dialog]').remove()")
        require(run("check") == ("confirmed" if name == "wrong_seq" else "stale"), name)
        return

    require(next_page["page"]["kind"] == "multiple", name)
    run("drop")  # Late cleanup of the previous request must spare the new one.
    if name == "changed":
        answer["indices"] = [0, 2]
    signal = run("apply", 2, action=answer)
    require(signal == ("same" if name == "same" else "option_touch"), name)
    if name == "changed":
        for expected in ("wait", "option_next", "confirmed", "confirmed"):
            tab.clock.run_for(160)
            require(run("check", 2) == expected, name)
    tab.clock.run_for(300)
    state = tab.evaluate("read()")
    require(state["chosen"] == state["hidden"] == ("AB" if name == "same" else "AC"), name)
    require(state["touches"] == state["paints"] == (1 if name == "same" else 3), name)
    require(not (state["clicks"] or state["moves"] or state["submits"]), name)


if __name__ == "__main__":
    body, _ = expressions()
    with sync_playwright() as pw:
        browser = pw.chromium.launch(headless=True, executable_path=os.getenv("CX_BROWSER"))
        for name, change in CASES.items():
            tab = browser.new_page(offline=True, viewport={"width": 390, "height": 700})
            check(tab, body, name, change)
            tab.close()
        browser.close()
    print(f"PASS {len(CASES)} multi-choice handoff cases")
