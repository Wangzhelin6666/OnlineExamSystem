/* 考试倒计时：以服务端下发的时间戳为基准，切后台或休眠后自动校正，超时自动交卷 */
(function (global) {
    'use strict';

    function startTimer(totalSeconds, onTimeout, deadlineMs) {
        const el = document.getElementById('timer');
        const endAt = deadlineMs != null ? Number(deadlineMs) : Date.now() + Math.max(0, Number(totalSeconds) || 0) * 1000;
        let timerId = null;
        let fired = false;
        let remain = Math.max(0, Math.ceil((endAt - Date.now()) / 1000));

        function render() {
            remain = Math.max(0, Math.ceil((endAt - Date.now()) / 1000));
            const h = Math.floor(remain / 3600);
            const m = Math.floor((remain % 3600) / 60);
            const s = remain % 60;
            const pad = function (n) { return String(n).padStart(2, '0'); };
            const text = (h > 0 ? pad(h) + ':' : '') + pad(m) + ':' + pad(s);
            if (el) {
                el.textContent = text;
                const warnTarget = el.closest('.countdown-banner') || el;
                if (remain <= 300) warnTarget.classList.add('warning');
            }
        }

        render();
        timerId = setInterval(function () {
            render();
            if (remain <= 0) {
                clearInterval(timerId);
                if (!fired) {
                    fired = true;
                    if (typeof onTimeout === 'function') onTimeout();
                }
            }
        }, 1000);

        return {
            stop: function () { clearInterval(timerId); },
            getRemain: function () { return Math.max(0, Math.ceil((endAt - Date.now()) / 1000)); }
        };
    }

    global.startTimer = startTimer;
})(window);
