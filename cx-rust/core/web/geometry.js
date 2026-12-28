// Hit testing and scrollability, with no reads of answer content.
(function createGeometry(dom) {
    'use strict';
    const {visible} = dom;
    function inView(el) {
        var w = el.ownerDocument.defaultView, r = el.getBoundingClientRect();
        return r.width > 0 && r.height > 0 && r.bottom > 0 && r.right > 0 &&
            r.top < w.innerHeight && r.left < w.innerWidth;
    }
    function center(el) {
        const w = el.ownerDocument.defaultView, r = el.getBoundingClientRect();
        return [(Math.max(0,r.left)+Math.min(r.right,w.innerWidth))/2,
                (Math.max(0,r.top)+Math.min(r.bottom,w.innerHeight))/2];
    }
    function disabled(el) {
        return el.matches(':disabled') || el.closest('[aria-disabled="true"],fieldset[disabled],.disabled');
    }
    // A long single question can extend past the viewport. This exception
    // applies only to the original text targets, never to choices or buttons.
    function verticallyOutside(el) {
        var doc = el.ownerDocument, w = doc.defaultView, r = el.getBoundingClientRect();
        if (doc !== document || !(r.width > 0 && r.height > 0) ||
            r.left >= w.innerWidth || r.right <= 0 || (r.bottom > 1 && r.top < w.innerHeight-1)) return false;
        for (var p = el; p && p !== doc.body; p = p.parentElement) {
            var style = w.getComputedStyle(p), clip = p.getBoundingClientRect();
            if (style.position === 'fixed' ||
                (/^(hidden|clip)$/.test(style.overflowY) &&
                 (clip.bottom <= r.top || clip.top >= r.bottom))) return false;
        }
        return true;
    }
    // On mobile the question scrolls inside a reader whose outer wrapper
    // clips overflow. The wrapper clips the reader, not its whole document.
    // Check the visible part of the reader without scrolling or clicking.
    // null means there is no nested scroller, so use the document rules.
    function scrollPaneHit(frame, x) {
        var r = frame.getBoundingClientRect(), top = r.top, bottom = r.bottom;
        var pane, low = 0, high = window.innerHeight;
        for (var p = frame.parentElement; p && p !== document.body; p = p.parentElement) {
            var style = window.getComputedStyle(p);
            if (!pane && /^(auto|scroll)$/.test(style.overflowY) && p.scrollHeight > p.clientHeight) pane = p;
            if (!pane && style.position === 'fixed') return false;
            if (style.overflowY === 'visible') continue;
            var box = p.getBoundingClientRect(), start = box.top + p.clientTop, end = start + p.clientHeight;
            if (x < box.left || x >= box.right || start >= end) return false;
            if (pane) {
                low = Math.max(low,start);
                high = Math.min(high,end);
            } else {
                top = Math.max(top,start);
                bottom = Math.min(bottom,end);
            }
        }
        if (!pane) return null;
        if (bottom <= top || high <= low || bottom + pane.scrollTop <= low ||
            top - (pane.scrollHeight - pane.clientHeight - pane.scrollTop) >= high) return false;
        if (bottom > low && top < high) {
            var y = (Math.max(top,low) + Math.min(bottom,high)) / 2;
            return document.elementFromPoint(x,y) === frame;
        }
        return pane.contains(document.elementFromPoint(x,(low+high)/2));
    }
    function available(el, active) {
        if (!visible(el) || disabled(el)) return false;
        // Fractional CSS coordinates can expose less than a single hit-test
        // pixel. Only a previously bound, vertically scrollable text target
        // may take the off-screen path. Options still require a real hit.
        const boundText = active?.textTargets?.has(el);
        if (boundText && verticallyOutside(el)) return true;
        if (!inView(el)) return false;
        var doc = el.ownerDocument, [x, y] = center(el);
        var hit = doc.elementFromPoint(x,y);
        if (!hit || !el.contains(hit)) return false;
        // A parent sheet can cover an otherwise reachable frame document.
        while (doc !== document) {
            var frame = doc.defaultView.frameElement;
            if (!visible(frame) || disabled(frame) || frame.contentDocument !== doc) return false;
            var r = frame.getBoundingClientRect();
            if (!(r.width > 0 && r.height > 0)) return false;
            x = r.left + (x + frame.clientLeft) * r.width / frame.offsetWidth;
            y = r.top + (y + frame.clientTop) * r.height / frame.offsetHeight;
            doc = frame.ownerDocument;
            if (boundText && doc === document) {
                var height = doc.defaultView.innerHeight;
                if (x < 0 || x >= doc.defaultView.innerWidth) return false;
                if (active.blanks && (y < 0 || y >= height || doc.elementFromPoint(x,y) !== frame)) {
                    var reachable = scrollPaneHit(frame,x);
                    if (reachable !== null) return reachable;
                }
                if (r.bottom <= 1 || r.top >= height-1) return verticallyOutside(frame);
                if (y < 0 || y >= height) y = (Math.max(r.top,0) + Math.min(r.bottom,height)) / 2;
            }
            if (doc.elementFromPoint(x,y) !== frame) return false;
        }
        return true;
    }
    return {inView, center, disabled, available};
})
