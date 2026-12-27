/* ============================================================
   学生端监考画面采集：屏幕共享（考生主动授权）与不定时截图抓拍
   - 浏览器不允许静默采集屏幕，须考生点击授权 getDisplayMedia()
   - 服务端通过指令表下发请求/抓拍/随机策略，考生端轮询并 ACK
   - 画面压缩为 JPEG 低帧率上报，随机间隔由服务端参数决定
   ============================================================ */
(function (global) {
    'use strict';

    let examId = 0, deviceId = '', ctx = '';
    let config = {}, policy = {}, state = {};
    let stream = null, videoEl = null, canvas = null;
    let pollTimer = null, frameTimer = null, randomTimer = null;
    let lastSignalId = 0, stopped = false, sharing = false, busy = false;
    let randomPolicy = { enabled: false, minSec: 45, maxSec: 150 };
    let captureCount = 0;

    function post(action, extra) {
        const body = new URLSearchParams();
        body.append('action', action);
        body.append('examId', examId);
        body.append('deviceId', deviceId);
        Object.keys(extra || {}).forEach(function (k) {
            if (extra[k] !== null && extra[k] !== undefined) body.append(k, extra[k]);
        });
        return fetch(ctx + '/api/student/monitorCapture', {
            method: 'POST', credentials: 'same-origin',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' },
            body: body.toString()
        }).then(function (r) {
            if (r.status === 401) { location.href = ctx + '/login.html'; throw new Error('登录已过期'); }
            return r.json();
        }).then(function (res) {
            if (!res.ok) throw new Error(res.msg || '监考请求失败');
            return res.data;
        });
    }

    function getSignal() {
        return fetch(ctx + '/api/student/monitorCapture?action=signal&examId=' + examId,
            { credentials: 'same-origin' }).then(function (r) {
            if (!r.ok) throw new Error('同步监考指令失败');
            return r.json();
        }).then(function (res) {
            if (!res.ok) throw new Error(res.msg || '同步监考指令失败');
            return res.data;
        });
    }

    function signalKey() { return 'exam_proctor_last_signal_' + examId + '_' + (global.getProfile() || {}).id; }

    function renderBar() {
        let bar = document.getElementById('proctorBar');
        if (!bar) return;
        const statusText = sharing ? '屏幕共享中' : (state.status === 'DECLINED' ? '已拒绝授权'
            : (state.status === 'STOPPED' ? '已停止共享' : '未开启'));
        const statusCls = sharing ? 'ok' : (state.status === 'DECLINED' ? 'warn' : '');
        const rndText = randomPolicy.enabled ? ('不定时抓拍开启（每 '
            + randomPolicy.minSec + '~' + randomPolicy.maxSec + ' 秒）') : '不定时抓拍未开启';
        const consent = policy.consentText || '考试画面采集仅用于考务复核，需本人授权。';
        bar.innerHTML = '<div class="exam-proctor-info">'
            + '<span class="proctor-dot ' + statusCls + '"></span>'
            + '<b>考务画面采集</b> · 状态：<b>' + esc(statusText) + '</b> · ' + esc(rndText)
            + ' · 已留痕 ' + captureCount + ' 张'
            + '<div class="proctor-consent">' + esc(consent) + '</div></div>'
            + '<div class="exam-proctor-actions">'
            + (sharing
                ? '<button type="button" class="btn btn-secondary btn-sm" onclick="ExamProctor.stopShare()">停止共享</button>'
                : '<button type="button" class="btn btn-primary btn-sm" onclick="ExamProctor.requestShare(0)">开启屏幕共享</button>')
            + '</div>';
    }

    function ensureBar() {
        let bar = document.getElementById('proctorBar');
        if (bar) return bar;
        const host = document.getElementById('examFrozenBar');
        if (!host) return null;
        bar = document.createElement('div');
        bar.id = 'proctorBar';
        bar.className = 'exam-proctor-bar';
        host.parentNode.insertBefore(bar, host.nextSibling);
        return bar;
    }

    function drawFrame() {
        if (!sharing || !stream || !videoEl || !canvas) return null;
        const vw = videoEl.videoWidth || 0, vh = videoEl.videoHeight || 0;
        if (vw <= 0 || vh <= 0) return null;
        const scale = Math.min(1, 720 / vw);
        canvas.width = Math.max(1, Math.round(vw * scale));
        canvas.height = Math.max(1, Math.round(vh * scale));
        canvas.getContext('2d').drawImage(videoEl, 0, 0, canvas.width, canvas.height);
        return canvas.toDataURL('image/jpeg', 0.5).split(',')[1];
    }

    function captureFrame(trigger, signalId) {
        if (busy || !sharing) return Promise.resolve(false);
        const imageData = drawFrame();
        if (!imageData) return Promise.resolve(false);
        busy = true;
        return post('frame', {
            imageData: imageData, source: 'SCREEN', triggerType: trigger,
            signalId: signalId || 0, clientTs: Date.now()
        }).then(function (d) {
            captureCount++;
            renderBar();
            return true;
        }).catch(function (e) {
            console.warn('[ExamProctor] 抓拍上报失败', e.message);
            return false;
        }).finally(function () { busy = false; });
    }

    function scheduleRandom() {
        if (randomTimer) { clearTimeout(randomTimer); randomTimer = null; }
        if (!randomPolicy.enabled || !sharing || stopped) return;
        const min = Math.max(10, Number(randomPolicy.minSec) || 45);
        const max = Math.max(min, Number(randomPolicy.maxSec) || 150);
        const delay = (min + Math.random() * (max - min)) * 1000;
        randomTimer = setTimeout(function () {
            captureFrame('RANDOM', 0).then(scheduleRandom);
        }, delay);
    }

    function reportStatus(status, signalId, extra) {
        return post('shareStatus', Object.assign({
            status: status, signalId: signalId || 0,
            randomEnabled: randomPolicy.enabled ? 1 : 0,
            minSec: randomPolicy.minSec, maxSec: randomPolicy.maxSec
        }, extra || {})).then(function (d) {
            if (d) state = d;
            renderBar();
        }).catch(function () {});
    }

    function ack(signalId, result) {
        if (!signalId) return Promise.resolve();
        return post('ack', { signalId: signalId, result: result || 'EXECUTED' }).catch(function () {});
    }

    function beginStream(streamObj, signalId) {
        stream = streamObj;
        videoEl = document.createElement('video');
        videoEl.autoplay = true; videoEl.muted = true; videoEl.playsInline = true;
        videoEl.style.display = 'none';
        videoEl.srcObject = stream;
        document.body.appendChild(videoEl);
        canvas = document.createElement('canvas');
        sharing = true;
        state.status = 'SHARING';
        videoEl.play().catch(function () {});
        const track = stream.getVideoTracks()[0];
        if (track) {
            track.addEventListener('ended', function () {
                stopShare();
                toast('屏幕共享已结束，画面采集停止', 'error');
            });
        }
        const frameSec = Math.max(1, Number(config.frameSec) || 3);
        frameTimer = setInterval(function () { captureFrame('SHARE', 0); }, frameSec * 1000);
        reportStatus('SHARING', signalId);
        scheduleRandom();
        renderBar();
        toast('屏幕共享已开启，画面按低帧率加密留存');
        // 授权后立即上报首帧，让监控端马上可见
        setTimeout(function () { captureFrame(signalId ? 'TEACHER' : 'SHARE', signalId || 0); }, 600);
    }

    function requestShare(signalId) {
        signalId = Number(signalId) || 0;
        if (sharing) { ack(signalId, 'EXECUTED'); return Promise.resolve(true); }
        if (!navigator.mediaDevices || !navigator.mediaDevices.getDisplayMedia) {
            toast('当前浏览器不支持屏幕共享（需 Chrome/Edge 等现代浏览器且非受限内嵌环境）', 'error');
            reportStatus('DECLINED', signalId);
            ack(signalId, 'UNSUPPORTED');
            return Promise.resolve(false);
        }
        const consent = (policy && policy.consentText)
            || '本人知悉并同意：考试期间经本人授权的屏幕共享与不定时抓拍画面仅用于考务复核。';
        return new Promise(function (resolve) {
            showModal('<div class="modal-header"><h3>考务屏幕共享授权</h3>'
                + '<button class="modal-close" onclick="hideModal()">&times;</button></div>'
                + '<div class="modal-body"><p style="font-size:14px;color:#334155;line-height:1.7">'
                + esc(consent) + '</p><p style="font-size:13px;color:#64748b">点击「同意授权」后，浏览器将弹出共享内容选择框；'
                + '选择当前考试窗口即可。您可随时在浏览器地址栏或本页停止共享。</p></div>'
                + '<div class="modal-footer">'
                + '<button type="button" class="btn btn-secondary" id="proctorDeclineBtn">拒绝</button>'
                + '<button type="button" class="btn btn-primary" id="proctorAcceptBtn">同意授权</button>'
                + '</div>');
            const done = function (v) { hideModal(); resolve(v); };
            document.getElementById('proctorDeclineBtn').onclick = function () {
                done(false);
                reportStatus('DECLINED', signalId);
                ack(signalId, 'DECLINED');
            };
            document.getElementById('proctorAcceptBtn').onclick = function () {
                done(true);
                navigator.mediaDevices.getDisplayMedia({
                    video: { frameRate: 1, width: { ideal: 960 } }, audio: false
                }).then(function (s) {
                    beginStream(s, signalId);
                    ack(signalId, 'EXECUTED');
                }).catch(function () {
                    reportStatus('DECLINED', signalId);
                    ack(signalId, 'DECLINED');
                    toast('未获得屏幕共享授权，画面采集未开启', 'error');
                });
            };
        });
    }

    function stopShare() {
        if (frameTimer) { clearInterval(frameTimer); frameTimer = null; }
        if (randomTimer) { clearTimeout(randomTimer); randomTimer = null; }
        if (stream) {
            stream.getTracks().forEach(function (t) { try { t.stop(); } catch (e) {} });
            stream = null;
        }
        if (videoEl && videoEl.parentNode) videoEl.parentNode.removeChild(videoEl);
        videoEl = null; canvas = null; sharing = false;
        reportStatus('STOPPED', 0);
        renderBar();
    }

    function handleSignal(sig) {
        if (!sig || !sig.id) return;
        const key = signalKey();
        let seen = 0;
        try { seen = Number(localStorage.getItem(key) || 0); } catch (e) {}
        if (sig.id <= seen) return;
        try { localStorage.setItem(key, String(sig.id)); } catch (e) {}
        const cmd = sig.cmd;
        let params = {};
        try { params = JSON.parse(sig.params || '{}'); } catch (e) {}
        if (cmd === 'REQUEST_SHARE') {
            requestShare(sig.id);
        } else if (cmd === 'CAPTURE_NOW') {
            if (sharing) {
                captureFrame('TEACHER', sig.id).then(function (ok) {
                    ack(sig.id, ok ? 'EXECUTED' : 'DECLINED');
                });
            } else {
                toast('教师请求立即抓拍，请先授权屏幕共享', 'error');
                reportStatus('DECLINED', sig.id);
                ack(sig.id, 'DECLINED');
                requestShare(0);
            }
        } else if (cmd === 'START_RANDOM') {
            randomPolicy.enabled = true;
            randomPolicy.minSec = Number(params.minSec) || Number(config.minSec) || 45;
            randomPolicy.maxSec = Number(params.maxSec) || Number(config.maxSec) || 150;
            reportStatus('SHARING', sig.id);
            scheduleRandom();
            renderBar();
            toast('已开启不定时抓拍（每 ' + randomPolicy.minSec + '~' + randomPolicy.maxSec + ' 秒）');
            ack(sig.id, 'EXECUTED');
            if (!sharing) requestShare(0);
        } else if (cmd === 'STOP_RANDOM') {
            randomPolicy.enabled = false;
            if (randomTimer) { clearTimeout(randomTimer); randomTimer = null; }
            reportStatus(sharing ? 'SHARING' : 'STOPPED', sig.id);
            renderBar();
            toast('已停止不定时抓拍');
            ack(sig.id, 'EXECUTED');
        } else if (cmd === 'STOP_SHARE') {
            stopShare();
            ack(sig.id, 'EXECUTED');
            toast('考务已通知停止屏幕共享');
        }
    }

    function poll() {
        if (stopped) return Promise.resolve();
        return getSignal().then(function (d) {
            if (stopped) return;
            config = d.config || {};
            policy = d.policy || {};
            state = d.state || {};
            captureCount = Math.max(captureCount, Number(state.captureCount) || 0);
            if (state.randomEnabled === 1) {
                randomPolicy.enabled = true;
                randomPolicy.minSec = Number(state.randomMinSec) || 45;
                randomPolicy.maxSec = Number(state.randomMaxSec) || 150;
            }
            ensureBar();
            renderBar();
            handleSignal(d.signal);
        }).catch(function () {});
    }

    function init(options) {
        examId = Number(options.examId) || 0;
        deviceId = options.deviceId || '';
        ctx = options.ctx || '';
        stopped = false;
        ensureBar();
        renderBar();
        poll();
        pollTimer = setInterval(poll, 5000);
    }

    function stop() {
        stopped = true;
        if (pollTimer) { clearInterval(pollTimer); pollTimer = null; }
        if (frameTimer) { clearInterval(frameTimer); frameTimer = null; }
        if (randomTimer) { clearTimeout(randomTimer); randomTimer = null; }
        if (stream) {
            stream.getTracks().forEach(function (t) { try { t.stop(); } catch (e) {} });
            stream = null;
        }
        if (videoEl && videoEl.parentNode) videoEl.parentNode.removeChild(videoEl);
        videoEl = null; canvas = null; sharing = false;
    }

    global.ExamProctor = { init: init, stop: stop, requestShare: requestShare, stopShare: stopShare };
})(window);
