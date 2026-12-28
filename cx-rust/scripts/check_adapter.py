"""Offline WebView fixtures for identity, fallback events, and image ownership."""
import os

from playwright.sync_api import sync_playwright

from project import EXERCISE, require
from web_bundle import expressions


def check(tab, body, probe):
    seq = 0

    def run(phase, **extra):
        return tab.evaluate(body, dict(phase=phase, seq=str(seq), **extra))

    def start(html, eligible=True, vision=False):
        nonlocal seq
        seq += 1
        tab.set_content('<!doctype html><style>label,[contenteditable]{display:block;min-height:42px}</style>' + html)
        require(tab.evaluate(probe) == eligible, f"Unexpected probe in fixture {seq}")
        return run("start", vision=vision)

    def question(content):
        return '<div class="singleQuesId" data="7">' + content + '</div>'

    stem = '<div class="stem">多选题的评分能否调整？</div>'
    options = '<ul class="answerList"><li>多选题</li><li>单选题</li></ul>'
    for label, expected in [
        ('', 'single'),
        ('<h2 class=titType>1. [单选题]（2.0分）</h2>', 'single'),
        ('<h3>二、不定项选择题（共5题，20分）</h3>', 'multiple'),
        ('<input type=hidden name=type8 value=1>', 'single'),
        ('<input type=hidden name=type7 value=1>', 'multiple'),
        ('<input type=hidden name=typeName7 value=多项选择题>', 'multiple'),
        ('<input type=hidden name=type7 value=3>', 'judge'),
        ('<input type=hidden name=type7 value=1><div class=questionType>单选题</div>', 'single'),
        ('<div hidden class=questionType>多选题</div><input type=hidden name=type7 value=0>', 'single'),
    ]:
        page = start(question(label + stem + options))["page"]
        require(page["kind"] == expected and page["title"] == '多选题的评分能否调整？', label)
    tab.evaluate("document.querySelector('[name=type7]').value='1'")
    require(run("apply", action=dict(kind="single", indices=[0])) == "stale", "Changed type accepted")
    fields = ('<input id=blank_1><input name=fill_2><div class=blank><input></div>'
              '<div class=editorBlank><div contenteditable=""></div></div>')
    notes = '<input name=notes value="private"><input id=blank_5 hidden value="private">'
    page = start(question(stem + fields + notes))["page"]
    require(page["blanks"] == 4 and "private" not in str(page), "Unrelated inputs included")
    values = ["01", "02", "03", "04"]
    require(run("apply", action=dict(kind="fill", values=values)) == "sent", "Unsupported input")
    require([run("check"), run("check")] == ["confirmed"] * 2, "Incomplete readback")
    require(tab.locator('[name=notes],#blank_5').evaluate_all('els=>els.every(e=>e.value==="private")'),
            "Edited an unrelated field")
    require(start(question(stem + notes), False) == "unavailable", "Notes treated as fields")
    require(start(question(stem + fields + '<input name=fill_5 readonly>')) == "fillreadonly", "Partial write")
    page = start(question('<input type=hidden name=type7 value=2>' + stem + '<textarea name=answer7></textarea>'))
    require(page["page"]["kind"] == "fill", "Single blank interpreted as essay")

    quiz = ('<div class=answer-item><div class=answer-title><span class=gray>[单选题]</span>'
            '<span class=html-content-box>1+1=?</span></div>'
            '<label class=option-item><input name=items type=radio>A.1</label>'
            '<label class=option-item><input name=items type=radio>B.2</label></div>')
    page = start(quiz)["page"]
    require(page["title"] == "1+1=?" and [v["text"] for v in page["options"]] == ["1", "2"], "Quiz title/options")
    require(run("apply", action=dict(kind="single", indices=[1])) == "sent", "Quiz not activated")
    require([run("check"), run("check")] == ["confirmed"] * 2, "Quiz selection not confirmed")
    require(start(quiz + quiz, False) == "paper", "Multiple questions accepted")
    require(start(quiz + '<div role=dialog>答题卡</div>', False) == "covered", "Covered quiz accepted")
    require(start(quiz.replace('answer-title', 'unrelated'), False) == "unavailable", "Unrelated answer-item")
    require(start('<form id=submitTest>' + stem + options + '</form>')["page"]["title"] == '多选题的评分能否调整？',
            "Lost surrounding form stem")

    tab.set_content(EXERCISE.read_text("utf8"))
    tab.evaluate("display({test:'mobile_multi_native_click',kind:'multiple',count:0})")
    seq += 1
    require(run("start")["page"]["kind"] == "multiple", "Native multi")
    require(run("apply", action=dict(kind="multiple", indices=[0, 2])) == "option_touch", "Initial touch")
    for _ in range(10):
        if run("check") == "option_click":
            break
    else:
        raise ValueError("No native fallback")
    tab.locator('[data-row=D] input').click()
    require(run("check") == "stale", "Real input after fallback must still cancel")
    require(not tab.locator('[data-row=C] input').is_checked(), "Continued after user intervention")

    tab.set_content(question('<img hidden width=100><div class=analysis><img width=110></div>'
                            '<div class=stem><img width=220><img width=220><img width=230></div>'
                            '<ul class=answerList><li>A.<img width=240></li><li>B.<img width=250>'
                            '<img width=260></li></ul>'))
    tab.evaluate("""async()=>{for(const el of document.images){
        const canvas=document.createElement('canvas');canvas.width=el.width;canvas.height=60;
        el.src=canvas.toDataURL();await el.decode();
    }}""")
    seq += 1
    require(run("start", vision=False) == "missing_stem", "Vision disabled")
    page = run("start", vision=True)["page"]
    images = page["images"]
    require(page["title"] == "[图片题]" and [i["option"] for i in images] == ["", "", "A", "B"], "Image owners")
    widths = tab.evaluate("""imgs=>Promise.all(imgs.map(async ({data})=>{
        const im=new Image();im.src=data;await im.decode();return im.naturalWidth;
    }))""", images)
    require(widths == [220, 230, 240, 250], "Hidden, analysis, duplicate or unordered picture")
    tab.evaluate("""async()=>{
        const el=document.querySelector('.stem img'), canvas=document.createElement('canvas');
        canvas.width=1080;canvas.height=920;
        const g=canvas.getContext('2d'), pixels=g.createImageData(canvas.width,canvas.height);
        for(let i=0;i<pixels.data.length;i++)pixels.data[i]=i%4===3?255:Math.random()*256;
        g.putImageData(pixels,0,0);el.src=canvas.toDataURL();await el.decode();
    }""")
    seq += 1
    images = run("start", vision=True)["page"]["images"]
    require(len(images) == 4 and 10000 < len(images[0]["data"]) and
            sum(len(image["data"]) for image in images) <= 290000, "Combined image budget")
    print("PASS scoped types, direct fields, unwrapped quiz, manual interruption and bounded images")


if __name__ == "__main__":
    with sync_playwright() as pw:
        chrome = pw.chromium.launch(executable_path=os.getenv("CX_BROWSER"), headless=True)
        try:
            check(chrome.new_page(offline=True, viewport={"width": 390, "height": 700}), *expressions())
        finally:
            chrome.close()
