/* ============================================================
   在线考试系统公共前端工具
   ============================================================ */
(function (global) {
    'use strict';

    function getCtx() {
        const p = location.pathname;
        // 支持 admin/teacher/student/common 三类子目录及根目录登录页
        let m = p.match(/^(.*?)\/(?:admin|teacher|student|common)\/[^/]*$/);
        if (m) return m[1];
        m = p.match(/^(.*?)\/login\.html$/);
        return m ? m[1] : '';
    }

    const CTX = getCtx();

    /** 返回完整响应信封 {ok, code, msg, data}，用于需要读取服务端 msg 的写操作 */
    async function apiEnvelope(path, data, method) {
        method = method || (data ? 'POST' : 'GET');
        let url = CTX + path;
        const options = { method: method, credentials: 'same-origin' };
        if (method === 'GET') {
            if (data) {
                const qs = new URLSearchParams();
                Object.keys(data).forEach(function (k) {
                    if (data[k] !== null && data[k] !== undefined && data[k] !== '') qs.append(k, data[k]);
                });
                if (qs.toString()) url += '?' + qs.toString();
            }
        } else {
            const body = new URLSearchParams();
            Object.keys(data || {}).forEach(function (k) {
                if (data[k] !== null && data[k] !== undefined) body.append(k, data[k]);
            });
            options.headers = { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' };
            options.body = body.toString();
        }
        let resp;
        try {
            resp = await fetch(url, options);
        } catch (e) {
            toast('网络连接失败，请检查服务是否运行', 'error');
            throw new Error('网络连接失败');
        }
        if (resp.status === 401) {
            location.href = CTX + '/login.html';
            throw new Error('登录已过期');
        }
        let result;
        try {
            result = await resp.json();
        } catch (e) {
            console.error('[api] 非 JSON 响应', resp.status, url);
            throw new Error('服务器返回异常（HTTP ' + resp.status + '，' + url + '）');
        }
        if (!resp.ok || !result.ok) {
            const err = new Error(result.msg || '请求失败（HTTP ' + resp.status + '）');
            err.code = result.code || resp.status;
            err.data = result.data || null;
            throw err;
        }
        return result;
    }

    async function api(path, data, method) {
        const result = await apiEnvelope(path, data, method);
        return result.data;
    }

    function esc(value) {
        if (value === null || value === undefined) return '';
        return String(value)
            .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function fmt(value) {
        if (!value) return '-';
        let s = String(value).replace('T', ' ');
        if (s.length > 16) s = s.substring(0, 16);
        return s;
    }

    function nowLocalInput(offsetMinutes) {
        const d = new Date(Date.now() + (offsetMinutes || 0) * 60000);
        const pad = function (n) { return String(n).padStart(2, '0'); };
        return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate())
            + 'T' + pad(d.getHours()) + ':' + pad(d.getMinutes());
    }

    function toast(message, type) {
        let box = document.getElementById('toastBox');
        if (!box) {
            box = document.createElement('div');
            box.id = 'toastBox';
            box.className = 'toast-container';
            document.body.appendChild(box);
        }
        const el = document.createElement('div');
        el.className = 'toast ' + (type || 'success');
        el.textContent = message;
        box.appendChild(el);
        setTimeout(function () { el.remove(); }, 2800);
    }

    const NAVS = {
        1: [
            { key: 'home', icon: '⌂', label: '首页 / 仪表盘', href: '/admin/home.html' },
            { section: '考试与监控' },
            { key: 'monitor', icon: '◉', label: '考试监控', href: '/admin/monitor.html' },
            { key: 'command', icon: '◎', label: '指挥巡考中心', href: '/admin/command.html' },
            { key: 'org', icon: '▦', label: '组织架构配置', href: '/admin/org.html' },
            { section: '运维与合规' },
            { key: 'observability', icon: '◔', label: '运维与演练中心', href: '/admin/observability.html' },
            { key: 'audit', icon: '▣', label: '全链路审计与合规', href: '/admin/audit.html' },
            { section: '系统管理' },
            { key: 'class', icon: '▤', label: '班级管理', href: '/admin/classList.html' },
            { key: 'user', icon: '◈', label: '用户管理', href: '/admin/userList.html' },
            { key: 'subject', icon: '❖', label: '科目管理', href: '/admin/subjectList.html' },
            { key: 'dispute', icon: '⚖', label: '异议处理', href: '/admin/dispute.html' },
            { key: 'notice', icon: '⚑', label: '公告管理', href: '/admin/noticeList.html' },
            { key: 'log', icon: '◷', label: '操作日志', href: '/admin/logList.html' }
        ],
        2: [
            { key: 'home', icon: '⌂', label: '首页 / 仪表盘', href: '/teacher/home.html' },
            { section: '题库与组卷' },
            { key: 'question', icon: '✎', label: '试题管理', href: '/teacher/questionList.html' },
            { key: 'autoPaper', icon: '✦', label: '智能组卷', href: '/teacher/autoPaper.html' },
            { key: 'paper', icon: '▣', label: '试卷管理', href: '/teacher/paperList.html' },
            { section: '考试管理' },
            { key: 'exam', icon: '◷', label: '考试管理', href: '/teacher/examList.html' },
            { key: 'candidates', icon: '☑', label: '考前资格与核验', href: '/teacher/candidates.html' },
            { key: 'monitor', icon: '◉', label: '考试监控', href: '/teacher/monitor.html' },
            { section: '阅卷与成绩' },
            { key: 'mark', icon: '✓', label: '阅卷管理', href: '/teacher/mark.html' },
            { key: 'score', icon: '▦', label: '成绩管理', href: '/teacher/scoreStat.html' },
            { key: 'analysis', icon: '◔', label: '考试分析', href: '/teacher/analysis.html' },
            { key: 'dispute', icon: '⚖', label: '异议处理', href: '/teacher/dispute.html' },
            { section: '题库工程与评价' },
            { key: 'knowledgeGraph', icon: '✧', label: '知识图谱与评价', href: '/teacher/knowledgeGraph.html' },
            { key: 'notice', icon: '⚑', label: '系统公告', href: '/common/notice.html' }
        ],
        3: [
            { key: 'home', icon: '⌂', label: '首页', href: '/student/home.html' },
            { section: '考试与学习' },
            { key: 'examList', icon: '▤', label: '考试列表', href: '/student/examList.html' },
            { key: 'mistakes', icon: '⚑', label: '错题本', href: '/student/mistakes.html' },
            { key: 'result', icon: '▦', label: '成绩查询', href: '/student/result.html' },
            { key: 'dispute', icon: '⚖', label: '成绩争议', href: '/student/dispute.html' },
            { key: 'notice', icon: '◈', label: '系统公告', href: '/common/notice.html' }
        ]
    };
    const ROLE_NAMES = { 1: '系统管理员', 2: '教师', 3: '学生' };

    let currentProfile = null;
    function getProfile() { return currentProfile; }

    function showModal(html, large) {
        let box = document.getElementById('globalModal');
        if (!box) {
            box = document.createElement('div');
            box.id = 'globalModal';
            box.className = 'modal-backdrop';
            document.body.appendChild(box);
        }
        box.innerHTML = '<div class="modal' + (large ? ' modal-lg' : '') + '">' + html + '</div>';
        box.classList.add('show');
        box.onclick = function (e) { if (e.target === box) hideModal(); };
    }

    function hideModal() {
        const box = document.getElementById('globalModal');
        if (box) { box.classList.remove('show'); box.innerHTML = ''; }
    }

    /** 页面内确认弹窗，替代原生 confirm（部分内嵌浏览器/iframe 会屏蔽原生弹窗） */
    function confirmBox(message) {
        return new Promise(function (resolve) {
            showModal(
                '<div class="modal-header"><h3>请确认</h3><button class="modal-close" id="confirmCloseBtn">&times;</button></div>'
                + '<div class="modal-body"><p style="margin:0;font-size:14px;color:#334155">' + esc(message) + '</p></div>'
                + '<div class="modal-footer">'
                + '<button type="button" class="btn btn-secondary" id="confirmCancelBtn">取消</button>'
                + '<button type="button" class="btn btn-primary" id="confirmOkBtn">确定</button>'
                + '</div>');
            const done = function (v) { hideModal(); resolve(v); };
            document.getElementById('confirmCancelBtn').onclick = function () { done(false); };
            document.getElementById('confirmCloseBtn').onclick = function () { done(false); };
            document.getElementById('confirmOkBtn').onclick = function () { done(true); };
            const box = document.getElementById('globalModal');
            box.onclick = function (e) { if (e.target === box) done(false); };
            document.getElementById('confirmOkBtn').focus();
        });
    }

    function openPasswordModal() {
        showModal(
            '<div class="modal-header"><h3>修改登录密码</h3><button class="modal-close" onclick="hideModal()">&times;</button></div>'
            + '<form id="pwdForm"><div class="modal-body">'
            + '<div class="form-group"><label>原密码</label><input class="input" type="password" name="oldPassword" required></div>'
            + '<div class="form-group"><label>新密码（6-30 位）</label><input class="input" type="password" name="newPassword" required minlength="6" maxlength="30"></div>'
            + '<div class="form-group"><label>确认新密码</label><input class="input" type="password" name="confirmPassword" required minlength="6" maxlength="30"></div>'
            + '</div><div class="modal-footer">'
            + '<button type="button" class="btn btn-secondary" onclick="hideModal()">取消</button>'
            + '<button type="submit" class="btn btn-primary">保存</button>'
            + '</div></form>');
        document.getElementById('pwdForm').onsubmit = async function (e) {
            e.preventDefault();
            const f = e.target;
            if (f.newPassword.value !== f.confirmPassword.value) {
                toast('两次输入的新密码不一致', 'error'); return;
            }
            try {
                await api('/api/common/changePassword', {
                    oldPassword: f.oldPassword.value,
                    newPassword: f.newPassword.value
                });
                hideModal();
                toast('密码修改成功');
                f.reset();
            } catch (err) { toast(err.message, 'error'); }
        };
    }

    /** 弹窗展示公告完整正文（管理员、教师、学生通用） */
    async function showNoticeDetail(id, fallback) {
        let n = fallback || null;
        if (!n && id) {
            try {
                n = await api('/api/common/notices?action=detail&id=' + encodeURIComponent(id));
            } catch (e) { toast(e.message, 'error'); return; }
        }
        if (!n) { toast('公告不存在或已下线', 'error'); return; }
        const listHref = (currentProfile && currentProfile.role === 1)
            ? CTX + '/admin/noticeList.html' : CTX + '/common/notice.html?id=' + n.id;
        showModal(
            '<div class="modal-header"><h3>' + esc(n.title) + '</h3>'
            + '<button class="modal-close" onclick="hideModal()">&times;</button></div>'
            + '<div class="modal-body">'
            + '<div class="notice-meta" style="margin-bottom:14px">发布人：' + esc(n.authorName || '系统')
            + ' · 发布时间：' + fmt(n.createTime)
            + (n.status === 0 ? ' · <span class="badge badge-muted">已下线</span>' : '') + '</div>'
            + '<div class="notice-content" style="font-size:14px;line-height:1.9">' + esc(n.content) + '</div>'
            + '</div>'
            + '<div class="modal-footer"><button type="button" class="btn btn-secondary" onclick="hideModal()">关闭</button>'
            + '<a class="btn btn-primary" href="' + listHref + '">查看全部公告</a></div>',
            true);
    }

    async function initPage(title, activeKey, expectedRole) {
        try {
            currentProfile = await api('/api/common/profile');
        } catch (e) { toast('页面初始化失败：' + e.message, 'error'); return null; }
        const role = currentProfile.role;
        if (expectedRole && Number(expectedRole) !== Number(role)) {
            const folder = role === 1 ? 'admin' : (role === 2 ? 'teacher' : 'student');
            location.href = CTX + '/' + folder + '/home.html';
            return null;
        }
        const navs = NAVS[role] || [];
        const sidebar = document.getElementById('sidebar');
        if (sidebar) {
            let html = '<div class="sidebar-brand"><div class="mark">考</div><span>在线考试系统</span></div>';
            html += '<div class="sidebar-section">功能菜单</div><nav class="sidebar-nav">';
            navs.forEach(function (n) {
                if (n.section) {
                    html += '<div class="sidebar-section">' + esc(n.section) + '</div>';
                    return;
                }
                html += '<a class="nav-item' + (n.key === activeKey ? ' active' : '') + '" href="' + CTX + n.href + '">'
                    + '<span class="icon">' + n.icon + '</span><span>' + esc(n.label) + '</span></a>';
            });
            html += '</nav><div class="sidebar-footer">Java Servlet + MySQL<br>B/S 架构教学版 · v3.0</div>';
            sidebar.innerHTML = html;
        }
        const topbar = document.getElementById('topbar');
        if (topbar) {
            const initial = (currentProfile.realName || currentProfile.username || 'U').slice(0, 1);
            topbar.innerHTML = '<div class="topbar-title">' + esc(title) + '</div>'
                + '<div class="topbar-right">'
                + '<span class="badge badge-primary">' + esc(ROLE_NAMES[role] || '用户') + '</span>'
                + '<div class="user-chip"><span class="avatar">' + esc(initial) + '</span>'
                + esc(currentProfile.realName || currentProfile.username) + '</div>'
                + '<button class="btn btn-secondary btn-sm" onclick="openPasswordModal()">修改密码</button>'
                + '<a class="btn btn-ghost btn-sm" href="' + CTX + '/logout">退出</a>'
                + '</div>';
        }
        return currentProfile;
    }

    global.CTX = CTX;
    global.api = api;
    global.apiEnvelope = apiEnvelope;
    global.esc = esc;
    global.fmt = fmt;
    global.nowLocalInput = nowLocalInput;
    global.toast = toast;
    global.initPage = initPage;
    global.getProfile = getProfile;
    global.showModal = showModal;
    global.hideModal = hideModal;
    global.confirmBox = confirmBox;
    global.openPasswordModal = openPasswordModal;
    global.showNoticeDetail = showNoticeDetail;
    global.ROLE_NAMES = ROLE_NAMES;
    global.TYPE_NAMES = { 1: '单选题', 2: '多选题', 3: '判断题', 4: '简答题', 5: '填空题', 6: '编程题' };
    global.typeName = function (t) { return TYPE_NAMES[t] || '未知题型'; };
    global.diffName = function (d) { return { 1: '简单', 2: '中等', 3: '困难' }[d] || '未标注'; };
    global.DISPUTE_NAMES = { 0: '待受理', 1: '处理中', 2: '已通过', 3: '已驳回' };
})(window);
