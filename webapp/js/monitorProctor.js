/* ============================================================
   考试监控端：实时屏幕共享与老师端抓拍控制台（v3.6）
   - 学生授权后以实时流传输（WebRTC 实时视频优先，内存实时帧自动降级）
   - 共享过程不产生抓拍记录；老师端可随时全屏查看、自行抓拍留痕
   - 老师端可选开启定时抓拍：由老师端从实时画面自动截取，学生端不参与
   - 合规：不静默采集；指令与抓拍留痕写入审计，风险仅作人工复核输入
   ============================================================ */
(function (global) {
    'use strict';

    const role = Number(document.body.getAttribute('data-role') || 2);
    const isAdmin = role === 1;
    const CTX = global.CTX || '';
    const API = CTX + '/api/' + (isAdmin ? 'admin' : 'teacher') + '/monitorCapture';
    let examId = 0, overview = {}, selectedStudentId = 0, inited = false;

    let peer = null, rtcStudentId = 0, rtcActive = false, rtcLastId = 0, rtcPollTimer = null, rtcOfferAt = 0;
    let liveImgTimer = null, liveImgBusy = false, randomTimer = null, randomEnabled = false;
    let lastLiveVersion = 0, lastLiveStudentId = 0;

    const STATUS_LABEL = {
        IDLE: ['未开启', 'tag-gray'], REQUESTED: ['待授权', 'tag-orange'],
        SHARING: ['实时共享中', 'tag-green'], DECLINED: ['已拒绝', 'tag-red'],
        STOPPED: ['已停止', 'tag-gray']
    };
    const CMD_LABEL = {
        REQUEST_SHARE: '请求实时共享', STOP_SHARE: '停止共享',
        CAPTURE_NOW: '立即抓拍', START_RANDOM: '开启不定时抓拍',
        STOP_RANDOM: '关闭不定时抓拍', STOP_SHARE_ALL: '全体停止共享'
    };
    const TRIGGER_LABEL = {
        RANDOM: '定时抓拍', TEACHER: '老师抓拍', SHARE: '历史共享帧', MANUAL: '考生主动'
    };
    const SOURCE_LABEL = {
        SCREEN: '屏幕共享', CAMERA: '摄像头',
        SNAPSHOT: '页面快照（兼容模式·非真实屏幕）'
    };

    function buildPanel() {
        if (inited) return;
        const anchor = document.getElementById('violationBody');
        if (!anchor) return;
        const card = anchor.closest('.card');
        if (!card) return;
        const panel = document.createElement('div');
        panel.className = 'card';
        panel.id = 'proctorPanel';
        panel.style.marginBottom = '16px';
        panel.innerHTML = '<div class="card-header"><h3>实时屏幕共享与老师端抓拍</h3>'
            + '<span class="tag tag-blue">考生授权后实时传输 · 抓拍由老师端自行截取</span></div>'
            + '<div class="card-body">'
            + '<div id="mpControls" style="display:flex;gap:10px;align-items:center;flex-wrap:wrap;padding:10px 12px;background:#f8fafc;border:1px solid #e2e8f0;border-radius:8px;margin-bottom:14px"></div>'
            + '<div id="mpConsent" style="font-size:12px;color:#64748b;margin-bottom:12px"></div>'
            + '<div style="display:grid;grid-template-columns:minmax(280px,1fr) minmax(300px,380px);gap:16px">'
            + '<div><div style="font-weight:600;font-size:13px;margin-bottom:8px">考生共享状态</div>'
            + '<div id="mpStudentList" style="max-height:300px;overflow-y:auto"></div></div>'
            + '<div><div style="display:flex;align-items:center;justify-content:space-between;margin-bottom:8px">'
            + '<span style="font-weight:600;font-size:13px">实时画面预览 <span id="mpLiveTag" class="tag tag-gray">等待共享</span></span>'
            + '<span style="display:flex;gap:6px">'
            + '<button type="button" class="btn btn-primary btn-sm" id="mpSnapBtn" onclick="MonitorProctor.captureNow()">抓拍当前画面</button>'
            + '<button type="button" class="btn btn-secondary btn-sm" id="mpFullBtn" onclick="MonitorProctor.fullscreenLive()">全屏</button></span></div>'
            + '<div id="mpLiveBox" style="border:1px solid #e2e8f0;border-radius:8px;background:#0f172a;min-height:210px;display:flex;align-items:center;justify-content:center;overflow:hidden;position:relative">'
            + '<video id="mpLiveVideo" autoplay playsinline muted style="display:none;max-width:100%;max-height:260px;object-fit:contain" onclick="MonitorProctor.fullscreenLive()" title="点击全屏查看"></video>'
            + '<img id="mpLiveImg" style="display:none;max-width:100%;max-height:260px;object-fit:contain" alt="实时画面" onclick="MonitorProctor.fullscreenLive()" title="点击全屏查看">'
            + '<span id="mpLiveEmpty" style="color:#94a3b8;font-size:13px">选择考生并开启实时屏幕共享后显示实时画面</span></div>'
            + '<div id="mpLiveMeta" style="font-size:11px;color:#64748b;margin-top:6px"></div></div>'
            + '</div>'
            + '<div style="font-weight:600;font-size:13px;margin:16px 0 8px">老师端抓拍留痕</div>'
            + '<div class="table-wrap"><table class="table"><thead><tr><th>画面</th><th>时间</th><th>考生</th><th>来源</th><th>触发方式</th><th>大小</th><th>操作</th></tr></thead>'
            + '<tbody id="mpCaptureBody"></tbody></table></div>'
            + '<div style="font-weight:600;font-size:13px;margin:16px 0 8px">监控指令记录</div>'
            + '<div class="table-wrap"><table class="table"><thead><tr><th>时间</th><th>考生</th><th>指令</th><th>状态</th><th>回执</th></tr></thead>'
            + '<tbody id="mpSignalBody"></tbody></table></div>'
            + '</div></div>';
        card.parentNode.insertBefore(panel, card);
        inited = true;
    }

    function callApi(action, data, method) {
        const m = method || (data ? 'POST' : 'GET');
        let url = API;
        const opts = { method: m, credentials: 'same-origin' };
        if (m === 'GET') {
            const qs = new URLSearchParams();
            Object.keys(data || {}).forEach(function (k) { qs.append(k, data[k]); });
            url += '?' + qs.toString();
        } else {
            const body = new URLSearchParams();
            Object.keys(data || {}).forEach(function (k) { body.append(k, data[k]); });
            opts.headers = { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' };
            opts.body = body.toString();
        }
        return fetch(url, opts).then(function (r) {
            return r.json().then(function (res) {
                if (!r.ok || !res.ok) throw new Error(res.msg || '请求失败（HTTP ' + r.status + '）');
                return res.data;
            }, function () {
                throw new Error('监控接口返回异常（HTTP ' + r.status + '，请检查应用上下文路径）');
            });
        });
    }

    function send(cmd, studentId) {
        callApi('signal', { action: 'signal', examId: examId, studentId: studentId || 0, cmd: cmd }, 'POST')
            .then(function () {
                toast((CMD_LABEL[cmd] || cmd) + '已下发');
                refresh();
            }).catch(function (e) { toast(e.message, 'error'); });
    }

    function collectStudents() {
        const states = overview.states || {};
        const map = {};
        document.querySelectorAll('#studentBody tr td[id^="proctorCell_"]').forEach(function (td) {
            const id = Number(td.id.replace('proctorCell_', ''));
            const cells = td.parentNode.querySelectorAll('td');
            map[id] = Object.assign({
                studentId: id,
                username: cells[0] ? cells[0].textContent.trim() : '',
                realName: cells[1] ? cells[1].textContent.trim() : ''
            }, states[String(id)] || {});
        });
        Object.keys(states).forEach(function (id) {
            if (!map[id]) map[id] = Object.assign({ studentId: Number(id) }, states[id]);
        });
        return Object.keys(map).map(function (k) { return map[k]; })
            .sort(function (a, b) { return a.studentId - b.studentId; });
    }

    function renderStudentCells() {
        if (!inited || !examId) return;
        const states = overview.states || {};
        document.querySelectorAll('#studentBody tr td[id^="proctorCell_"]').forEach(function (td) {
            const id = Number(td.id.replace('proctorCell_', ''));
            const st = states[String(id)] || {};
            const label = STATUS_LABEL[st.status] || STATUS_LABEL.IDLE;
            const cnt = Number(st.captureCount || 0);
            td.innerHTML = '<span class="tag ' + label[1] + '">' + label[0] + '</span>'
                + '<div style="font-size:11px;color:#64748b;margin-top:3px">老师抓拍 ' + cnt + ' 张</div>'
                + '<div style="margin-top:4px;display:flex;gap:4px">'
                + '<button class="btn btn-secondary btn-sm" onclick="MonitorProctor.studentAction(\'REQUEST_SHARE\',' + id + ')">共享</button>'
                + '<button class="btn btn-secondary btn-sm" onclick="MonitorProctor.studentAction(\'CAPTURE_NOW\',' + id + ')">抓拍</button>'
                + '</div>';
        });
    }

    function renderControls() {
        const active = document.activeElement;
        if (active && (active.id === 'mpMinSec' || active.id === 'mpMaxSec')) return;
        const cfg = overview.config || {};
        const min = Number((document.getElementById('mpMinSec') || {}).value || cfg.minSec || 45);
        const max = Number((document.getElementById('mpMaxSec') || {}).value || cfg.maxSec || 150);
        document.getElementById('mpControls').innerHTML =
            '<label style="font-size:12px;font-weight:600">老师端定时抓拍（可选）</label>'
            + '<input class="input" id="mpMinSec" type="number" min="10" max="600" style="width:82px" value="' + min + '">'
            + '<span style="font-size:12px;color:#64748b">~</span>'
            + '<input class="input" id="mpMaxSec" type="number" min="10" max="900" style="width:82px" value="' + max + '">'
            + '<span style="font-size:12px;color:#64748b">秒（从实时画面截取）</span>'
            + '<button class="btn btn-primary btn-sm" onclick="MonitorProctor.toggleRandom(true)">开启定时抓拍</button>'
            + '<button class="btn btn-secondary btn-sm" onclick="MonitorProctor.toggleRandom(false)">关闭</button>'
            + '<span style="flex:1"></span>'
            + '<button class="btn btn-secondary btn-sm" onclick="MonitorProctor.all(\'REQUEST_SHARE\')">全体请求共享</button>'
            + '<button class="btn btn-secondary btn-sm" onclick="MonitorProctor.all(\'STOP_SHARE\')">全体停止共享</button>'
            + (!isAdmin ? '<button class="btn btn-danger btn-sm" onclick="MonitorProctor.forceSubmitAll()">全体强制交卷</button>' : '');
        const p = overview.policy || {};
        document.getElementById('mpConsent').textContent =
            '合规说明：' + (p.captureScope || '实时屏幕共享须考生主动授权，共享过程不自动留痕，老师端按需自行抓拍')
            + '；留存 ' + (p.retentionDays || 90) + ' 天；' + (p.consentText || '')
            + ' 抓拍与风险标记仅用于人工复核，不直接认定作弊。';
    }

    function renderStudentList() {
        const list = collectStudents();
        const html = list.length ? list.map(function (st) {
            const label = STATUS_LABEL[st.status] || STATUS_LABEL.IDLE;
            const selected = st.studentId === selectedStudentId;
            const live = Number(st.liveVersion || 0) > 0 ? '<span class="tag tag-blue">实时画面</span>' : '';
            return '<div class="mp-stu-row' + (selected ? ' selected' : '') + '" onclick="MonitorProctor.select(' + st.studentId + ')">'
                + '<div><b>' + esc(st.realName || st.username || ('考生' + st.studentId)) + '</b> '
                + '<small style="color:#64748b">' + esc(st.username || '') + '</small> '
                + '<span class="tag ' + label[1] + '">' + label[0] + '</span> ' + live
                + '<div style="font-size:11px;color:#64748b;margin-top:3px">老师抓拍 ' + (st.captureCount || 0)
                + ' 张 · 最近 ' + fmt(st.lastCaptureAt) + '</div></div>'
                + '<div style="display:flex;gap:4px;flex-wrap:wrap">'
                + '<button class="btn btn-secondary btn-sm" onclick="event.stopPropagation();MonitorProctor.studentAction(\'REQUEST_SHARE\',' + st.studentId + ')">请求共享</button>'
                + '<button class="btn btn-secondary btn-sm" onclick="event.stopPropagation();MonitorProctor.studentAction(\'CAPTURE_NOW\',' + st.studentId + ')">抓拍</button>'
                + '<button class="btn btn-ghost btn-sm" onclick="event.stopPropagation();MonitorProctor.studentAction(\'STOP_SHARE\',' + st.studentId + ')">停止</button>'
                + (!isAdmin ? '<button class="btn btn-danger btn-sm" onclick="event.stopPropagation();MonitorProctor.forceSubmitOne(' + st.studentId + ')">强制交卷</button>' : '')
                + '</div></div>';
        }).join('') : '<div class="empty">暂无考生状态，考生进入答题页并授权后自动建立</div>';
        document.getElementById('mpStudentList').innerHTML = html;
    }

    function imageUrl(c) {
        const u = String(c && c.imageUrl || '');
        return u.indexOf('/api/') === 0 ? CTX + u : u;
    }

    function liveElements() {
        return {
            box: document.getElementById('mpLiveBox'),
            video: document.getElementById('mpLiveVideo'),
            img: document.getElementById('mpLiveImg'),
            empty: document.getElementById('mpLiveEmpty'),
            meta: document.getElementById('mpLiveMeta'),
            tag: document.getElementById('mpLiveTag')
        };
    }

    function setLiveMode(kind) {
        const el = liveElements();
        if (!el.box) return;
        const showVideo = kind === 'video';
        const showImg = kind === 'img';
        el.video.style.display = showVideo ? 'block' : 'none';
        el.img.style.display = showImg ? 'block' : 'none';
        el.empty.style.display = (showVideo || showImg) ? 'none' : 'inline';
        el.tag.className = 'tag ' + (showVideo ? 'tag-green' : (showImg ? 'tag-blue' : 'tag-gray'));
        el.tag.textContent = showVideo ? '实时视频流 (WebRTC)'
            : (showImg ? '实时画面传输中' : '等待共享');
        const maxH = (document.fullscreenElement === el.box) ? '92vh' : '260px';
        el.video.style.maxHeight = maxH;
        el.img.style.maxHeight = maxH;
    }

    function showBigPreview() {
        const el = liveElements();
        if (!el.video || !el.img) return;
        const body = el.video.style.display !== 'none'
            ? '<video src="' + el.video.src + '" autoplay playsinline muted controls style="max-width:100%;max-height:78vh"></video>'
            : (el.img.style.display !== 'none'
                ? '<img src="' + el.img.src + '" style="max-width:100%;max-height:78vh;object-fit:contain">'
                : '<p style="color:#94a3b8">当前暂无实时画面</p>');
        showModal('<div class="modal-header"><h3>实时画面全屏预览</h3>'
            + '<button class="modal-close" onclick="hideModal()">&times;</button></div>'
            + '<div class="modal-body" style="text-align:center;background:#0f172a">' + body + '</div>', true);
    }

    // ---------------- WebRTC 实时视频流（老师端作为 Offer 方） ----------------

    function sendRtc(type, toUser, payload) {
        if (!toUser || !examId) return Promise.resolve();
        return callApi('rtc', {
            action: 'rtc', examId: examId, toUser: toUser, type: type, payload: payload || ''
        }, 'POST').catch(function (e) { console.warn('[MonitorProctor] RTC 上报失败', e.message); });
    }

    function closePeer(keepNotice) {
        if (rtcPollTimer) { clearInterval(rtcPollTimer); rtcPollTimer = null; }
        if (peer) { try { peer.close(); } catch (e) {} peer = null; }
        rtcActive = false; rtcStudentId = 0;
        const el = liveElements();
        if (el.video) el.video.srcObject = null;
        if (!keepNotice) setLiveMode('none');
    }

    function pollRtc() {
        if (!inited || !examId || !peer) return;
        callApi('rtcPull', { action: 'rtcPull', examId: examId, afterId: rtcLastId }, 'GET')
            .then(function (d) {
                const msgs = (d && d.messages) || [];
                msgs.forEach(function (m) {
                    rtcLastId = Math.max(rtcLastId, Number(m.id) || 0);
                    if (!peer) return;
                    if (m.type === 'ANSWER') {
                        let sdp = String(m.payload || '');
                        try { const o = JSON.parse(sdp); if (o && o.sdp) sdp = o.sdp; } catch (e) {}
                        peer.setRemoteDescription({ type: 'answer', sdp: sdp })
                            .catch(function (e) { console.warn('[MonitorProctor] 设置应答失败', e.message); });
                    } else if (m.type === 'ICE') {
                        let cand = null;
                        try { cand = JSON.parse(m.payload); } catch (e) {}
                        if (cand) peer.addIceCandidate(cand).catch(function () {});
                    } else if (m.type === 'BYE') {
                        closePeer();
                    }
                });
            }).catch(function () {});
    }

    function connectRtc(studentId) {
        if (!inited || !examId || !studentId) return;
        const RTCPeer = global.RTCPeerConnection || global.webkitRTCPeerConnection;
        if (!RTCPeer) { setLiveMode('img'); return; }
        if (peer && rtcStudentId === studentId && (rtcActive || Date.now() - rtcOfferAt < 5000)) return;
        closePeer(true);
        rtcStudentId = studentId;
        // 局域网/热点直连，无需外部 STUN
        peer = new RTCPeer({ iceServers: [] });
        peer.addTransceiver('video', { direction: 'recvonly' });
        peer.onicecandidate = function (e) {
            if (e.candidate) sendRtc('ICE', studentId, JSON.stringify(e.candidate));
        };
        peer.ontrack = function (e) {
            const el = liveElements();
            if (!el.video) return;
            const src = e.streams && e.streams[0] ? e.streams[0] : new MediaStream([e.track]);
            el.video.srcObject = src;
            el.video.play().catch(function () {});
            rtcActive = true;
            setLiveMode('video');
        };
        peer.onconnectionstatechange = function () {
            if (!peer) return;
            const st = peer.connectionState;
            if (st === 'connected' || st === 'completed') {
                rtcActive = true;
                setLiveMode('video');
            } else if (st === 'failed' || st === 'disconnected' || st === 'closed') {
                rtcActive = false;
                setLiveMode('img'); // 交由实时帧通道继续预览
            }
        };
        peer.createOffer().then(function (offer) {
            return peer.setLocalDescription(offer).then(function () { return offer; });
        }).then(function (offer) {
            rtcOfferAt = Date.now();
            return sendRtc('OFFER', studentId, JSON.stringify({ sdp: offer.sdp }));
        }).then(function () {
            if (rtcPollTimer) clearInterval(rtcPollTimer);
            rtcPollTimer = setInterval(pollRtc, 1000);
            pollRtc();
        }).catch(function (e) {
            console.warn('[MonitorProctor] WebRTC 协商失败，改用实时帧通道', e.message);
            closePeer(true);
            setLiveMode('img');
        });
    }

    // ---------------- 实时帧降级通道（内存最新帧，不写抓拍表） ----------------

    function liveFrameUrl(studentId) {
        return API + '?action=liveFrame&examId=' + examId + '&studentId=' + studentId + '&_=' + Date.now();
    }

    function refreshLive() {
        return new Promise(function (resolve) {
            if (!inited || !examId) { resolve(false); return; }
            const el = liveElements();
            if (!el.box) { resolve(false); return; }
            const st = (overview.states || {})[String(selectedStudentId)] || {};
            const version = Number(st.liveVersion || 0);
            const sharing = st.status === 'SHARING' || version > 0;
            if (!selectedStudentId || !sharing) {
                if (peer) closePeer();
                lastLiveVersion = 0; lastLiveStudentId = 0;
                el.meta.textContent = '';
                setLiveMode('none');
                resolve(false);
                return;
            }
            if (rtcActive && rtcStudentId === selectedStudentId && el.video.style.display !== 'none') {
                el.meta.textContent = 'WebRTC 实时视频流 · ' + (st.realName || st.username || '')
                    + ' · 老师可随时点击「抓拍当前画面」留痕';
                resolve(true);
                return;
            }
            if (peer && rtcStudentId === selectedStudentId && !rtcActive) connectRtc(selectedStudentId);
            if (liveImgBusy) { resolve(el.img.style.display !== 'none'); return; }
            liveImgBusy = true;
            const sid = selectedStudentId;
            const probe = new Image();
            probe.onload = function () {
                liveImgBusy = false;
                if (sid !== selectedStudentId || stoppedFor(sid)) { resolve(false); return; }
                lastLiveVersion = version; lastLiveStudentId = sid;
                el.img.src = probe.src;
                setLiveMode('img');
                el.meta.textContent = '实时画面传输中（' + (st.realName || st.username || '') + ' · 约 1 秒刷新）'
                    + ' · ' + new Date().toLocaleTimeString('zh-CN')
                    + ' · 共享画面不自动留痕，抓拍由老师端自行截取';
                resolve(true);
            };
            probe.onerror = function () {
                liveImgBusy = false;
                if (sid !== selectedStudentId) { resolve(false); return; }
                if (el.img.style.display !== 'none' && !rtcActive) setLiveMode('none');
                el.meta.textContent = '等待考生授权实时共享...';
                resolve(false);
            };
            probe.src = liveFrameUrl(sid);
        });
    }

    function stoppedFor(sid) {
        const st = (overview.states || {})[String(sid)] || {};
        return st.status !== 'SHARING' && Number(st.liveVersion || 0) <= 0;
    }

    /** 老师端从当前实时画面截取一帧并留痕（只有这里会写入抓拍表） */
    function captureNow(studentId, triggerType) {
        const sid = Number(studentId) || selectedStudentId;
        if (!sid || !examId) { toast('请先选择正在共享的考生', 'error'); return Promise.resolve(false); }
        const el = liveElements();
        const video = el.video, img = el.img;
        let w = 0, h = 0, drawable = null;
        if (video && video.style.display !== 'none' && video.videoWidth > 0) {
            w = video.videoWidth; h = video.videoHeight; drawable = video;
        } else if (img && img.style.display !== 'none' && img.naturalWidth > 0) {
            w = img.naturalWidth; h = img.naturalHeight; drawable = img;
        }
        if (!drawable) { toast('当前没有可抓拍的实时画面，请等待考生授权共享', 'error'); return Promise.resolve(false); }
        const scale = Math.min(1, 960 / w);
        const c = document.createElement('canvas');
        c.width = Math.max(1, Math.round(w * scale));
        c.height = Math.max(1, Math.round(h * scale));
        c.getContext('2d').drawImage(drawable, 0, 0, c.width, c.height);
        const imageData = c.toDataURL('image/jpeg', 0.6).split(',')[1];
        return callApi('teacherCapture', {
            action: 'teacherCapture', examId: examId, studentId: sid,
            triggerType: triggerType || 'TEACHER', imageData: imageData
        }, 'POST').then(function () {
            toast('已从实时画面抓拍留痕');
            return loadOverview();
        }).catch(function (e) { toast(e.message, 'error'); return false; });
    }

    function renderCaptures() {
        const caps = overview.captures || [];
        document.getElementById('mpCaptureBody').innerHTML = caps.length ? caps.map(function (c) {
            return '<tr><td><img class="mp-thumb" src="' + imageUrl(c) + '" alt="抓拍" '
                + 'onclick="MonitorProctor.viewImage(' + c.id + ')"></td>'
                + '<td>' + fmt(c.createdAt) + '</td>'
                + '<td>' + esc(c.username) + ' ' + esc(c.realName || '') + '</td>'
                + '<td>' + esc(SOURCE_LABEL[c.source] || c.source) + '</td>'
                + '<td><span class="tag tag-blue">' + esc(TRIGGER_LABEL[c.triggerType] || c.triggerType) + '</span></td>'
                + '<td>' + Math.round((c.imageSize || 0) / 1024) + ' KB</td>'
                + '<td><button class="btn btn-secondary btn-sm" onclick="MonitorProctor.viewImage('
                + c.id + ')">放大</button></td></tr>';
        }).join('') : '<tr><td colspan="7" class="empty">暂无抓拍留痕（实时共享不自动留痕，请点击「抓拍当前画面」）</td></tr>';
    }

    function renderSignals() {
        const sigs = overview.signals || [];
        const ST = { 0: '<span class="tag tag-orange">待响应</span>', 1: '<span class="tag tag-green">已执行</span>',
            2: '<span class="tag tag-red">拒绝/未授权</span>', 3: '<span class="tag tag-gray">已过期</span>' };
        document.getElementById('mpSignalBody').innerHTML = sigs.length ? sigs.map(function (s) {
            return '<tr><td>' + fmt(s.createdAt) + '</td><td>'
                + (s.studentId === 0 ? '<span class="tag tag-blue">全体</span>' : esc(s.username) + ' ' + esc(s.realName || ''))
                + '</td><td>' + esc(CMD_LABEL[s.cmd] || s.cmd) + '</td>'
                + '<td>' + (ST[s.status] || '-') + '</td><td>' + esc(s.resultMsg || '-') + '</td></tr>';
        }).join('') : '<tr><td colspan="5" class="empty">暂无监控指令</td></tr>';
    }

    function render() {
        if (!inited || !examId) return;
        renderControls();
        renderStudentCells();
        renderStudentList();
        renderCaptures();
        renderSignals();
        refreshLive();
    }

    function loadOverview() {
        if (!inited || !examId) return Promise.resolve();
        return callApi('overview', { action: 'overview', examId: examId }, 'GET')
            .then(function (d) {
                overview = d || {};
                // 未手动选择考生时，自动跟随正在共享的考生，便于演示时直接看到实时画面
                if (!selectedStudentId) {
                    const sts = overview.states || {};
                    const ids = Object.keys(sts).map(Number).sort(function (a, b) {
                        return Number(sts[b].liveVersion || 0) - Number(sts[a].liveVersion || 0);
                    });
                    for (let i = 0; i < ids.length; i++) {
                        const s = sts[String(ids[i])];
                        if (s && (Number(s.liveVersion || 0) > 0 || s.status === 'SHARING')) {
                            selectedStudentId = ids[i];
                            break;
                        }
                    }
                }
                render();
            })
            .catch(function (e) { console.warn('[MonitorProctor] 同步监控数据失败', e.message); });
    }

    function setExam(id) {
        examId = Number(id) || 0;
        selectedStudentId = 0; lastLiveVersion = 0; overview = {};
        closePeer();
        if (inited) loadOverview();
    }

    function refresh() { return loadOverview(); }

    /** 老师端定时抓拍开关：由老师端从实时画面自动截取，不向学生端下发抓拍指令 */
    function scheduleRandom() {
        if (randomTimer) { clearTimeout(randomTimer); randomTimer = null; }
        if (!randomEnabled || !examId) return;
        const min = Math.max(10, Number((document.getElementById('mpMinSec') || {}).value || 45));
        const max = Math.max(min, Number((document.getElementById('mpMaxSec') || {}).value || 150));
        randomTimer = setTimeout(function () {
            captureNow(0, 'RANDOM').then(scheduleRandom);
        }, (min + Math.random() * (max - min)) * 1000);
    }

    global.MonitorProctor = {
        setExam: setExam,
        refresh: refresh,
        renderStudentCells: renderStudentCells,
        captureNow: captureNow,
        toggleRandom: function (on) {
            randomEnabled = Boolean(on);
            scheduleRandom();
            toast(randomEnabled ? '已开启老师端定时抓拍（从实时画面截取）' : '已关闭老师端定时抓拍');
        },
        all: function (cmd) { send(cmd, 0); },
        studentAction: function (cmd, studentId) {
            const sid = Number(studentId) || 0;
            if (cmd === 'CAPTURE_NOW') {
                if (sid !== selectedStudentId) {
                    selectedStudentId = sid;
                    renderStudentList();
                }
                refreshLive().then(function () { captureNow(sid, 'TEACHER'); });
                return;
            }
            send(cmd, sid);
        },
        forceSubmitOne: function (studentId) {
            const st = (overview.states || {})[String(studentId)] || {};
            const who = esc(st.realName || st.username || ('考生' + studentId));
            confirmBox('确认强制 ' + who + ' 交卷？学生端将立即锁定答题，按当前已保存答案自动判分。')
                .then(function (ok) {
                    if (!ok) return;
                    api('/api/teacher/forceSubmit', { examId: examId, studentId: studentId })
                        .then(function () {
                            toast('已强制交卷：' + who + '，学生端已锁定答题');
                            refresh();
                        }).catch(function (e) { toast(e.message, 'error'); });
                });
        },
        forceSubmitAll: function () {
            confirmBox('确认对本场所有未交卷考生强制交卷？所有学生端将立即锁定答题并自动判分。')
                .then(function (ok) {
                    if (!ok) return;
                    api('/api/teacher/forceSubmit', { examId: examId, studentId: 0 })
                        .then(function (d) {
                            toast('已强制交卷 ' + (d.forcedCount || 0) + ' 人，学生端答题已锁定');
                            refresh();
                        }).catch(function (e) { toast(e.message, 'error'); });
                });
        },
        fullscreenLive: function () {
            const el = liveElements();
            if (!el.box) return;
            const isVideo = el.video && el.video.style.display !== 'none';
            const isImg = el.img && el.img.style.display !== 'none';
            if (!isVideo && !isImg) { toast('当前暂无实时画面可全屏显示', 'error'); return; }
            const fsEl = document.fullscreenElement || document.webkitFullscreenElement || document.msFullscreenElement;
            if (fsEl) {
                const exit = document.exitFullscreen || document.webkitExitFullscreen || document.msExitFullscreen;
                if (exit) exit.call(document);
                return;
            }
            const req = el.box.requestFullscreen || el.box.webkitRequestFullscreen || el.box.msRequestFullscreen;
            if (req) {
                req.call(el.box).then(function () {
                    el.box.style.background = '#0f172a';
                    el.video.style.maxHeight = '92vh';
                    el.img.style.maxHeight = '92vh';
                }).catch(function () { showBigPreview(); });
            } else {
                showBigPreview();
            }
        },
        select: function (studentId) {
            selectedStudentId = Number(studentId) || 0;
            lastLiveVersion = 0;
            renderStudentList();
            const st = (overview.states || {})[String(selectedStudentId)] || {};
            if (selectedStudentId && (st.status === 'SHARING' || Number(st.liveVersion || 0) > 0)) {
                connectRtc(selectedStudentId);
            } else {
                closePeer();
            }
            refreshLive();
        },
        viewImage: function (captureId) {
            const c = (overview.captures || []).find(function (x) { return x.id === captureId; });
            if (!c) return;
            showModal('<div class="modal-header"><h3>抓拍画面复核 · ' + esc(c.realName || c.username) + '</h3>'
                + '<button class="modal-close" onclick="hideModal()">&times;</button></div>'
                + '<div class="modal-body" style="text-align:center"><img src="' + imageUrl(c)
                + '" style="max-width:100%;border-radius:6px"><div style="font-size:12px;color:#64748b;margin-top:8px">'
                + esc(fmt(c.createdAt)) + ' · ' + esc(TRIGGER_LABEL[c.triggerType] || c.triggerType)
                + ' · 来源：' + esc(SOURCE_LABEL[c.source] || c.source)
                + ' · 仅用于考务人工复核</div></div>');
        }
    };

    (async function () {
        for (let i = 0; i < 40; i++) {
            const sel = document.getElementById('examSelect');
            if (sel && sel.options.length > 0) break;
            await new Promise(function (r) { setTimeout(r, 100); });
        }
        const sel = document.getElementById('examSelect');
        if (!sel) return;
        buildPanel();
        if (!inited) return;
        examId = Number(sel.value) || 0;
        await loadOverview();
        setInterval(function () { loadOverview(); }, 5000);
        setInterval(refreshLive, 1000);
    })();
})(window);
