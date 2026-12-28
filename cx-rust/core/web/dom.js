// The passive probe and active reader share the same DOM vocabulary.
(function createDom() {
    'use strict';
    const containers = '.singleQuesId,.questionWrap,div.answer-item,form.answer-box > .answer-item,form#submitTest ul.answerList,.pad30';
    const options = 'ul.answerList li,.singleChoice,.mulChoice,.multipleChoice,.singleoption,.judgeoption,.trueOrFalse,.Answer,label.option-item';
    const modalSelector = 'dialog[open],[aria-modal="true"],[role="dialog"],.answerCardOverlay,.answerCardMask,.answer-card-modal';
    const editors = '.editorBlank,.ananas-editor-answer,[id^="ananas-editor-answer"],.editorItem,.jdt,.ueditor-container,.edui-editor';
    function visible(el) {
        if (!el || !el.isConnected || el.closest('[hidden],[inert],[aria-hidden="true"]')) return false;
        var w = el.ownerDocument.defaultView;
        if (!w || !el.getClientRects().length) return false;
        for (var p = el; p; p = p.parentElement) {
            var s = w.getComputedStyle(p);
            if (s.display === 'none' || s.visibility !== 'visible' || s.opacity === '0') return false;
        }
        return true;
    }
    // An unwrapped quiz has a dedicated heading. Generic answer-item rows
    // inside other controls are not standalone questions.
    function questionRoots(doc) {
        const items = new Set();
        for (const el of doc.querySelectorAll(containers)) {
            if (!visible(el)) continue;
            if (el.matches('.answer-item') && !el.matches('form.answer-box > .answer-item,.singleQuesId,.questionWrap') &&
                (!visible(el.querySelector('.answer-title')) || el.closest(options))) continue;
            if (el.matches('ul.answerList,.pad30') &&
                el.parentElement?.closest('.singleQuesId,.questionWrap,.answer-item')) continue;
            if (el.matches('.pad30') && !el.querySelector(options+','+inputSelector+',[id^="ananas-editor-answer"] iframe')) continue;
            items.add(el);
        }
        for (const child of items) {
            for (let p=child.parentElement; p; p=p.parentElement) items.delete(p);
        }
        return items;
    }
    // Active lookups only. Keys are scoped to this question, never to the whole document.
    function questionInfo(root) {
        const scope=root.closest('.singleQuesId,.questionWrap') ||
            (root.matches('ul.answerList') && root.closest('form#submitTest')) || root;
        const id=scope.querySelector('input[name=questionId]')?.value || '';
        const qid=scope.getAttribute('data') || scope.getAttribute('data-questionid') || id;
        const field=key=>scope.querySelector('input[type=hidden][name="'+key+qid+'"]')?.value || '';
        const valid=/^[a-zA-Z0-9_-]{1,96}$/.test(qid);
        return {scope, id, qid, typeName:valid?field('typeName'):'', code:valid?field('type'):'', valid};
    }
    const editable = '[contenteditable="true" i],[contenteditable=""]';
    const inputSelector = 'textarea,input[type="text"],input:not([type]),'+editable;
    const writable = el => el?.isConnected && !el.disabled && !el.readOnly &&
        !el.closest('[aria-disabled=true],[aria-readonly=true],[disabled],[hidden],[inert],[contenteditable=false],.disabled');
    // A passive lookup shared by probing, reading, and rechecking identity.
    // Do not inspect field values here or silently drop a locked blank.
    function answerField(el) {
        if (!el.matches(inputSelector) || !visible(el) || el.closest(options+',label[for]')) return false;
        if (/(memo|notes?|remark|comment|search|password|username)/i.test((el.name||'')+' '+el.id)) return false;
        const named = /^(answer|answers|blank|my-content|content|fill)(?:$|\d|[-_\[])/i;
        return named.test(el.name||'') || named.test(el.id) || el.matches('[data-fill]') ||
            !!el.closest(editors+',.completionList,.quiz-input,.fillBlank,.blank');
    }
    function controls(root) {
        return Array.from(root.querySelectorAll(inputSelector)).filter(answerField);
    }
    return {containers, options, modalSelector, editors, visible, questionRoots, questionInfo,
        editable, controls, writable, answerField};
})
