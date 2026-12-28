// Read-only question extraction. A start binds the detected page to this sequence.
(function createReader(dom, guard, cmd) {
    'use strict';
    const clean = value => String(value || '').replace(/\s+/g, ' ').trim();
    const excluded = 'script,style,button,select,textarea,input,[contenteditable],iframe,.editorItem,.edui-editor,[role=timer],.countdown,.completionList,.editorBlank,.quiz-input,[hidden],[aria-hidden=true]';
    const namedStem = '.questionTitle,.question-title,.question_title,.mark_name,.questionStem,.Zy_TItle,.Cy_TItle,.TiMu,.stem,.subject-title,.topic';
    const {visible, options: optionSelector, controls, writable} = dom;
    const typeLabels = '.questionType,.type_tit,.question-type,.titType,.answer-title .gray';
    const ignoredContent = excluded+',nav,footer,.score,.editorItemNoEditor,.ananas-editor-answer,.answerAnalysis,.analysis,.correctAnswer';
    const ignore = ignoredContent+','+optionSelector+',.answerList,'+typeLabels;
    const heading = text => text.replace(/[\s\u200b\ufeff]/g,'')
        .replace(/^[一二三四五六七八九十百零〇\d]+[.．、:：]/,'')
        .replace(/[（(【\[][共计每题小空分值总道个含得0-9.，,、:：；;]+[）)】\]]$/,'')
        .replace(/^[【\[](.*)[】\]]$/,'$1');
    function typeOf(text) {
        const s=heading(text);
        if(/^(单项选择|单选)题?$/.test(s))return 'single';
        if(/^(多项选择|多选|不定项选择)题?$/.test(s))return 'multiple';
        if(/^判断题?$/.test(s))return 'judge';
        if(/^填空题?$/.test(s))return 'fill';
        if(/^(简答|论述)题?$/.test(s))return 'text';
        return '';
    }
    function metadata(text) {
        return !heading(text) || !!typeOf(text) || /^(?:第[一二三四五六七八九十百零〇\d]+[题空]|选择题?)$/.test(heading(text));
    }
    function questionType({scope,typeName,code}){
        // Never look for a type keyword inside a stem, option or draft.
        function label(selector) {
            for(const el of scope.querySelectorAll(selector)){
                if(el.closest(ignoredContent+','+optionSelector) || !visible(el))continue;
                const kind=typeOf(el.textContent);
                if(kind)return kind;
            }
        }
        return label(typeLabels+',.type,.tit h3') || typeOf(typeName) ||
            (/^[0-3]$/.test(code)?['single','multiple','fill','judge'][code]:label('h2,h3'));
    }
    // Use rendered line boundaries, not a space between every syntax-highlighted
    // span. Never include editable elements, drafts, hidden mirrors or options.
    function ownText(el) {
        const out = [], stack = [el], win = el.ownerDocument.defaultView;
        let visited = 0, length = 0;
        function line() {
            if(out.length && !out[out.length-1].endsWith('\n'))out.push('\n');
        }
        while(stack.length) {
            const n=stack.pop();
            if(n===null){line();continue;}
            if(++visited>16000)return '';
            if(n.nodeType===3){
                const t=n.data.replace(/\r\n?/g,'\n').replace(/\u00a0/g,' ');
                if(!t || (!t.trim() && /[\r\n]/.test(t) && !n.parentElement.closest('pre,code')))continue;
                length+=t.length;
                if(length>64000)return '';
                out.push(t);
                continue;
            }
            if(n.nodeType!==1 || n.matches(ignore))continue;
            const style=win.getComputedStyle(n);
            if(style.display==='none'||style.visibility!=='visible'||style.opacity==='0')continue;
            if(n.matches('h1,h2,h3,h4,[role=heading]') && metadata(n.textContent))continue;
            if(n.tagName==='BR'){out.push('\n');continue;}
            if(n!==el && /^(block|list-item|table-row|flex|grid)$/.test(style.display)){
                line();stack.push(null);
            }
            for(let child=n.lastChild;child;child=child.previousSibling)stack.push(child);
        }
        return out.join('').trim();
    }
    function title(root) {
        if(root.matches('ul.answerList')) root=root.closest('.singleQuesId,.questionWrap,form#submitTest')||root;
        // The mobile parser uses h2.titType for the section type and
        // div.ans-cc.timuStyle for the actual prompt. A comma-separated CSS
        // query would return the earlier heading even if it was listed last.
        const first=root.querySelector(namedStem+',.fontLabel,h2,h3');
        const header=!!first && first.matches('h2,h3,.titType') && metadata(first.textContent);
        const groups=[
            ['timu','.ans-cc.timuStyle'],
            ['stem','.stem .ans-cc'],
            ['named','.answer-title .html-content-box,.answer-title p,.workTextWrap,'+namedStem],
            ['body','.tit,.fontLabel']
        ];
        for(const [source,selector] of groups){
            const candidates=Array.from(root.querySelectorAll(selector))
                .filter(n=>!n.closest(ignore) && visible(n));
            const group=new Set(candidates);
            const items=candidates.filter(n=>{
                for(let p=n.parentElement;p&&p!==root;p=p.parentElement)if(group.has(p))return false;
                return true;
            });
            const texts=items.map(ownText).filter(t=>t&&!metadata(t));
            if(texts.length)return {text:texts.join('\n'),source,header};
        }
        const text=ownText(root);
        return {text:metadata(text)?'':text,source:'body',header};
    }
    // Only pixels already available to this page. Keep the entire request
    // below the bridge limit, including Android JSONObject's escaped slashes.
    function pictures(scope, entries, page) {
        const candidates=[], seen=new Set(), images=[];
        for(const el of scope.querySelectorAll('img')){
            if(!el.complete || el.naturalWidth<=40 || el.naturalHeight<=20 ||
                el.closest(ignoredContent+','+typeLabels+',.option-name,.check') || !visible(el) ||
                !el.clientWidth || !el.clientHeight)continue;
            const index=entries.findIndex(n=>n.contains(el));
            if(index<0 && el.closest(optionSelector))continue;
            const option=page.options[index]?.key || '';
            const key=option+':'+(el.currentSrc||el.src);
            if(seen.has(key))continue;
            seen.add(key);
            candidates.push({el,option,index});
            if(candidates.length===16)break;
        }
        if(!candidates.length)return images;
        candidates.sort((a,b)=>a.index-b.index);
        const size=s=>s.length+(s.match(/\//g)||[]).length;
        let remaining=Math.min(290000,344000-size(JSON.stringify(page)));
        for(let i=0;i<candidates.length && remaining>0 && images.length<4;i++){
            const {el,option}=candidates[i];
            const limit=remaining/Math.min(4-images.length,candidates.length-i);
            try {
                const canvas=scope.ownerDocument.createElement('canvas'), ctx=canvas.getContext('2d');
                let ratio=Math.min(1,1080/el.naturalWidth,920/el.naturalHeight);
                for(let attempt=0;attempt<3;attempt++){
                    canvas.width=Math.max(1,Math.floor(el.naturalWidth*ratio));
                    canvas.height=Math.max(1,Math.floor(el.naturalHeight*ratio));
                    ctx.fillStyle='white';ctx.fillRect(0,0,canvas.width,canvas.height);
                    ctx.drawImage(el,0,0,canvas.width,canvas.height);
                    const data=canvas.toDataURL('image/jpeg',0.78);
                    if(!data.startsWith('data:image/jpeg;base64,'))break;
                    const n=size(data);
                    if(n<=limit){
                        images.push({option,data});
                        remaining-=n;
                        break;
                    }
                    ratio*=0.9*Math.sqrt(limit/n);
                }
            }catch(_){/* Cross-origin images cannot be read. Try the next one. */}
        }
        return images;
    }
    function label(i){
        let out='';
        for(i+=1;i>0;i=Math.floor((i-1)/26))out=String.fromCharCode(65+(i-1)%26)+out;
        return out;
    }
    function option(el,i){
        const raw=clean(el.getAttribute('name')||el.getAttribute('data-key'));
        const key=/^[A-Za-z]{1,2}$/.test(raw)?raw.toUpperCase():label(i);
        const value=clean(el.getAttribute('data-val'))||(/^(true|false)$/i.test(raw)?raw:'');
        const text=clean(el.innerText||el.textContent)
            .replace(new RegExp('^'+key+'(?:[.、．:：\\s]+|(?=正确$|错误$|对$|错$))','i'),'').trim();
        return {key,text:(!text||text===key&&/^(true|false)$/i.test(value))?value:text};
    }
    function judgeValue(el,i){
        const text=option(el,i).text;
        if(/^(正确|对|是|√|✓|✔|true|yes)$/i.test(text))return 'true';
        if(/^(错误|错|否|×|✗|✘|false|no)$/i.test(text))return 'false';
        return '';
    }
    function describe(root, optionNodes, numbered, roots) {
        if(roots!==1) return 'unavailable';
        const nums=numbered(root);
        if(nums?.error)return nums.error;
        const entries=optionNodes(root), fields=nums?[]:controls(root);
        const info=dom.questionInfo(root), {qid}=info;
        if(qid && !info.valid)return 'fillowner';
        if(qid && fields.some(n=>{
            const m=/^answers?(\d+)(?:[_-]|$)/i.exec(n.name||n.id||'');
            return m && m[1]!==qid;
        }))return 'fillowner';
        if(entries.length>100) return 'options';
        const options=entries.map(option);
        const blanks=nums ? nums.slots.length : fields.length;
        const type=questionType(info);
        let kind;
        if(entries.length>=2 && blanks===0){
            if(type==='single'||type==='multiple'||(type==='judge'&&entries.length===2))kind=type;
            else if(type)return 'unavailable';
            else if(entries.length===2 && (entries.every(e=>e.matches('.judgeoption,.trueOrFalse'))||
                entries.every(e=>/^(true|false)$/i.test(e.getAttribute('data-val')||e.getAttribute('name')||''))||
                options.every(o=>/^(正确|错误|对|错|是|否|√|×|true|false)$/i.test(o.text))))kind='judge';
            else kind=root.querySelector('.mulChoice,.multipleChoice,input[type=checkbox],input[type=hidden][name^=answers]')?'multiple':'single';
        }else if(!entries.length && blanks){
            if(fields.some(n=>!writable(n)))return 'fillreadonly';
            if(type && type!=='fill' && type!=='text')return 'unavailable';
            kind=(blanks===1 && !nums && type!=='fill' && !fields[0].closest('.editorBlank,.completionList,.quiz-input,.fillBlank') &&
                (type==='text'||fields[0].matches('textarea')&&!/[-_]\d+$/.test(fields[0].name||fields[0].id)))?'text':'fill';
        }else return 'unavailable';
        if(cmd.prev !== undefined && kind !== 'multiple')return 'stale';
        const stem=title(root);
        if(stem.text.length>16000 || options.some(o=>o.text.length>4096))return 'question';
        const page={title:stem.text,kind,options,blanks};
        if(cmd.vision){
            page.images=pictures(info.scope,entries,page);
            if(!page.title && page.images.some(img=>!img.option))page.title='[图片题]';
        }
        if(!page.title)return 'missing_stem';
        const started=guard('start',cmd.seq,{fillOwner:kind==='fill'?qid:null});
        if(started!==true)return started;
        return {page,
            source:stem.text?stem.source:'photo',skippedHeading:stem.header};
    }
    return {clean, writable, controls, label, judgeValue, describe};
})
