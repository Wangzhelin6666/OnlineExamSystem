/* ============================================================
   考试监控端：屏幕共享预览与不定时截图抓拍控制台
   - 教师/管理员可请求考生授权共享、下发立即抓拍、配置随机抓拍区间
   - 画面按考生授权后低帧率上报，监控端轮询最新帧近似实时预览
   - 合规：不静默采集；所有指令与画面留痕，风险仅作人工复核输入
   ============================================================ */
(function (global) {
    'use strict';

    const role = Number(document.body.getAttribute('data-role') || 2);
    const isAdmin = role === 1;
    const API = '/api/' + (isAdmin ? 'admin' : 'teacher') + '/monitorCapture';
    let examId = 0, overview = {}, selectedStudentId = 0, lastFrameId = 0, inited = false;

    const STATUS_LABEL = {
        IDLE: ['未开启', 'tag-gray'], REQUESTED: ['待授权', 'tag-orange'],
        SHARING: ['共享中', 'tag-green'], DECLINED: ['已拒绝', 'tag-red'],
        STOPPED: ['已停止', 'tag-gray']
    };
    const CMD_LABEL = {
        REQUEST_SHARE: '请求屏幕共享', CAPTURE_NOW: '立即抓拍',
        START_RANDOM: '开启不定时抓拍', STOP_RANDOM: '关闭不定时抓拍', STOP_SHARE: '停止共享'
    };
    const TRIGGER_LABEL = { RANDOM: '不定时', TEACHER: '教师指定', SHARE: '共享帧', MANUAL: '考生主动' };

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
        panel.innerHTML = '<div class="card-header"><h3>屏幕共享与不定时抓拍</h3>'
            + '<span class="tag tag-blue">考生授权后采集 · 画面留痕可复核</span></div>'
            + '<div class="card-body">'
            + '<div id="mpControls" style="display:flex;gap:10px;align-items:center;flex-wrap:wrap;padding:10px 12px;background:#f8fafc;border:1px solid #e2e8f0;border-radius:8px;margin-bottom:14px"></div>'
            + '<div id="mpConsent" style="font-size:12px;color:#64748b;margin-bottom:12px"></div>'
            + '<div style="display:grid;grid-template-columns:minmax(280px,1fr) minmax(300px,360px);gap:16px">'
            + '<div><div style="font-weight:600;font-size:13px;margin-bottom:8px">考生共享状态</div>'
            + '<div id="mpStudentList" style="max-height:300px;overflow-y:auto"></div></div>'
            + '<div><div style="font-weight:600;font-size:13px;margin-bottom:8px">实时画面预览</div>'
            + '<div id="mpLiveBox" style="border:1px solid #e2e8f0;border-radius:8px;background:#0f172a;min-height:210px;display:flex;align-items:center;justify-content:center;overflow:hidden">'
            + '<span style="color:#94a3b8;font-size:13px">选择考生并开启屏幕共享后显示最新画面</span></div>'
            + '<div id="mpLiveMeta" style="font-size:11px;color:#64748b;margin-top:6px"></div></div>'
            + '</div>'
            + '<div style="font-weight:600;font-size:13px;margin:16px 0 8px">抓拍留痕记录</div>'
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
                if (!r.ok || !res.ok) throw new Error(res.msg || '请求失败');
                return res.data;
            });
        });
    }

    function send(cmd, studentId, extra) {
        const data = Object.assign({
            action: 'signal', examId: examId, studentId: studentId || 0, cmd: cmd
        }, extra || {});
        callApi('signal', data, 'POST').then(function (d) {
            toast((CMD_LABEL[cmd] || cmd) + '已下发' + (d.paramsJson ? '（' + d.paramsJson + '）' : ''));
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
            const rnd = st.randomEnabled === 1 ? '<span class="tag tag-orange">不定时</span>' : '';
            const cnt = Number(st.captureCount || 0);
            td.innerHTML = '<span class="tag ' + label[1] + '">' + label[0] + '</span> ' + rnd
                + '<div style="font-size:11px;color:#64748b;margin-top:3px">抓拍 ' + cnt + ' 张</div>'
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
        const extra = '&minSec=' + min + '&maxSec=' + max;
        document.getElementById('mpControls').innerHTML =
            '<label style="font-size:12px;font-weight:600">不定时抓拍间隔</label>'
            + '<input class="input" id="mpMinSec" type="number" min="10" max="600" style="width:82px" value="' + min + '">'
            + '<span style="font-size:12px;color:#64748b">~</span>'
            + '<input class="input" id="mpMaxSec" type="number" min="10" max="900" style="width:82px" value="' + max + '">'
            + '<span style="font-size:12px;color:#64748b">秒（随机）</span>'
            + '<button class="btn btn-primary btn-sm" onclick="MonitorProctor.all(\'START_RANDOM\')">全体开启不定时抓拍</button>'
            + '<button class="btn btn-secondary btn-sm" onclick="MonitorProctor.all(\'STOP_RANDOM\')">全体关闭</button>'
            + '<span style="flex:1"></span>'
            + '<button class="btn btn-secondary btn-sm" onclick="MonitorProctor.all(\'REQUEST_SHARE\')">全体请求共享</button>'
            + '<button class="btn btn-secondary btn-sm" onclick="MonitorProctor.all(\'CAPTURE_NOW\')">全体立即抓拍</button>'
            + '<button class="btn btn-secondary btn-sm" onclick="MonitorProctor.all(\'STOP_SHARE\')">全体停止共享</button>';
        const p = overview.policy || {};
        document.getElementById('mpConsent').textContent =
            '合规说明：' + (p.captureScope || '仅在考生主动授权后采集考试屏幕画面')
            + '；留存 ' + (p.retentionDays || 90) + ' 天；' + (p.consentText || '')
            + ' 画面与风险标记仅用于人工复核，不直接认定作弊。';
    }

    function renderStudentList() {
        const list = collectStudents();
        const html = list.length ? list.map(function (st) {
            const label = STATUS_LABEL[st.status] || STATUS_LABEL.IDLE;
            const selected = st.studentId === selectedStudentId;
            const rnd = st.randomEnabled === 1
                ? '<span class="tag tag-orange">不定时 ' + st.randomMinSec + '~' + st.randomMaxSec + 's</span>' : '';
            return '<div class="mp-stu-row' + (selected ? ' selected' : '') + '" onclick="MonitorProctor.select(' + st.studentId + ')">'
                + '<div><b>' + esc(st.realName || st.username || ('考生' + st.studentId)) + '</b> '
                + '<small style="color:#64748b">' + esc(st.username || '') + '</small> '
                + '<span class="tag ' + label[1] + '">' + label[0] + '</span> ' + rnd
                + '<div style="font-size:11px;color:#64748b;margin-top:3px">已抓拍 ' + (st.captureCount || 0)
                + ' 张 · 最近 ' + fmt(st.lastCaptureAt) + '</div></div>'
                + '<div style="display:flex;gap:4px;flex-wrap:wrap">'
                + '<button class="btn btn-secondary btn-sm" onclick="event.stopPropagation();MonitorProctor.studentAction(\'REQUEST_SHARE\',' + st.studentId + ')">请求共享</button>'
                + '<button class="btn btn-secondary btn-sm" onclick="event.stopPropagation();MonitorProctor.studentAction(\'CAPTURE_NOW\',' + st.studentId + ')">立即抓拍</button>'
                + '<button class="btn btn-ghost btn-sm" onclick="event.stopPropagation();MonitorProctor.studentAction(\'STOP_SHARE\',' + st.studentId + ')">停止</button>'
                + '</div></div>';
        }).join('') : '<div class="empty">暂无考生状态，考生进入答题页后自动建立</div>';
        document.getElementById('mpStudentList').innerHTML = html;
    }

    function renderCaptures() {
        const caps = overview.captures || [];
        document.getElementById('mpCaptureBody').innerHTML = caps.length ? caps.map(function (c) {
            return '<tr><td><img class="mp-thumb" src="' + c.imageUrl + '" alt="抓拍" '
                + 'onclick="MonitorProctor.viewImage(' + c.id + ')"></td>'
                + '<td>' + fmt(c.createdAt) + '</td>'
                + '<td>' + esc(c.username) + ' ' + esc(c.realName || '') + '</td>'
                + '<td>' + esc(c.source) + '</td>'
                + '<td><span class="tag tag-blue">' + esc(TRIGGER_LABEL[c.triggerType] || c.triggerType) + '</span></td>'
                + '<td>' + Math.round((c.imageSize || 0) / 1024) + ' KB</td>'
                + '<td><button class="btn btn-secondary btn-sm" onclick="MonitorProctor.viewImage('
                + c.id + ')">放大</button></td></tr>';
        }).join('') : '<tr><td colspan="7" class="empty">暂无抓拍画面（考生授权屏幕共享后生成）</td></tr>';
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

    function refreshLive() {
        if (!inited || !examId) return;
        const st = (overview.states || {})[String(selectedStudentId)];
        const capId = st ? Number(st.lastCaptureId || 0) : 0;
        const box = document.getElementById('mpLiveBox');
        const meta = document.getElementById('mpLiveMeta');
        if (!box || !meta) return;
        if (!capId) {
            if (lastFrameId !== 0) {
                lastFrameId = 0;
                box.innerHTML = '<span style="color:#94a3b8;font-size:13px">'
                    + (selectedStudentId ? '等待该考生授权并上报画面...' : '选择考生并开启屏幕共享后显示最新画面') + '</span>';
                meta.textContent = '';
            }
            return;
        }
        if (capId !== lastFrameId) {
            lastFrameId = capId;
            box.innerHTML = '<img id="mpLiveImg" style="max-width:100%;max-height:260px;object-fit:contain" '
                + 'src="/api/common/captureImage?id=' + capId + '&_=' + Date.now() + '" alt="实时画面">';
            meta.textContent = '抓拍编号 #' + capId + ' · ' + fmt(st.lastCaptureAt)
                + ' · 累计 ' + (st.captureCount || 0) + ' 张（每 2 秒检查更新）';
        }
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
            .then(function (d) { overview = d || {}; render(); })
            .catch(function () {});
    }

    function setExam(id) {
        examId = Number(id) || 0;
        selectedStudentId = 0; lastFrameId = 0; overview = {};
        if (inited) loadOverview();
    }

    function refresh() { return loadOverview(); }

    global.MonitorProctor = {
        setExam: setExam,
        refresh: refresh,
        renderStudentCells: renderStudentCells,
        all: function (cmd) {
            const min = Number((document.getElementById('mpMinSec') || {}).value || 45);
            const max = Number((document.getElementById('mpMaxSec') || {}).value || 150);
            send(cmd, 0, { minSec: min, maxSec: max });
        },
        studentAction: function (cmd, studentId) { send(cmd, studentId); },
        select: function (studentId) { selectedStudentId = Number(studentId) || 0; lastFrameId = 0; renderStudentList(); refreshLive(); },
        viewImage: function (captureId) {
            const c = (overview.captures || []).find(function (x) { return x.id === captureId; });
            if (!c) return;
            showModal('<div class="modal-header"><h3>抓拍画面复核 · ' + esc(c.realName || c.username) + '</h3>'
                + '<button class="modal-close" onclick="hideModal()">&times;</button></div>'
                + '<div class="modal-body" style="text-align:center"><img src="' + c.imageUrl
                + '" style="max-width:100%;border-radius:6px"><div style="font-size:12px;color:#64748b;margin-top:8px">'
                + esc(fmt(c.createdAt)) + ' · ' + esc(TRIGGER_LABEL[c.triggerType] || c.triggerType)
                + ' · 仅用于考务人工复核</div></div>');
        }
    };

    (async function () {
        // 等待 monitor.js 完成页面初始化并填充考试下拉框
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
        setInterval(refreshLive, 2000);
    })();
})(window);
