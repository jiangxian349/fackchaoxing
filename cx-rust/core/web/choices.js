// Choice binding and verification. The session owns when to sample.
(function createChoices(dom, geometry) {
    'use strict';
    const {visible, options, containers} = dom;
    const {inView, center, disabled, available} = geometry;
    function optionNodes(el) {
        // Some layouts reuse the row class on a group. Keep its separate
        // rows, but never count a label inside a single row a second time.
        var rows = [];
        for (var n of el.querySelectorAll(options)) {
            if (!visible(n) || (rows.length && rows[rows.length-1].contains(n))) continue;
            if (n.matches('.multipleChoice,.trueOrFalse')) {
                var children = Array.from(n.querySelectorAll(options)).filter(visible);
                if (children.some(c=>!children[0].contains(c))) continue;
            }
            rows.push(n);
        }
        return rows;
    }
    // Missing styling is not a negative assertion. A visible native or
    // accessibility state that explicitly disagrees must block the action.
    function selection(n) {
        var yes = false, no = false;
        var sources = [n].concat(Array.from(n.querySelectorAll(
            'input[type=radio],input[type=checkbox],[aria-checked],[aria-selected],.check_answer,.on,.cur,.selected,.checked')));
        for (var item of sources) {
            if (!visible(item)) continue;
            if (item.matches('input[type=radio],input[type=checkbox]')) {
                if (item.indeterminate) return null;
                if (item.checked) yes = true;
                else no = true;
            }
            for (var attr of ['aria-checked','aria-selected']) {
                var value = item.getAttribute(attr);
                if (value === 'true') yes = true;
                if (value === 'false') no = true;
                if (value === 'mixed') return null;
            }
            if (item.matches('.cur,.on,.selected,.checked,.check_answer')) yes = true;
        }
        return yes && no ? null : yes;
    }
    function selected(n) {
        return selection(n) === true;
    }
    function hiddenField(active, el) {
        if (!el || !active.root.contains(el) || !el.matches('input[type="hidden"]') ||
            disabled(el) || el.readOnly || el.closest('[aria-readonly="true"]')) return false;
        var owner = el.closest(containers);
        if (owner && owner !== active.root && !owner.contains(active.root)) return false;
        var name = el.name || el.id;
        // HTML forms serialize name. A separate DOM id is common and must
        // never turn a bound answer into a display-only success.
        if (!/^answers?[0-9A-Za-z_-]+$/.test(name)) return false;
        var q = active.root.querySelector('input[name="questionId"]');
        var qid = active.root.getAttribute('data') || active.root.getAttribute('data-questionid') || (q && q.value);
        return qid ? name === 'answer'+qid || name === 'answers'+qid : /^answers?\d+$/.test(name);
    }
    function safeControl(el) {
        // The option may itself submit/reset, activate a parent link or
        // forward through a label. Re-evaluate the actual controls between
        // events, as a page handler can change type, form or for mid-press.
        for (var p = el; p; p = p.parentElement) {
            if (p.matches('a[href],area[href]')) return false;
            var control = p.matches('label') ? p.control : p;
            if (control && control.matches('button,input') && control.form &&
                /^(submit|reset|image)$/.test(control.type)) return false;
        }
        return true;
    }
    function safeOption(el) {
        return safeControl(el) && available(el);
    }
    function mobileOption(el) {
        return el.matches('div.singleChoice,div.mulChoice,div.multipleChoice,div.judgeoption,div.trueOrFalse,div.singleoption') &&
            !!el.closest('form#submitTest,.singleQuesId,.questionWrap');
    }
    // The mobile reader may briefly put an empty loading layer over the
    // question. Never click through it. Retry only before the first event.
    function loadingCover(el) {
        if (!mobileOption(el) ||
            el.ownerDocument !== document || !safeControl(el) || !inView(el)) return false;
        var hit = document.elementFromPoint(...center(el));
        return !!hit && hit.tagName === 'DIV' && !el.contains(hit) && !hit.contains(el) &&
            !hit.textContent.trim() && !hit.closest('button,a,[role=button],[role=dialog]') &&
            /^(fixed|absolute)$/.test(getComputedStyle(hit).position);
    }
    function boundChoice(h) {
        var value=h.el.value, keys=h.keys;
        if (!h.multi) return value===keys[0] || (h.truth && value===h.truth);
        // A form may store selection order, with or without separators.
        // Compare the complete set, never accept a partial or duplicate key.
        if (keys.every(k=>/^[A-Za-z]$/.test(k)) && /^[A-Za-z]+(?:[,#][A-Za-z]+)*$/.test(value))
            return value.replace(/[,#]/g,'').split('').sort().join('')===keys.slice().sort().join('');
        return [keys.join(''),keys.join(','),keys.join('#')].includes(value);
    }
    // The phone reader's choice rows listen for touch events. Stay
    // on this DOM node, never send a device-wide tap or write a form value.
    function touchChoice(current, el, wanted) {
        const w = el.ownerDocument.defaultView, [x, y] = center(el);
        let start,end;
        try {
            const point=new w.Touch({identifier:1,target:el,clientX:x,clientY:y,
                pageX:x+w.scrollX,pageY:y+w.scrollY,screenX:x,screenY:y,radiusX:6,radiusY:6,force:1});
            const args={view:w,bubbles:true,cancelable:true,changedTouches:[point]};
            start=new w.TouchEvent('touchstart',{...args,touches:[point],targetTouches:[point]});
            end=new w.TouchEvent('touchend',{...args,touches:[],targetTouches:[]});
        }catch(_){return false;}
        el.dispatchEvent(start);
        if(!current(el) || selected(el)===wanted || el.querySelector('input:disabled'))return true;
        el.dispatchEvent(end);
        return true;
    }
    function activate(active, current, nodes, multi, state) {
        // Only dispatch the original differences, once per row. A mobile
        // checkbox can toggle off as well as on. Let its handler settle
        // before touching a second row or considering a click fallback.
        const todo = nodes.map((_, i) => i).filter(i => active.targets[i]);
        var serial = multi && nodes.some(mobileOption);
        function advance() {
            while (todo.length) {
                var i=todo.shift(), el=nodes[i], want=active.expected[i];
                if (!current(el) || optionNodes(active.root)[i] !== el ||
                    el.querySelector('input:disabled')) return 'stale';
                if (selected(el) === want) continue;
                var before=state(active.root,active.frames);
                if (mobileOption(el) && touchChoice(current,el,want)) {
                    active.touched=true;
                    // A second event toggles a checkbox back off. Give its touch
                    // handler the long window before trying a click-only row.
                    if (state(active.root,active.frames) === before)
                        active.clickFallback={el,index:i,before,remaining:multi ? 8 : 3};
                } else el.click();
                if (serial && todo.length) {
                    active.pendingRow={el:el,index:i,checks:0,advance:advance};
                    break;
                }
            }
            return 'sent';
        }
        return advance();
    }
    // Native controls may fire trusted input/change during click(). Only
    // suppress those synchronous events; a later user edit still cancels.
    function applying(job, action) {
        job.applying = true;
        try { return action(); }
        finally { job.applying = false; }
    }
    function checkChoice(job, root, targetsValid, state, key) {
        var fallback = job.clickFallback;
        if (fallback) {
            if (!targetsValid(job) || optionNodes(root)[fallback.index] !== fallback.el ||
                fallback.el.querySelector('input:disabled') ||
                state(root,job.frames) !== fallback.before) job.clickFallback = null;
            else if (--fallback.remaining === 0) {
                job.clickFallback = null;
                // A fallback starts a new observation window for this row.
                if (job.pendingRow) job.pendingRow.checks = 0;
                applying(job, () => fallback.el.click());
                return window[key] === job ? 'option_click' : 'stale';
            }
        }
        var pending = job.pendingRow;
        if (pending) {
            if (!targetsValid(job) || optionNodes(root)[pending.index] !== pending.el) return 'stale';
            if (++pending.checks < 2 || selection(pending.el) !== job.expected[pending.index]) return 'wait';
            job.pendingRow = null;
            job.clickFallback = null;
            const status = applying(job, pending.advance);
            if (window[key] !== job || status !== 'sent') return 'stale';
            return 'option_next';
        }
        return null;
    }
    return {optionNodes, selection, hiddenField, safeOption, loadingCover, boundChoice, activate, applying, checkChoice};
})
