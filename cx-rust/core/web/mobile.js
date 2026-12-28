// The editor and iframe paths share one synchronization of the paired textarea.
(function writePair(editor, value, html, slot, emit) {
    'use strict';
    function refresh(u) {
        if (!u) return false;
        try {
            if (u.clearPlaceHolder) u.clearPlaceHolder('请输入答案');
            const body = u.editor || u.body;
            if (u.setContent) u.setContent(html);
            else if (body) body.innerHTML = html;
            else return false;
            if (u.adjustHeight) u.adjustHeight();
            if (body) {
                try { body.focus(); } catch (_) {}
                for (const type of ['input','change','keyup','blur']) emit(body,type);
            }
            if (u.fireContentChange) u.fireContentChange();
            if (u.fireEvent) {
                try { u.fireEvent('contentChange'); } catch (_) {}
                try { u.fireEvent('blur'); } catch (_) {}
            }
            if (u.sync) u.sync();
            return true;
        } catch (_) { return false; }
    }
    if (!refresh(editor)) {
        const body = slot('frame')?.contentDocument?.body;
        if (!body) return false;
        body.innerHTML = html;
        emit(body,'input');
        emit(body,'blur');
    }
    const field = slot('field');
    if (!field) return false;
    field.value = value;
    for (const type of ['input','change','blur']) emit(field,type);
    return true;
})
