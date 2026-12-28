/* ============================================================
   学生端实时屏幕共享（v3.6）
   - 浏览器不允许静默采集屏幕，须考生点击授权 getDisplayMedia()
   - 授权后画面以实时方式传输：WebRTC 实时流优先，内存最新帧自动降级
   - 共享过程不写抓拍表、不落磁盘；抓拍留痕完全由老师端在实时画面中自行截取
   - 兼容：标准/前缀 getDisplayMedia、约束逐级降级、HTTPS 一键切换、
     摄像头与页面快照兜底（均需考生确认）
   ============================================================ */
(function (global) {
    'use strict';

    let examId = 0, deviceId = '', ctx = '';
    let config = {}, policy = {}, state = {};
    let stream = null, videoEl = null, canvas = null;
    let pollTimer = null, pushTimer = null, rtcPollTimer = null;
    let lastSignalId = 0, stopped = false, sharing = false, pushing = false;
    let consentActive = false, consentUntil = 0;
    let mode = 'SCREEN'; // SCREEN / CAMERA / SNAPSHOT
    let captureCount = 0;
    let pc = null, rtcConnected = false, rtcLastId = 0, teacherId = 0, pendingCandidates = [];

    const MODE_LABEL = { SCREEN: '屏幕共享', CAMERA: '摄像头', SNAPSHOT: '页面快照' };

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

    function getJson(url) {
        return fetch(url, { credentials: 'same-origin' }).then(function (r) {
            if (r.status === 401) { location.href = ctx + '/login.html'; throw new Error('登录已过期'); }
            return r.json();
        }).then(function (res) {
            if (!res.ok) throw new Error(res.msg || '同步监考数据失败');
            return res.data;
        });
    }

    function getSignal() {
        const key = signalKey();
        let seen = 0;
        try { seen = Number(localStorage.getItem(key) || 0); } catch (e) {}
        const afterId = Math.max(seen, lastSignalId);
        return getJson(ctx + '/api/student/monitorCapture?action=signal&examId=' + examId + '&afterId=' + afterId);
    }

    function signalKey() { return 'exam_proctor_last_signal_' + examId + '_' + (global.getProfile() || {}).id; }

    /** 考务共享授权流程中（含页面弹窗与浏览器系统选择框），不计入防作弊失焦违规 */
    function isConsentActive() { return consentActive || Date.now() < consentUntil; }
    function isActive() { return sharing || isConsentActive(); }
    function endConsent() { consentActive = false; consentUntil = Date.now() + 2000; }

    /** 检测当前浏览器/访问环境的媒体采集能力 */
    function capabilities() {
        const md = navigator.mediaDevices || {};
        const host = (location.hostname || '').toLowerCase();
        const localHost = host === 'localhost' || host === '127.0.0.1' || host === '[::1]';
        const secure = Boolean(global.isSecureContext || location.protocol === 'https:' || localHost);
        const displayFn = md.getDisplayMedia || md.webkitGetDisplayMedia || md.mozGetDisplayMedia || null;
        const cameraFn = md.getUserMedia || md.webkitGetUserMedia || md.mozGetUserMedia || null;
        const ua = navigator.userAgent || '';
        let browser = '未知浏览器';
        if (/Edg\//.test(ua)) browser = 'Microsoft Edge';
        else if (/Chrome\//.test(ua) && !/Chrome\/[0-6]\d\./.test(ua)) browser = 'Chrome';
        else if (/Firefox\//.test(ua)) browser = 'Firefox';
        else if (/Safari\//.test(ua) && !/Chrome\//.test(ua)) browser = 'Safari';
        else if (/QQBrowser/.test(ua)) browser = 'QQ 浏览器';
        else if (/360SE|360EE|QIHU/.test(ua)) browser = '360 浏览器';
        else if (/MicroMessenger/.test(ua)) browser = '微信内置浏览器';
        let reason = '';
        if (!secure) reason = '当前通过普通 HTTP 局域网地址访问，浏览器只允许在 HTTPS 或 localhost 下开启屏幕共享';
        else if (!displayFn) reason = browser + ' 未提供屏幕共享接口，建议切换 Chrome/Edge 极速模式，或改用摄像头/页面快照';
        return {
            secure: secure, localHost: localHost, displayFn: displayFn,
            cameraFn: cameraFn, browser: browser, reason: reason,
            supported: secure && Boolean(displayFn)
        };
    }

    /** 目标 HTTPS 地址（8443 已启用自签证书，含局域网 IP SAN） */
    function httpsUrl() {
        const u = new URL(location.href);
        u.protocol = 'https:';
        u.port = '8443';
        return u.toString();
    }

    function switchToHttps() {
        if (location.protocol === 'https:' && location.port === '8443') return;
        toast('正在切换到 HTTPS 地址…');
        location.href = httpsUrl();
    }

    /** 逐级降级获取屏幕流：先尝试低帧率约束，再退回最简 constraints */
    function getDisplayStream(cap) {
        const fn = cap.displayFn.bind(navigator.mediaDevices);
        const attempts = [
            { video: { frameRate: 5, width: { ideal: 1280 } }, audio: false },
            { video: true, audio: false }
        ];
        let idx = 0;
        function next() {
            if (idx >= attempts.length) {
                return Promise.reject(new Error('当前浏览器拒绝了屏幕共享请求，请更换 Chrome/Edge 或使用下方替代方式'));
            }
            return Promise.resolve().then(function () { return fn(attempts[idx++]); })
                .catch(function (err) {
                    const name = err && err.name || '';
                    if (name === 'NotAllowedError' || name === 'AbortError' || name === 'PermissionDeniedError') throw err;
                    console.warn('[ExamProctor] 屏幕约束不受支持，降级重试', name, err && err.message);
                    return next();
                });
        }
        return next();
    }

    function getCameraStream(cap) {
        const fn = cap.cameraFn.bind(navigator.mediaDevices);
        return fn({ video: { width: { ideal: 640 }, height: { ideal: 480 } }, audio: false })
            .catch(function (err) {
                if (err && err.name === 'OverconstrainedError') return fn({ video: true, audio: false });
                throw err;
            });
    }

    function rtcStatusText() {
        if (!sharing) return '未开启';
        if (rtcConnected) return '实时视频流中';
        return '实时画面传输中';
    }

    function renderBar() {
        let bar = document.getElementById('proctorBar');
        if (!bar) return;
        const cap = capabilities();
        const statusCls = sharing ? 'ok' : (state.status === 'DECLINED' ? 'warn' : '');
        const consent = policy.consentText || '实时屏幕共享仅用于老师端监考，需本人授权；抓拍由老师端按需自行截取。';
        const compatTip = (!sharing && !cap.supported)
            ? '<div style="font-size:11px;color:#b45309;margin-top:3px">浏览器不支持屏幕共享：' + esc(cap.reason) + '</div>' : '';
        bar.innerHTML = '<div class="exam-proctor-info">'
            + '<span class="proctor-dot ' + statusCls + '"></span>'
            + '<b>实时屏幕共享</b> · 状态：<b>' + esc(sharing ? rtcStatusText()
                : (state.status === 'DECLINED' ? '已拒绝授权'
                    : (state.status === 'STOPPED' ? '已停止共享' : '未开启'))) + '</b>'
            + ' · 老师端抓拍 ' + captureCount + ' 张'
            + '<div class="proctor-consent">' + esc(consent) + '</div>' + compatTip + '</div>'
            + '<div class="exam-proctor-actions">'
            + (sharing
                ? '<button type="button" class="btn btn-secondary btn-sm" onclick="ExamProctor.stopShare()">停止共享</button>'
                : '<button type="button" class="btn btn-primary btn-sm" onclick="ExamProctor.requestShare(0)">'
                    + (cap.supported ? '开启实时屏幕共享' : '浏览器兼容 / 替代采集') + '</button>')
            + ' <button type="button" class="btn btn-ghost btn-sm" onclick="ExamProctor.diagnose()">检测浏览器</button>'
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

    /** 页面快照：不采集真实屏幕，仅在考生确认后生成答题页文字摘要用于演示与留痕 */
    function drawSnapshotFrame() {
        const c = canvas || (canvas = document.createElement('canvas'));
        c.width = 720; c.height = 420;
        const g = c.getContext('2d');
        const txt = function (id) { const e = document.getElementById(id); return e ? e.textContent.trim() : ''; };
        const titleEl = document.querySelector('.exam-main-title');
        g.fillStyle = '#F7F9FC'; g.fillRect(0, 0, 720, 420);
        g.fillStyle = '#1E4FA8'; g.fillRect(0, 0, 720, 58);
        g.fillStyle = '#FFFFFF'; g.font = 'bold 21px "Microsoft YaHei", sans-serif';
        g.fillText('在线考试系统 · 页面快照（非真实屏幕画面）', 22, 37);
        g.fillStyle = '#B45309'; g.fillRect(22, 76, 676, 34);
        g.fillStyle = '#FFFFFF'; g.font = 'bold 14px "Microsoft YaHei", sans-serif';
        g.fillText('兼容模式：当前浏览器不支持屏幕共享，本图仅记录答题页状态，供答辩演示与人工复核', 34, 99);
        g.fillStyle = '#1A2230'; g.font = 'bold 18px "Microsoft YaHei", sans-serif';
        g.fillText('考试：' + (titleEl ? titleEl.textContent.trim() : ('考试 #' + examId)).slice(0, 34), 24, 150);
        g.font = '15px "Microsoft YaHei", sans-serif';
        g.fillStyle = '#334155';
        const lines = [
            '考生：' + ((global.getProfile() || {}).realName || (global.getProfile() || {}).username || '未登录'),
            '倒计时：' + (txt('timer') || '--:--:--'),
            '答题进度：' + (txt('qProgress') || '未获取'),
            '同步状态：' + (txt('saveStatus') || '未获取'),
            '采集时间：' + new Date().toLocaleString('zh-CN'),
            '采集来源：页面快照（SNAPSHOT） · 浏览器：' + capabilities().browser
        ];
        lines.forEach(function (line, i) { g.fillText(line, 24, 196 + i * 30); });
        g.strokeStyle = '#D6DCE5'; g.lineWidth = 1; g.strokeRect(12, 12, 696, 396);
        return c.toDataURL('image/jpeg', 0.55).split(',')[1];
    }

    /** 抽取一帧用于实时预览（base64 JPEG，仅内存，不入库） */
    function drawFrame() {
        if (mode === 'SNAPSHOT') return drawSnapshotFrame();
        if (!sharing || !stream || !videoEl || !canvas) return null;
        const vw = videoEl.videoWidth || 0, vh = videoEl.videoHeight || 0;
        if (vw <= 0 || vh <= 0) return null;
        const scale = Math.min(1, 720 / vw);
        canvas.width = Math.max(1, Math.round(vw * scale));
        canvas.height = Math.max(1, Math.round(vh * scale));
        canvas.getContext('2d').drawImage(videoEl, 0, 0, canvas.width, canvas.height);
        return canvas.toDataURL('image/jpeg', 0.5).split(',')[1];
    }

    function pushLiveFrame() {
        if (!sharing || stopped || pushing) return Promise.resolve(false);
        const imageData = drawFrame();
        if (!imageData) return Promise.resolve(false);
        pushing = true;
        return post('liveFrame', { imageData: imageData, source: mode })
            .then(function () { return true; })
            .catch(function (e) { console.warn('[ExamProctor] 实时帧推送失败', e.message); return false; })
            .finally(function () { pushing = false; });
    }

    function scheduleLivePush() {
        if (pushTimer) { clearTimeout(pushTimer); pushTimer = null; }
        if (!sharing || stopped) return;
        const sec = Math.max(1, Number(config.frameSec) || 1);
        const delay = (rtcConnected ? Math.max(3, sec * 3) : sec) * 1000;
        pushTimer = setTimeout(function () {
            pushLiveFrame().then(scheduleLivePush);
        }, delay);
    }

    function reportStatus(status, signalId, extra) {
        return post('shareStatus', Object.assign({
            status: status, signalId: signalId || 0,
            randomEnabled: 0, minSec: 45, maxSec: 150
        }, extra || {})).then(function (d) {
            if (d) state = d;
            renderBar();
        }).catch(function () {});
    }

    function ack(signalId, result) {
        if (!signalId) return Promise.resolve();
        return post('ack', { signalId: signalId, result: result || 'EXECUTED' }).catch(function () {});
    }

    // ---------------- WebRTC 实时流（学生端作为 Answer 方） ----------------

    function sendRtc(type, toUser, payload) {
        if (!toUser || !examId) return Promise.resolve();
        return post('rtc', { type: type, toUser: toUser, payload: payload || '' }).catch(function () {});
    }

    function closePeer() {
        if (pc) {
            try { pc.close(); } catch (e) {}
            pc = null;
        }
        rtcConnected = false;
        pendingCandidates = [];
        renderBar();
    }

    function handleRtcOffer(msg) {
        if (!stream || !sharing || stopped) return;
        const RTCPeer = global.RTCPeerConnection || global.webkitRTCPeerConnection;
        if (!RTCPeer) return;
        closePeer();
        teacherId = msg.fromUser || teacherId;
        // 局域网/热点直连使用 host candidate，不依赖外部 STUN，避免内网超时
        pc = new RTCPeer({ iceServers: [] });
        stream.getTracks().forEach(function (track) { pc.addTrack(track, stream); });
        pc.onicecandidate = function (e) {
            if (e.candidate) sendRtc('ICE', teacherId, JSON.stringify(e.candidate));
        };
        pc.onconnectionstatechange = function () {
            rtcConnected = pc && (pc.connectionState === 'connected' || pc.connectionState === 'completed');
            renderBar();
            if (pc && (pc.connectionState === 'failed' || pc.connectionState === 'closed')) {
                scheduleLivePush(); // 自动退回内存实时帧通道
            }
        };
        const payload = String(msg.payload || '');
        let sdp = payload;
        try { const obj = JSON.parse(payload); if (obj && obj.sdp) sdp = obj.sdp; } catch (e) {}
        pc.setRemoteDescription({ type: 'offer', sdp: sdp })
            .then(function () {
                pendingCandidates.forEach(function (c) { pc.addIceCandidate(c).catch(function () {}); });
                pendingCandidates = [];
                return pc.createAnswer();
            })
            .then(function (answer) { return pc.setLocalDescription(answer).then(function () { return answer; }); })
            .then(function (answer) { return sendRtc('ANSWER', teacherId, JSON.stringify({ sdp: answer.sdp })); })
            .catch(function (e) { console.warn('[ExamProctor] WebRTC 应答失败，使用实时帧通道', e.message); closePeer(); });
    }

    function pollRtc() {
        if (!sharing || stopped || !Number(config.liveMode)) return;
        getJson(ctx + '/api/student/monitorCapture?action=rtcPull&examId=' + examId + '&afterId=' + rtcLastId)
            .then(function (d) {
                const msgs = (d && d.messages) || [];
                msgs.forEach(function (m) {
                    rtcLastId = Math.max(rtcLastId, Number(m.id) || 0);
                    if (m.type === 'OFFER') handleRtcOffer(m);
                    else if (m.type === 'ICE') {
                        let cand = null;
                        try { cand = JSON.parse(m.payload); } catch (e) {}
                        if (cand) {
                            if (pc && pc.remoteDescription) pc.addIceCandidate(cand).catch(function () {});
                            else pendingCandidates.push(cand);
                        }
                    } else if (m.type === 'BYE') closePeer();
                });
            }).catch(function () {});
    }

    function startLive() {
        if (rtcPollTimer) { clearInterval(rtcPollTimer); rtcPollTimer = null; }
        if (Number(config.liveMode) !== 0 && (global.RTCPeerConnection || global.webkitRTCPeerConnection)) {
            rtcPollTimer = setInterval(pollRtc, 1000);
            pollRtc();
        }
        pushLiveFrame().then(scheduleLivePush);
    }

    function beginStream(streamObj, signalId, source) {
        mode = source || 'SCREEN';
        stream = streamObj || null;
        if (stream) {
            videoEl = document.createElement('video');
            videoEl.autoplay = true; videoEl.muted = true; videoEl.playsInline = true;
            videoEl.style.display = 'none';
            videoEl.srcObject = stream;
            document.body.appendChild(videoEl);
            canvas = document.createElement('canvas');
            const track = stream.getVideoTracks()[0];
            if (track) {
                track.addEventListener('ended', function () {
                    stopShare();
                    toast((MODE_LABEL[mode] || '画面') + '已结束，实时共享停止', 'error');
                });
            }
        } else {
            videoEl = null;
            canvas = canvas || document.createElement('canvas');
        }
        sharing = true;
        rtcLastId = 0; teacherId = 0;
        state.status = 'SHARING';
        if (videoEl) videoEl.play().catch(function () {});
        reportStatus('SHARING', signalId);
        startLive();
        renderBar();
        toast(mode === 'SNAPSHOT'
            ? '已启用页面快照兼容模式（不采集真实屏幕，仅记录答题页状态）'
            : (MODE_LABEL[mode] + '已开启实时共享，老师端可实时查看并自行抓拍留痕'));
    }

    /** 不支持屏幕共享时的兼容弹窗：HTTPS 一键切换 + 摄像头 + 页面快照 */
    function showCompatModal(signalId) {
        const cap = capabilities();
        consentActive = true;
        const needHttps = !cap.secure;
        const httpsBtn = needHttps
            ? '<button type="button" class="btn btn-primary" id="proctorHttpsBtn">切换到 HTTPS 并开启屏幕共享</button>' : '';
        const cameraBtn = cap.cameraFn
            ? '<button type="button" class="btn btn-secondary" id="proctorCameraBtn">改用摄像头实时共享</button>' : '';
        const tip = !cap.secure
            ? '浏览器要求屏幕共享必须在 HTTPS 或 localhost 下使用。点击「切换到 HTTPS」即可使用完整功能（首次访问请点「高级 → 继续前往」）。'
            : '当前浏览器（' + cap.browser + '）未提供屏幕共享接口。建议改用 Chrome / Edge 极速模式；也可先用下方替代方式完成演示。';
        showModal('<div class="modal-header"><h3>浏览器兼容模式</h3>'
            + '<button class="modal-close" onclick="hideModal()">&times;</button></div>'
            + '<div class="modal-body"><p style="font-size:14px;color:#334155;line-height:1.8">'
            + esc(tip) + '</p>'
            + '<div style="background:#f8fafc;border:1px solid #e2e8f0;border-radius:8px;padding:12px;font-size:13px;color:#475569;line-height:1.8">'
            + '可选实时共享方式：<br>'
            + '① <b>屏幕共享</b>：需 Chrome / Edge / Firefox / Safari 新版本 + HTTPS<br>'
            + '② <b>摄像头实时共享</b>：需授权摄像头，画面来源标记为 CAMERA<br>'
            + '③ <b>页面快照</b>：不采集真实屏幕，仅记录考试名称、倒计时、答题进度等文字状态，画面明确标注「非真实屏幕」<br>'
            + '所有方式均需本人确认；共享画面仅供老师端实时预览，抓拍由老师端自行截取并留痕。</div></div>'
            + '<div class="modal-footer">'
            + '<button type="button" class="btn btn-ghost" id="proctorCompatCancel">取消</button>'
            + cameraBtn + httpsBtn
            + '<button type="button" class="btn btn-primary" id="proctorSnapshotBtn">使用页面快照演示</button>'
            + '</div>');
        const done = function () { hideModal(); endConsent(); };
        const closeBtn = document.querySelector('#globalModal .modal-close');
        if (closeBtn) closeBtn.onclick = done;
        document.getElementById('proctorCompatCancel').onclick = function () {
            done(); reportStatus('DECLINED', signalId); ack(signalId, 'UNSUPPORTED');
        };
        if (httpsBtn) document.getElementById('proctorHttpsBtn').onclick = function () { done(); switchToHttps(); };
        if (cameraBtn) document.getElementById('proctorCameraBtn').onclick = function () { done(); requestCamera(signalId); };
        document.getElementById('proctorSnapshotBtn').onclick = function () { done(); requestSnapshot(signalId); };
    }

    function requestShare(signalId) {
        signalId = Number(signalId) || 0;
        if (sharing) { ack(signalId, 'EXECUTED'); return Promise.resolve(true); }
        const cap = capabilities();
        if (!cap.supported) {
            showCompatModal(signalId);
            return Promise.resolve(false);
        }
        const consent = (policy && policy.consentText)
            || '本人知悉并同意：考试期间经本人授权的屏幕共享画面仅用于老师端实时监考，老师端可按需自行抓拍留痕。';
        consentActive = true;
        return new Promise(function (resolve) {
            showModal('<div class="modal-header"><h3>考务实时屏幕共享授权</h3>'
                + '<button class="modal-close" onclick="hideModal()">&times;</button></div>'
                + '<div class="modal-body"><p style="font-size:14px;color:#334155;line-height:1.7">'
                + esc(consent) + '</p><p style="font-size:13px;color:#64748b">点击「同意授权」后，浏览器将弹出共享内容选择框；'
                + '选择当前考试窗口即可。您可随时在浏览器地址栏或本页停止共享。共享过程不会自动抓拍，仅老师端按需截取留痕。</p>'
                + '<p style="font-size:12px;color:#1e4fa8;background:#eef4fc;border-radius:6px;padding:8px 10px;margin-top:10px">'
                + '这是正常考务流程：授权弹窗与浏览器选择框引起的页面失焦不计入违规或作弊记录，拒绝授权也不作违规认定。</p></div>'
                + '<div class="modal-footer">'
                + '<button type="button" class="btn btn-secondary" id="proctorDeclineBtn">拒绝</button>'
                + '<button type="button" class="btn btn-primary" id="proctorAcceptBtn">同意授权</button>'
                + '</div>');
            const closeBtn = document.querySelector('#globalModal .modal-close');
            if (closeBtn) closeBtn.onclick = function () { hideModal(); endConsent(); resolve(false); };
            const done = function (v) { hideModal(); resolve(v); };
            document.getElementById('proctorDeclineBtn').onclick = function () {
                done(false);
                endConsent();
                reportStatus('DECLINED', signalId);
                ack(signalId, 'DECLINED');
            };
            document.getElementById('proctorAcceptBtn').onclick = function () {
                done(true);
                getDisplayStream(cap).then(function (s) {
                    endConsent();
                    beginStream(s, signalId, 'SCREEN');
                    ack(signalId, 'EXECUTED');
                }).catch(function (err) {
                    endConsent();
                    console.warn('[ExamProctor] 屏幕共享未开启', err && err.name, err && err.message);
                    reportStatus('DECLINED', signalId);
                    ack(signalId, 'UNSUPPORTED');
                    toast('未获得屏幕共享授权，可点击「浏览器兼容 / 替代采集」选择其他方式', 'error');
                });
            };
        });
    }

    function requestCamera(signalId) {
        signalId = Number(signalId) || 0;
        const cap = capabilities();
        if (!cap.cameraFn) { toast('当前浏览器不支持摄像头采集', 'error'); return Promise.resolve(false); }
        if (!cap.secure) { toast('摄像头同样需要 HTTPS 或 localhost 环境', 'error'); switchToHttps(); return Promise.resolve(false); }
        consentActive = true;
        return getCameraStream(cap).then(function (s) {
            endConsent();
            beginStream(s, signalId, 'CAMERA');
            ack(signalId, 'EXECUTED');
            return true;
        }).catch(function (err) {
            endConsent();
            toast('摄像头授权失败：' + (err && err.message || '未知错误'), 'error');
            reportStatus('DECLINED', signalId);
            ack(signalId, 'UNSUPPORTED');
            return false;
        });
    }

    function requestSnapshot(signalId) {
        signalId = Number(signalId) || 0;
        endConsent();
        beginStream(null, signalId, 'SNAPSHOT');
        ack(signalId, 'EXECUTED');
        return Promise.resolve(true);
    }

    function diagnose() {
        const cap = capabilities();
        showModal('<div class="modal-header"><h3>浏览器采集能力检测</h3>'
            + '<button class="modal-close" onclick="hideModal()">&times;</button></div>'
            + '<div class="modal-body" style="font-size:13px;color:#334155;line-height:2">'
            + '浏览器：<b>' + esc(cap.browser) + '</b><br>'
            + '访问协议：<b>' + esc(location.protocol) + '//' + esc(location.host) + '</b><br>'
            + '安全上下文（HTTPS/localhost）：<b>' + (cap.secure ? '支持' : '不支持') + '</b><br>'
            + '屏幕共享接口（getDisplayMedia）：<b>' + (cap.displayFn ? '支持' : '不支持') + '</b><br>'
            + '实时流接口（RTCPeerConnection）：<b>' + ((global.RTCPeerConnection || global.webkitRTCPeerConnection) ? '支持' : '不支持') + '</b><br>'
            + '摄像头接口（getUserMedia）：<b>' + (cap.cameraFn ? '支持' : '不支持') + '</b><br>'
            + (cap.reason ? '<div style="color:#b45309;margin-top:8px">' + esc(cap.reason) + '</div>' : '')
            + '</div><div class="modal-footer">'
            + (!cap.secure ? '<button type="button" class="btn btn-primary" id="proctorDiagHttps">切换到 HTTPS</button>' : '')
            + '<button type="button" class="btn btn-secondary" onclick="hideModal()">关闭</button></div>');
        if (!cap.secure) document.getElementById('proctorDiagHttps').onclick = function () { hideModal(); switchToHttps(); };
    }

    function stopShare(quiet) {
        if (teacherId) sendRtc('BYE', teacherId, '{}');
        closePeer();
        if (pushTimer) { clearTimeout(pushTimer); pushTimer = null; }
        if (rtcPollTimer) { clearInterval(rtcPollTimer); rtcPollTimer = null; }
        if (stream) {
            stream.getTracks().forEach(function (t) { try { t.stop(); } catch (e) {} });
            stream = null;
        }
        if (videoEl && videoEl.parentNode) videoEl.parentNode.removeChild(videoEl);
        videoEl = null; canvas = null; sharing = false; mode = 'SCREEN';
        if (quiet !== true) reportStatus('STOPPED', 0);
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
        if (cmd === 'REQUEST_SHARE') {
            requestShare(sig.id);
        } else if (cmd === 'STOP_SHARE') {
            stopShare();
            ack(sig.id, 'EXECUTED');
            toast('考务已通知停止实时屏幕共享');
        } else if (cmd === 'FORCE_SUBMIT') {
            ack(sig.id, 'EXECUTED');
            stopShare(true);
            if (typeof global.onForceSubmit === 'function') {
                global.onForceSubmit('老师已强制交卷，答题已锁定，试卷已按当前作答自动提交');
            }
        } else if (cmd === 'CAPTURE_NOW' || cmd === 'START_RANDOM' || cmd === 'STOP_RANDOM') {
            // v3.2 起抓拍在老师端实时画面中自行截取，不再向学生端下发抓拍指令
            ack(sig.id, 'EXECUTED');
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
            ensureBar();
            renderBar();
            if (sharing && !rtcPollTimer && Number(config.liveMode) !== 0) startLive();
            handleSignal(d.signal);
        }).catch(function () {});
    }

    function init(options) {
        examId = Number(options.examId) || 0;
        deviceId = options.deviceId || '';
        ctx = options.ctx || '';
        stopped = false;
        // 以进入考试时的指令基线为准，不重放进入之前产生的历史指令（含历史强制交卷）
        const baseline = Number(options.signalBaseline || 0);
        if (baseline > 0) {
            const key = signalKey();
            let seen = 0;
            try { seen = Number(localStorage.getItem(key) || 0); } catch (e) {}
            if (baseline > seen) { try { localStorage.setItem(key, String(baseline)); } catch (e) {} }
            lastSignalId = Math.max(baseline, seen);
        }
        ensureBar();
        renderBar();
        poll();
        pollTimer = setInterval(poll, 5000);
    }

    function stop() {
        stopped = true;
        stopShare(true);
        if (pollTimer) { clearInterval(pollTimer); pollTimer = null; }
    }

    global.ExamProctor = {
        init: init, stop: stop, requestShare: requestShare, stopShare: stopShare,
        requestCamera: requestCamera, requestSnapshot: requestSnapshot,
        switchToHttps: switchToHttps, diagnose: diagnose, capabilities: capabilities,
        isConsentActive: isConsentActive, isActive: isActive
    };
})(window);
