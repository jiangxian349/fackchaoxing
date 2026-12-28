// Numbered editors, field identity, synchronization and verification.
(function createBlanks(dom, geometry) {
    'use strict';
    const {visible, editors, containers, editable} = dom;
    const {disabled} = geometry;
    function editorFrames(root) {
        var result = [];
        for (var frame of root.querySelectorAll('iframe')) {
            if (!visible(frame) || !frame.closest(editors)) continue;
            var doc = frame.contentDocument;
            if (doc && doc.body) result.push({frame:frame,doc:doc,body:doc.body});
        }
        return result;
    }
    // The question and ordinal belong to the answer container, not the
    // iframe id or the editor registry. A missing/duplicate index is ambiguous.
    function numberedBlanks(root) {
        var boxes = Array.from(root.querySelectorAll('[id^="ananas-editor-answer"]'));
        var pattern = /^ananas-editor-answer([A-Za-z0-9_-]{1,96})-(0|[1-9]\d*)$/;
        if (!boxes.some(function(b) {return pattern.test(b.id) && b.querySelector('iframe');})) return null;
        var slots = [], qid, first, form = boxes[0].closest('form,.singleQuesId,.questionWrap');
        var owner = root.closest('.singleQuesId,.questionWrap') || root;
        var inputs = owner.querySelectorAll('input[name="questionId"]');
        if (!form || inputs.length > 1) return {error:'fillowner'};
        for (var box of boxes) {
            var m = pattern.exec(box.id);
            if (!m || (qid && qid !== m[1]) ||
                box.closest('form,.singleQuesId,.questionWrap') !== form) return {error:'fillowner'};
            if (!slots.length) first = m[2] === '0' ? 0 : 1;
            if (m[2] !== String(first + slots.length)) return {error:'fillowner'};
            qid = m[1];
            var frames = box.querySelectorAll('iframe');
            if (frames.length !== 1) return {error:'fillframe'};
            var frame = frames[0], content = frame.contentDocument;
            if (!content || !content.body || !visible(frame)) return {error:'fillframe'};
            slots.push({box:box, frame:frame, body:content.body, number:first+slots.length, frameId:frame.id});
        }
        var ids = [owner.getAttribute('data'),owner.getAttribute('data-questionid'),inputs[0] && inputs[0].value];
        if (ids.some(function(v) {return v && v !== qid;})) return {error:'fillowner'};
        return {qid:qid, slots:slots, form:form};
    }
    function sameBlanks(a,b) {
        if (!a || !b) return a === b;
        if (a.error || b.error) return a.error === b.error;
        return a.qid === b.qid && a.form === b.form && a.slots.length === b.slots.length &&
            a.slots.every(function(s,i) {
                var other = b.slots[i];
                return s.box === other.box && s.frame === other.frame && s.body === other.body &&
                    s.number === other.number && s.frameId === other.frameId;
            });
    }
    function blankPlaceholder(text) {
        return /^(?:请输入(?:第\d+空)?(?:答案|内容)?[。.…]*)?$/.test(text.replace(/[\s\u200B\uFEFF]/g,''));
    }
    // Formatting on a placeholder is not editor identity.
    function editableBlank(body) {
        return body.isContentEditable && !body.querySelector(
            'img,video,audio,object,embed,iframe,svg,math,canvas,table,input,textarea,button,select') &&
            (!body.querySelector('[contenteditable="false"]') || blankPlaceholder(body.textContent));
    }
    function blankHolder(slot,root) {
        var holder = slot.box;
        for (var p = slot.box.parentElement; p && p !== root; p = p.parentElement) {
            if (!p.matches('.editorItem,.editorBlank,.completionList,.jdt,.ananas-editor-answer')) continue;
            if (p.querySelectorAll('[id^="ananas-editor-answer"]').length !== 1) break;
            holder = p;
        }
        return holder;
    }
    // The mobile form uses a local answer textarea alongside each frame. Its
    // name concatenates the question and ordinal (which can be zero-padded).
    // Resolve the pair before the generic mirror-name checks. Never guess the
    // boundary between two numbers from the name alone.
    function mobilePair(slot,group,holder,linked) {
        var fields = holder.querySelectorAll('textarea[name^="answer"][id^="my-content"]');
        if (fields.length !== 1) return null;
        var field = fields[0];
        if (!field.isConnected || field.readOnly || disabled(field) || visible(field) ||
            field.closest('[aria-readonly="true"],[inert]') ||
            (field.hasAttribute('form') && (!field.form || field.form !== slot.frame.closest('form')))) return null;
        function numbered(key,prefix) {
            if (key.indexOf(prefix) !== 0) return false;
            var suffix = /^(\d+)$/.exec(key.slice(prefix.length));
            return !!suffix && Number(suffix[1]) === slot.number;
        }
        if (!numbered(field.name,'answer'+group.qid) ||
            !numbered(field.id,'my-content'+group.qid+'-')) return null;
        // A UEditor may maintain a second private textarea. Only the page's
        // paired field is an answer mirror. If the other target is ambiguous
        // use the original iframe fallback, without invoking that editor's sync.
        var separate = linked && linked.nodeType && linked !== field;
        return {el:field,name:field.name,id:field.id,paired:true,separate:!!separate};
    }
    // An answer textarea may be a sibling of the editor instead of u.textarea.
    // Resolve at most one textarea and one hidden input local to this blank.
    function blankMirrors(slot,group,root,holder,u) {
        var found = [], linked = u && u.textarea;
        if (linked && !linked.nodeType) linked = linked[0];
        var mobile = mobilePair(slot,group,holder,linked);
        if (mobile) return [mobile];
        var candidates = new Set(holder.querySelectorAll('textarea,input[type="hidden"]'));
        if (linked && linked.nodeType) candidates.add(linked);
        var prefix = 'answer'+group.qid, exact = new RegExp('^'+prefix+'(?:[-_]'+slot.number+'|\\['+slot.number+'\\])$');
        for (var n of candidates) {
            var name = n.name || '', id = n.id || '', local = holder.contains(n);
            var known = exact.test(name) || exact.test(id);
            var unnamed = !name && !id && local && n.tagName === 'TEXTAREA' && !visible(n);
            if (!known && !unnamed && n !== linked && !/^(answer|blank|my-content|editorValue)(?:$|[\d\[_-])/.test(name||id)) continue;
            // A form-level textarea must be directly linked by the editor
            // and identify this question and slot, outside any other question.
            if (!n.isConnected || !n.matches('textarea,input[type="hidden"]') ||
                (!local && !known) || n.readOnly || disabled(n) || n.closest('[aria-readonly="true"],[inert]') ||
                (n.hasAttribute('form') && (!n.form || n.form !== slot.frame.closest('form'))) ||
                /(?:memo|notes?|remark|comment|search)/i.test(name+' '+id)) return null;
            if (!root.contains(n) && (n !== linked || !known || !n.form ||
                n.form !== slot.frame.closest('form') || n.closest(containers))) return null;
            for (var key of [name,id]) {
                if (/^answer\d/.test(key) && !exact.test(key) && !(local && key === prefix)) return null;
            }
            if (n.type !== 'hidden' && visible(n)) return null;
            if (found.some(function(m){return m.el.tagName === n.tagName;})) return null;
            found.push({el:n,name:name,id:id});
        }
        return found;
    }
    function blankBinding(slot, group, root) {
        var win = root.ownerDocument.defaultView, frame = slot.frame, body = slot.body;
        if (!frame.isConnected || !frame.contentDocument || frame.contentDocument.body !== body) return {error:'fillframe'};
        if (!editableBlank(body) || frame.closest('[inert],[readonly],[disabled],[aria-readonly="true"],[aria-disabled="true"],.disabled') ||
            body.matches('[readonly],[aria-readonly="true"],[aria-disabled="true"]')) return {error:'fillreadonly'};
        var indexBox = frame.closest('[data-editorindex]');
        var index = indexBox && indexBox.getAttribute('data-editorindex'), instances = new Set();
        if (index != null) index = index.trim();
        function match(entry, indexed) {
            var u = entry && (entry.ueditor || entry);
            if (!u) return true;
            var target = u.body || u.editor;
            if (target === body || (!target && u.iframe === frame) ||
                (target && target.nodeType === 1 && target.contains(frame) && target.querySelectorAll('iframe').length === 1)) instances.add(u);
            else if (indexed) {
                // Some indexed wrappers only expose setContent. A concrete
                // reference to another frame must never fall back by position.
                if ((target && target.nodeType) || (u.iframe && u.iframe.nodeType && u.iframe !== frame)) return false;
                if (u.readOnly || u.disabled || u.isReady === false) return false;
                if (typeof u.setContent === 'function') instances.add(u);
            }
            return true;
        }
        if (index && (!root.contains(indexBox) || !/^(0|[1-9]\d*)$/.test(index) ||
            (win.editors && !match(win.editors[index],true)))) return {error:'fillindex'};
        for (var registry of [win.editors,win.UE && win.UE.instants,win.UE && win.UE.instances]) {
            if (registry && typeof registry === 'object') for (var k of Object.keys(registry)) match(registry[k],false);
        }
        match(frame.contentWindow.editor,false);
        if (instances.size > 1) return {error:'fillindex'};
        var u = instances.values().next().value;
        if (!u && !/^ueditor_\d+$/.test(frame.id)) return {error:'fillindex'};
        if (u && (u.isReady === false || u.readOnly || u.disabled)) return {error:'fillreadonly'};
        if (u && u.iframe && u.iframe.nodeType && u.iframe !== frame) return {error:'fillindex'};
        var holder = blankHolder(slot,root), mirrors = blankMirrors(slot,group,root,holder,u);
        if (!mirrors) return {error:'fillmirror'};
        return {u:u,holder:holder,mirrors:mirrors,index:index,indexBox:indexBox};
    }
    function keepsBinding(a,b) {
        return !b.error && a.u === b.u && a.index === b.index && a.indexBox === b.indexBox &&
            a.holder === b.holder && a.mirrors.every(function(m) {
                return b.mirrors.some(function(n) {
                    return m.el === n.el && m.name === n.name && m.id === n.id;
                });
            });
    }
    function blankText(node,expected) {
        if (node.textContent === expected || !node.querySelector('br')) return node.textContent;
        var copy = node.cloneNode(true);
        for (var br of copy.querySelectorAll('br')) br.replaceWith('\n');
        return copy.textContent;
    }
    function mirrorMatches(el,value,allowEmpty) {
        if (el.value === value || (allowEmpty && blankPlaceholder(el.value))) return true;
        var tmp = el.ownerDocument.createElement('template');
        tmp.innerHTML = el.value;
        var text = blankText(tmp.content,value);
        return text === value || (allowEmpty && blankPlaceholder(text) &&
            !tmp.content.querySelector('img,video,audio,object,embed,iframe,svg,math,canvas,table'));
    }
    function fillNumbered(active, record, values, mobileWrite, textField) {
        var group = active.blanks, root = active.root, win = root.ownerDocument.defaultView;
        if (group.error) return group.error;
        if (group.slots.length !== values.length) return 'fillcount';
        var nodes = [], before = [], bindings = [], backups = new Set(), used = new Set();
        for (var slot of group.slots) {
            var b = blankBinding(slot,group,root);
            if (b.error) return b.error;
            if (b.u && used.has(b.u)) return 'fillindex';
            if (b.u) used.add(b.u);
            var draft = blankText(slot.body);
            for (var m of b.mirrors) {
                if (backups.has(m.el)) return 'fillmirror';
                backups.add(m.el);
            }
            if (!textField(active,slot.body)) return 'fillblocked';
            nodes.push(slot.body);
            before.push(draft);
            bindings.push(b);
        }
        // A separate visible answer field is ambiguous. An unrelated hidden
        // aggregate elsewhere in the form is not a blank and is left untouched.
        for (var n of root.querySelectorAll('textarea,input:not([type="hidden"]),'+editable)) {
            if (!backups.has(n) && /^(?:answer|blank|my-content)(?:$|\d|[-_\[])/.test(n.name || n.id) && visible(n))
                return 'fillextra';
        }
        if (!record.text(nodes,values)) return 'fillblocked';
        function intact(count,writing) {
            return group.slots.every(function(slot,i) {
                var bound = bindings[i], live = blankBinding(slot,group,root);
                if (!keepsBinding(bound,live)) return false;
                // A focus change may update the next editor's placeholder.
                // Always verify written ordinals, and never skip identity checks.
                if (i < count && blankText(nodes[i],values[i]) !== values[i]) return false;
                if (bound.mirrors.length === live.mirrors.length) return true;
                // Some editors create their hidden textarea on the first
                // setContent/sync. Only the slot being written can gain one.
                if (i !== writing) return false;
                for (var m of live.mirrors) {
                    if (bound.mirrors.some(function(old){return old.el === m.el;})) continue;
                    if (backups.has(m.el) || !mirrorMatches(m.el,values[i],true)) return false;
                    backups.add(m.el);
                }
                bound.mirrors = live.mirrors;
                return true;
            });
        }
        function current(count,writing) {return record.current() && intact(count,writing);}
        active.verifyBlanks = function() {
            return intact(nodes.length) && bindings.every(function(b,i) {
                return b.mirrors.every(function(m) {return mirrorMatches(m.el,values[i],false);});
            });
        };
        function signal(el,type) {
            var view = el.ownerDocument.defaultView;
            var EventType = type === 'keyup' ? view.KeyboardEvent : view.Event;
            el.dispatchEvent(new EventType(type,{bubbles:true}));
        }
        // A callback may replace the field. Recheck the original pair before each lookup.
        function mobileSlot(i) {
            const slot = group.slots[i], binding = bindings[i];
            return function(target) {
                if (!record.current() || !keepsBinding(binding,blankBinding(slot,group,root))) return null;
                return target === 'frame' ? slot.frame : binding.mirrors[0].el;
            };
        }
        for (var i=0; i<nodes.length; ++i) {
            if (!current(i)) return 'fillchanged';
            var node = nodes[i], binding = bindings[i], u = binding.u, value = values[i];
            var html = value.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/\r?\n/g,'<br>');
            if (binding.mirrors.length === 1 && binding.mirrors[0].paired) {
                if (!mobileWrite(binding.mirrors[0].separate ? null : u,value,html,mobileSlot(i),signal)) return 'fillsync';
                if (!current(i+1,i)) return 'fillchanged';
                continue;
            }
            var viaEditor = false;
            if (u && typeof u.clearPlaceHolder === 'function' && blankPlaceholder(before[i])) {
                try { u.clearPlaceHolder('请输入答案'); } catch (_) {}
                if (blankPlaceholder(blankText(node))) before[i] = blankText(node);
                if (!current(i,i)) return 'fillchanged';
            }
            if (u && typeof u.setContent === 'function') {
                try { u.setContent(html); viaEditor = true; } catch (_) {}
            }
            if (blankText(node,value) !== value && blankText(node,before[i]) === before[i]) {
                if (!current(i,i)) return 'fillchanged';
                node.innerHTML = html;
                viaEditor = false;
            }
            if (!current(i+1,i)) return 'fillchanged';
            if (viaEditor && typeof u.adjustHeight === 'function') {
                try { u.adjustHeight(); } catch (_) {}
                if (!current(i+1,i)) return 'fillchanged';
            }
            for (var type of (viaEditor ? ['input','change','keyup','blur'] : ['input','blur'])) {
                signal(node,type);
                if (!current(i+1,i)) return 'fillchanged';
            }
            if (viaEditor) {
                for (var call of [['fireContentChange'],['fireEvent','contentChange'],['fireEvent','blur'],['sync']]) {
                    if (typeof u[call[0]] !== 'function') continue;
                    try { u[call[0]].apply(u,call.slice(1)); }
                    catch (_) { if (call[0] === 'sync' && !binding.mirrors.length) return 'fillsync'; }
                    if (!current(i+1,i)) return 'fillchanged';
                }
            }
            for (var m of binding.mirrors) {
                m.el.value = value;
                for (var type of ['input','change','blur']) {
                    signal(m.el,type);
                    if (!current(i+1)) return 'fillchanged';
                }
            }
        }
        for (var name of ['process_2','process_4','answerContentChange','changeAnswered']) {
            if (typeof win[name] !== 'function') continue;
            var targets = name.indexOf('process_') === 0 ? bindings.map(b => b.holder) : [null];
            for (var el of targets) {
                if (!current(nodes.length)) return 'fillchanged';
                try { if (el) win[name](el); else win[name](); } catch (_) {}
            }
        }
        return current(nodes.length) ? 'sent' : 'fillchanged';
    }
    return {editorFrames, numberedBlanks, sameBlanks, editableBlank, blankText, fillNumbered};
})
