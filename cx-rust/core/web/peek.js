/* A passive check for keyboard routing. Never reads input values or copies page content. */
(function probe(dom){
    'use strict';
    try {
        if(document.hidden || !document.body) return false;
        const {visible: show, questionRoots, options: rows, modalSelector, controls, writable} = dom;
        let count=0, eligible=false, blocked=false;
        function scan(doc, depth) {
            if(!doc?.body||doc.hidden||blocked||count>1)return;
            for(const m of doc.querySelectorAll(modalSelector)){
                if(show(m)){blocked=true;return;}
            }
            for (const n of doc.querySelectorAll('h1,h2,h3,[role=heading],header .title,[aria-current=page]')){
                if (!n.closest('button,a,[role=button]') && show(n) && /^(整卷浏览|试卷预览|答题卡)$/.test(n.textContent.replace(/\s/g,''))){
                    blocked=true;return;
                }
            }
            for(const r of questionRoots(doc)){
                if(++count>1 || Array.from(r.querySelectorAll('ul.answerList')).filter(show).length>1){
                    blocked=true;return;
                }
                eligible=Array.from(r.querySelectorAll(rows)).filter(show).length>1 ||
                    controls(r).some(writable) ||
                    Array.from(r.querySelectorAll('[id^="ananas-editor-answer"] iframe')).some(show);
            }
            if(depth<2)for(const frame of doc.querySelectorAll('iframe')){
                if(show(frame)&&!frame.closest('[contenteditable],.editorItem,.edui-editor,[id^=ananas-editor-answer]')){
                    try{scan(frame.contentDocument,depth+1);}catch(_){}
                }
            }
        }
        scan(document,0);
        return count===1 && eligible && !blocked;
    }catch(_){return false;}
})
