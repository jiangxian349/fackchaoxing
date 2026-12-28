/* DOM bindings and readback from the tested single-page adapter. No model access or Android bridge. */
(function createBinding(dom, geometry, blanks, choices) {
    'use strict';
    const {visible, questionRoots, questionInfo, options, modalSelector, controls, writable, answerField, editable} = dom;
    const {inView, disabled, available} = geometry;
    const {editorFrames, numberedBlanks, sameBlanks, editableBlank, blankText, fillNumbered} = blanks;
    const {optionNodes, selection, hiddenField, safeOption, loadingCover, boundChoice, activate, applying, checkChoice} = choices;
    return function bind(phase, id, {describe, write, fillOwner, prev, unconfirmed} = {}) {
        var key = Symbol.for('cx.singlePage.v2'), last = Symbol.for('cx.lastPageSequence'), job = window[key];
        const handoff = phase === 'read' && prev !== undefined;
        if (handoff && job?.id !== prev) return 'stale';
        var roots, documents, blocked, whole;
        function cancel(reason) {
            // An older callback must never invalidate a newer page.
            if (job && job.id === id && window[key] === job) job.dispose();
            return reason;
        }
        function watch(active) {
            var docs = new Set(documents);
            for (var editor of active.frames) docs.add(editor.doc);
            // Reuse the same scan that guards dispatch. A visible interruption
            // cancels this sequence even if the page later returns to normal.
            var observer = new MutationObserver(function () {
                try {
                    if (window[key] !== active || !samePage(active, inspect())) dispose();
                } catch (_) { dispose(); }
            });
            function manual(event) {
                if (!event.isTrusted || active.applying) return;
                var el = event.target;
                // A new fill response replaces edits in these exact fields only.
                if (active.fill && active.inputs.some(n => n === el || n.contains(el))) return;
                if (el && el.closest && el.closest(options + ',input,textarea,[contenteditable],button,a,[role="button"]')) dispose();
            }
            function dispose() {
                observer.disconnect();
                clearTimeout(timer);
                for (var doc of docs) {
                    for (var type of events) doc.removeEventListener(type, manual, true);
                    doc.removeEventListener('visibilitychange',dispose,true);
                }
                if (window[key] === active) delete window[key];
            }
            var timer = setTimeout(dispose, 126000), events = ['click','beforeinput','input','change'];
            active.dispose = dispose;
            for (var doc of docs) {
                for (var type of events) doc.addEventListener(type, manual, true);
                doc.addEventListener('visibilitychange',dispose,true);
                observer.observe(doc.documentElement,{subtree:true,childList:true,characterData:true,attributes:true,
                    attributeFilter:['open','aria-modal','aria-hidden','hidden','inert','role','style','class','aria-current']});
            }
        }
        function scan(doc, depth) {
            if (doc.hidden || !doc.body) return;
            documents.push(doc);
            var modals = doc.querySelectorAll(modalSelector);
            for (var m of modals) if (visible(m) && inView(m)) blocked = true;
            // Do not confuse the toolbar buttons with an open view.
            for (var heading of doc.querySelectorAll('h1,h2,h3,[role="heading"],header .title,[aria-current="page"]')) {
                if (!visible(heading) || heading.closest('button,a,[role="button"]')) continue;
                var label = heading.textContent.replace(/\s/g, '');
                if (label === '整卷浏览' || label === '试卷预览') whole = true;
                if (label === '答题卡' && inView(heading)) blocked = true;
            }
            // Some bottom sheets have no dialog semantics. Require a floating
            // container, a non-button heading and a group of numbered controls.
            for (var title of doc.querySelectorAll('div,section,aside,span')) {
                if (title.childElementCount || title.closest('button,a,[role="button"]')) continue;
                var caption = title.textContent.replace(/\s/g, '');
                if ((caption !== '答题卡' && caption !== '整卷浏览') || !visible(title)) continue;
                for (var box = title.parentElement; box && box !== doc.body; box = box.parentElement) {
                    var position = doc.defaultView.getComputedStyle(box).position;
                    if (!/^(fixed|absolute)$/.test(position) || !inView(box)) continue;
                    var numbers = Array.from(box.querySelectorAll('button,a,[role="button"],li')).filter(function(n) {
                        return /^\d+$/.test(n.textContent.trim()) && visible(n);
                    });
                    if (numbers.length >= 2) {
                        if (caption === '答题卡') blocked = true;
                        else whole = true;
                    }
                    break;
                }
            }
            for (var el of questionRoots(doc)) {
                if (Array.from(el.querySelectorAll('ul.answerList')).filter(visible).length > 1) whole = true;
                roots.push(el);
                if (roots.length > 1) { whole = true; return; }
            }
            if (depth < 2) for (var frame of doc.querySelectorAll('iframe')) {
                if (!visible(frame) || frame.closest('[contenteditable],.editorItem,.edui-editor')) continue;
                try { if (frame.contentDocument) scan(frame.contentDocument, depth+1); } catch (_) {}
            }
        }
        function inspect() {
            if (document.hidden || !document.body) return {status:'stale'};
            roots = [];
            documents = [];
            blocked = whole = false;
            scan(document, 0);
            if (whole) return {status:'paper'};
            if (blocked) return {status:'covered'};
            return {root:roots[0] || document.body};
        }
        function samePage(active, page) {
            if (page.status || active.root !== page.root || active.stamp !== signature(page.root)) return false;
            if (!sameBlanks(active.blanks,numberedBlanks(page.root))) return false;
            if (active.discover) {
                var now = active.discover();
                if (!Array.isArray(now) || now.length !== active.inputs.length ||
                    !now.every(function(n,i) {return n === active.inputs[i];})) return false;
            }
            var frames = editorFrames(page.root);
            return frames.length === active.frames.length && frames.every(function (entry, i) {
                var old = active.frames[i];
                return entry.frame === old.frame && entry.doc === old.doc && entry.body === old.body;
            });
        }
        function inside(active, el) {
            if (!el || !el.isConnected) return false;
            if (active.root.contains(el)) return true;
            return active.frames.some(function (f) {
                return active.root.contains(f.frame) && f.frame.contentDocument === f.doc && f.body.contains(el);
            });
        }
        function signature(el) {
            const {scope:root, id, qid, typeName, code} = questionInfo(el);
            var parts = [location.href, el.ownerDocument.URL, root.getAttribute('data'),
                root.getAttribute('data-questionid'), id, qid, typeName, code];
            var walk = root.ownerDocument.createTreeWalker(root, 4);
            for (var t; (t = walk.nextNode());) {
                var parent = t.parentElement;
                if (!parent || parent.closest('script,style,textarea,[contenteditable],.editorItem,.ananas-editor-answer,[aria-hidden="true"],[role=timer],.countdown')) continue;
                // Keep actual option content, including button labels and images.
                // A check_answer class on the option itself only changes selection.
                if (parent.closest('button') && !parent.closest(options)) continue;
                var text = t.data.trim();
                if (text && text !== '已选择' && text !== '已选') parts.push(text);
            }
            for (var img of root.querySelectorAll('img')) {
                if (!img.closest('[contenteditable]') && (!img.closest('button') || img.closest(options)))
                    parts.push([img.getAttribute('src'),img.getAttribute('srcset'),img.getAttribute('alt')]);
            }
            for (var n of optionNodes(el)) parts.push([n.getAttribute('name'),n.getAttribute('data-val'),n.getAttribute('data-key')]);
            return JSON.stringify(parts);
        }
        function state(root, frames) {
            var items = optionNodes(root).map(selection);
            for (var f of root.querySelectorAll('input,select,textarea,'+editable)) {
                if (f.type === 'hidden' && !/^answers?[0-9A-Za-z_-]*$/.test(f.name || f.id)) continue;
                items.push([f.checked, f.isContentEditable ? f.textContent : f.value]);
            }
            for (var editor of frames) items.push(editor.body.textContent);
            return JSON.stringify(items);
        }
        function textField(active, el) {
            if (!inside(active, el) || !available(el,active) || el.readOnly || el.closest('[aria-readonly="true"]')) return false;
            if (active.blanks && active.textTargets?.has(el)) return editableBlank(el);
            return active.root.contains(el) && answerField(el) && writable(el);
        }
        function textValue(el,active,expected) {
            if (active.blanks && active.textTargets?.has(el)) return blankText(el,expected);
            return el.isContentEditable ? el.textContent : el.value;
        }
        function targetsValid(active) {
            if (active.fields) return active.fields.every(function (field) {
                return textField(active, field.el) && field.el.name === field.name && field.el.id === field.id;
            });
            if (!active.expected) return true;
            var nodes = optionNodes(active.root);
            if (nodes.length !== active.expected.length) return false;
            for (var i = 0; i < nodes.length; i++) {
                if (selection(nodes[i]) === null || (active.targets[i] && !safeOption(nodes[i]))) return false;
            }
            var h = active.hidden;
            return !h || (hiddenField(active,h.el) && h.el.name === h.name && h.el.id === h.id);
        }
        function recorder(active) {
            function current(el) {
                if (!active.applying || window[key] !== active) return false;
                if (!samePage(active, inspect()) || !targetsValid(active) ||
                    (el != null && (!inside(active,el) || !available(el,active)))) {
                    active.dispose();
                    return false;
                }
                return true;
            }
            function record(nodes, spec) {
                if (!current() || active.expected || active.fields) return 'invalid';
                const live = optionNodes(active.root), want = [], targets = [];
                const multi = typeof spec !== 'number';
                let changed = false;
                if (!nodes || !nodes.length || live.length !== nodes.length) return 'unavailable';
                if (active.waitNodes && !nodes.every(function(n,i){return n === active.waitNodes[i];}))
                    return 'unavailable';
                for (var i = 0; i < nodes.length; ++i) {
                    var node = nodes[i];
                    if (node !== live[i] || disabled(node) || node.querySelector('input:disabled')) return 'unavailable';
                    const prior = selection(node);
                    if (prior === null) return 'invalid';
                    want[i] = multi ? spec.has(i) : i === spec;
                    if (prior !== want[i]) changed = true;
                    targets[i] = multi ? prior !== want[i] : want[i];
                    if (targets[i] && !safeOption(node)) {
                        if (loadingCover(node)) {
                            active.waitNodes = nodes;
                            return 'option_wait';
                        }
                        return 'unavailable';
                    }
                }
                if (!want.some(Boolean)) return 'invalid';
                if (!changed) return 'same';
                active.multi = multi;
                active.expected = want;
                active.targets = targets;
                // The writer and readback must agree on the original hidden fields.
                record.hiddenNodes = Array.from(active.root.querySelectorAll('input[type=hidden]'))
                    .filter(n => hiddenField(active,n));
                active.needsHidden = record.hiddenNodes.length > 0;
                return '';
            }
            record.root = active.root;
            record.inputs = active.inputs;
            record.choices = function () { return optionNodes(active.root); };
            record.current = current;
            record.activate = (nodes, multi) => activate(active, current, nodes, multi, state);
            if (active.blanks) record.numbered = function (values,mobileWrite) {
                return fillNumbered(active,record,values,mobileWrite,textField);
            };
            record.hidden = function (el, keys, multi, truth) {
                if (!current() || !active.expected || !keys.length || !keys.every(k=>k.trim()) ||
                    !hiddenField(active,el) || active.hidden) return false;
                active.hidden = {el:el,name:el.name,id:el.id,keys:keys,multi:multi,truth:truth};
                return true;
            };
            record.text = function (nodes, values) {
                if (!current() || active.expected || active.fields || !nodes || !nodes.length ||
                    !Array.isArray(values) || values.length !== nodes.length) return false;
                if (active.inputs && (active.inputs.length !== nodes.length ||
                    !nodes.every(function(n,i) {return n === active.inputs[i];}))) return false;
                var fields = [], seen = new Set(), changed = false;
                for (var i = 0; i < nodes.length; i++) {
                    var el = nodes[i], value = values[i];
                    if (typeof value !== 'string' || !value.trim() || seen.has(el) || !textField(active,el)) return false;
                    seen.add(el);
                    if (textValue(el,active,value) !== value) changed = true;
                    fields.push({el:el,name:el.name,id:el.id,value:value});
                }
                if (!changed && !active.fill) return false;
                active.fields = fields;
                return true;
            };
            return record;
        }
        function readback(active) {
            if (!targetsValid(active)) return null;
            if (active.expected) {
                const rows = optionNodes(active.root);
                if (rows.length !== active.expected.length || rows.some((n,i) => selection(n) !== active.expected[i])) return null;
                if (active.needsHidden && !active.hidden) return null;
                if (active.hidden && !boundChoice(active.hidden)) return null;
            } else if (active.fields) {
                if (active.verifyBlanks && !active.verifyBlanks()) return null;
                for (var field of active.fields) if (textValue(field.el,active,field.value) !== field.value) return null;
            } else return null;
            var sample = state(active.root, active.frames);
            // A repeated fill can legitimately write the same text.
            return !active.fill && sample === active.before ? null : sample;
        }
        function confirmedChoice(active) {
            return !active.fill && !active.fields && active.used && active.samples >= 2 &&
                active.after && active.after === readback(active);
        }
        function safeNext(el) {
            if (!available(el) || el.closest('a[href],label,[formaction],[download],textarea,select,summary')) return false;
            // A span inside a submit/reset control activates its ancestor. A
            // label may forward even to a form control outside the current form.
            var control = el.closest('button,input,[role="button"]');
            if (!control || !available(control)) return false;
            for (var p = el; p; p = p.parentElement) {
                if (p !== el && !p.matches('button,input,[role="button"]')) continue;
                if (p.matches('button,input') && p.type !== 'button' &&
                    (p.form || p.hasAttribute('type') || p.matches('input'))) return false;
                var name = (p.innerText || p.value || p.getAttribute('aria-label') || '').replace(/\s/g,'');
                if (name !== '下一题' && name !== '下题') return false;
                var desc = (p.title || '') + (p.getAttribute('aria-label') || '');
                if (/提交|交卷|重置|整卷|答题卡|预览|结束/.test(desc)) return false;
            }
            return true;
        }
        function nextButton() {
            var matches = Array.from(document.querySelectorAll('#nextQuestion,#topreview2')).filter(safeNext);
            return matches.length === 1 ? matches[0] : null;
        }
        try {
            if (phase === 'drop') {
                return cancel('dropped');
            }
            var starting = phase === 'start';
            if (starting) {
                if (!/^[1-9]\d*$/.test(id) || Number(id) <= (window[last] || 0)) return 'stale';
                if (job) job.dispose();
                Object.defineProperty(window,last,{value:Number(id), configurable:true});
            }
            var page = inspect();
            if (page.status) return cancel(page.status);
            if (handoff && (!job.multi || !samePage(job,page) || !confirmedChoice(job))) return 'stale';
            if (phase === 'read') return describe(page.root, optionNodes, numberedBlanks, roots.length);
            var root = page.root;
            if (starting) {
                if (job && job.id === id) return 'stale';
                var frames = editorFrames(root);
                var start = {id:id,root:root,stamp:signature(root),frames:frames,before:state(root,frames),
                    used:false,expected:null,fields:null,hidden:null,samples:0,after:null,
                    blanks:numberedBlanks(root)};
                start.fill = typeof fillOwner === 'string';
                if (start.fill && start.blanks) {
                    if (start.blanks.error) return start.blanks.error;
                    if (fillOwner && fillOwner !== start.blanks.qid) return 'fillowner';
                    start.inputs = start.blanks.slots.map(s => s.body);
                } else if (start.fill) {
                    start.discover = () => controls(root);
                    start.inputs = start.discover();
                    if (!Array.isArray(start.inputs) || !start.inputs.length) return 'fillbinding';
                }
                if (start.inputs) start.textTargets = new Set(start.inputs);
                Object.defineProperty(window,key,{value:start, configurable:true});
                watch(start);
                return true;
            }
            if (!job || job.id !== id || !samePage(job,page)) return cancel('stale');
            if (phase === 'apply') {
                if (job.used) return cancel('stale');
                if (!job.fill && job.before !== state(root,job.frames)) return cancel('stale');
                job.used = true;
                var result = applying(job, () => write(recorder(job)));
                if (window[key] !== job) return 'stale';
                if (result === 'option_wait' && job.waitNodes && !job.expected && !job.fields) {
                    job.used = false;
                    return result;
                }
                if (typeof result === 'string' && /^(same|unavailable|stale|fill[a-z]+)$/.test(result))
                    return cancel(result);
                if (result !== 'sent') return cancel('invalid');
                return job.touched ? 'option_touch' : 'sent';
            }
            if (phase === 'check' && job.used) {
                // On a click-only variant wait for asynchronous touch handlers
                // first. Any change, cover, replacement or manual edit cancels
                // the fallback. Never click an option that has already reacted.
                const progress = checkChoice(job, root, targetsValid, state, key);
                if (progress) return progress === 'stale' ? cancel(progress) : progress;
                var sample = readback(job);
                if (sample === null || (job.after !== null && sample !== job.after)) {
                    job.after = null;
                    job.samples = 0;
                    return 'wait';
                }
                job.after = sample;
                job.samples++;
                return 'confirmed';
            }
            if (phase === 'next') {
                job.dispose();
                if (unconfirmed === true) {
                    if (!job.used || !job.expected || !targetsValid(job)) return 'stale';
                } else if (!confirmedChoice(job)) return 'stale';
                var button = nextButton();
                if (!button) return 'invalid';
                button.click();
                return 'advanced';
            }
            return 'stale';
        } catch (_) { return cancel('invalid'); }
        finally {
            // A successful read already replaced the old job. Only retire its own predecessor.
            if (handoff && window[key] === job) job.dispose();
        }
    };
})
