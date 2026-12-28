// Immediate mobile handlers. Slow event handling is covered separately by Android.
(function choiceMatrix(run, probe) {
    'use strict';
    const slots = [0, 1, 2, 3];
    const indices = mask => slots.filter(index => mask & (1 << index));
    const keys = mask => indices(mask).map(i => 'ABCD'[i]).join('');
    let count = 0;
    for (let from = 0; from <= 15; from++) {
        for (let to = 1; to <= 15; to++) {
            display({test: 'mobile_multi', kind: 'multiple', count: 0});
            const seq = String(++count);
            const execute = (phase, extra = {}) => run({phase, seq, ...extra});
            const check = (ok, detail) => {
                if (!ok) throw Error('matrix ' + from + ' -> ' + to + ' ' + detail);
            };
            const rows = Array.from(document.querySelectorAll('[data-row]'));
            const seen = [];
            rows.forEach((el, i) => {
                el.classList.toggle('cur', !!(from & (1 << i)));
                el.addEventListener('touchstart', () => seen.push(i));
            });
            document.querySelector('#bound').value = keys(from);
            check(probe(), 'probe');
            check(execute('start').page?.kind === 'multiple', 'read');
            const before = read();
            let signal = execute('apply', {action: {kind: 'multiple', indices: indices(to)}});
            if (from === to) {
                check(signal === 'same', signal);
            } else {
                check(signal === 'option_touch', signal);
                for (let i = 0; i < 12 && signal !== 'confirmed'; ++i) signal = execute('check');
                check(signal === 'confirmed' && execute('check') === 'confirmed', signal);
            }
            const after = read();
            check(after.hidden === keys(to) && after.chosen === keys(to), 'readback');
            check(after.submits === 0 && after.moves === 0 && after.clicks === before.clicks, 'side effects');
            check(seen.join() === indices(from ^ to).join(), 'only changed rows may receive touch');
            execute('drop');
        }
    }
    return count;
})
