"""Offline check of the exact WebView request builder, using a disposable Chromium profile."""
from pathlib import Path
import argparse
import json
import os

from playwright.sync_api import sync_playwright

from project import EXERCISE, ROOT, WEB
from web_bundle import expressions

HEADING = '<h2 class="titType">二、填空题（共5题，20分）</h2>'
PROMPT = '依次补全示例程序中的五个空'
CODE = ('<p>' + PROMPT + '</p><pre><span>def</span> add_one(x):\n'
        '    <b>return</b> x + _____\n'
        'total = <em>add</em>_one(_____)<br>'
        'result = [_____, _____, _____]</pre>')
TEXT = PROMPT + '\ndef add_one(x):\n    return x + _____\ntotal = add_one(_____)\nresult = [_____, _____, _____]'
FIELDS = ''.join(f'<div class="completionList">第{i}空<input name="answer7_{i}" value="draft-{i}"></div>'
                 for i in range(1, 6))
CASES = {
    'mobile_type_before_code': (HEADING + '<div class="ans-cc timuStyle">' + CODE + '</div>', TEXT),
    'mobile_nested': ('<h2>填空题（10.0分）</h2><div class="stem"><span>第 2 题</span>'
                      '<div class="ans-cc fontLabel workWrap">' + CODE + '</div></div>', TEXT),
    'type_only': (HEADING, None),
    'score_only': ('<h3>12.（20分）</h3>', None),
    'hidden_and_drafts': (HEADING + '<div class="ans-cc timuStyle" style="display:none">private</div>'
                          '<div class="ans-cc timuStyle"><b>合成</b>题干<span aria-hidden="true">private</span>'
                          '<textarea>private</textarea><span style="display:none">private</span></div>', '合成题干'),
    'simple_heading': ('<h2>原来的短题也要保留</h2>', '原来的短题也要保留'),
    'plain_stem': (HEADING + '<p>未标记的正文</p><p>第二行</p>', '未标记的正文\n第二行'),
    'type_in_question': ('<h2>填空题的评分规则是什么？</h2>', '填空题的评分规则是什么？'),
    'multiline_br': (HEADING + '<div class="workTextWrap">上行<br>下行</div>', '上行\n下行'),
    'hidden_before_heading': ('<div class="questionTitle" hidden>private</div><h3>真实标题</h3>', '真实标题'),
    'sibling_paragraphs': ('<h2>三、填空题 (共 1 题，5.0 分)</h2><div class="tit"><p>第一段</p>'
                            '<p>第二段</p></div>', '第一段\n第二段'),
}


def check_choices(tab, body, probe):
    """Use the same HTML fixture as the Android lab. No network or real page."""
    tab.set_content(EXERCISE.read_text("utf8"))
    code = (ROOT / "scripts/choice_matrix.js").read_text("utf8")
    return tab.evaluate("() => (" + code + ")(" + body + ", () => (" + probe + "))")


def check_editors(tab, body):
    """One event sequence per paired field, including fallback and repeated writes."""
    for name in ("frame_mobile", "frame_timu", "frame_edit", "frame_missing_editor",
                 "frame_set_error", "frame_sync_error", "frame_separate"):
        tab.goto("about:blank")
        tab.set_content(EXERCISE.read_text("utf8"))
        tab.evaluate("test => display({test,kind:'fill',count:3})", name)
        tab.wait_for_function("ready()")
        for turn in (1, 2):
            def run(phase, **data):
                return tab.evaluate(body, dict(phase=phase, seq=str(turn), **data))

            if run("start")["page"]["blanks"] != 3:
                raise ValueError(f"Editor count changed: {name}")
            tab.evaluate("returned()")
            values = ["<x & y>", "01", str(turn)]
            if run("apply", action=dict(kind="fill", values=values)) != "sent":
                raise ValueError(f"Could not write {name}")
            if [run("check"), run("check")] != ["confirmed"] * 2:
                raise ValueError(f"Readback failed: {name}")
            state = tab.evaluate("read()")
            if (state["fields"] != values or state["mirrors"] != values or state["note"] != "untouched"
                    or state["mirrorEvents"] != ["icb" * turn] * 3):
                raise ValueError(f"Incorrect content or extra mirror events: {name}")
            run("drop")
    print("PASS 7 paired editor cases, two writes per page")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--web", type=Path, default=WEB)
    cli.add_argument("--report", type=Path)
    cli.add_argument("--browser", type=Path, default=os.getenv("CX_BROWSER"))
    args = cli.parse_args()
    js, probe = expressions(args.web)
    rows = []
    with sync_playwright() as p:
        browser = p.chromium.launch(headless=True, executable_path=str(args.browser) if args.browser else None)
        try:
            ctx = browser.new_context(offline=True, viewport={"width": 390, "height": 700})
            tab = ctx.new_page()
            for i, (name, (stem, expected)) in enumerate(CASES.items(), start=1):
                tab.set_content('<!doctype html><meta charset="utf-8"><form><div class="singleQuesId" data="7">'
                                + stem + FIELDS + '<button>submit</button></div></form>')
                result = tab.evaluate(js, dict(phase="start", seq=str(i), vision=False))
                if isinstance(result, dict):
                    page = result["page"]
                    title = page["title"]
                    ok = (page["kind"] == "fill" and page["blanks"] == 5 and title == expected
                          and "draft-" not in json.dumps(result))
                    row = dict(name=name, ok=ok, length=len(title), lines=len(title.splitlines()),
                               blanks=page["blanks"], markers=title.count("_____"), source=result.get("source"))
                else:
                    ok = expected is None and result == "missing_stem"
                    row = dict(name=name, ok=ok, result=result)
                tab.evaluate(js, dict(phase="drop", seq=str(i)))
                if not ok:
                    print('FAIL', name, repr(result.get("page", {}).get("title")) if isinstance(result,dict) else result)
                rows.append(row)
            choices = check_choices(ctx.new_page(), js, probe)
            check_editors(ctx.new_page(), js)
        finally:
            browser.close()
    output = dict(passed=sum(row['ok'] for row in rows), total=len(rows), cases=rows, multiple=choices)
    if args.report:
        args.report.write_text(json.dumps(output, ensure_ascii=False, indent=2)+'\n', encoding='utf8')
    print(f"{output['passed']}/{len(rows)} offline page extraction cases")
    print(f"{choices}/240 multiple-choice combinations")
    if choices != 240:
        raise SystemExit(1)
    if output["passed"] != len(rows):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
