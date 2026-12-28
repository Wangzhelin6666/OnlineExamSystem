/* 考试监控公共逻辑（管理员只读 / 教师可强制交卷） */
(async function () {
    const role = Number(document.body.getAttribute('data-role') || 2);
    const isAdmin = role === 1;
    await initPage('考试监控', 'monitor', role);
    const apiExam = '/api/' + (isAdmin ? 'admin' : 'teacher') + '/exams';
    const apiMonitor = '/api/' + (isAdmin ? 'admin' : 'teacher') + '/monitor';
    let exams = [];
    try {
        exams = isAdmin ? await api('/api/admin/exams') : await api('/api/teacher/exams');
    } catch (e) { toast(e.message, 'error'); return; }
    const sel = document.getElementById('examSelect');
    sel.innerHTML = exams.map(e => '<option value="' + e.id + '">' + esc(e.examName) + '</option>').join('');
    const params = new URLSearchParams(location.search);
    if (params.get('examId') && exams.some(e => String(e.id) === params.get('examId'))) sel.value = params.get('examId');

    async function load() {
        const examId = Number(sel.value);
        const d = await api(apiMonitor, { examId: examId }, 'GET');
        const s = d.summary || {};
        const ex = d.exam || {};
        document.getElementById('summary').innerHTML = [
            ['k1', '◈', '参与人数', s.total || 0],
            ['k2', '✓', '已交卷', s.submitted || 0],
            ['k3', '✎', '答题中', s.answering || 0],
            ['k4', '⚑', '违规记录', s.violations || 0],
            ['k5', '⚡', '自动交卷', s.auto_submitted || 0],
            ['k6', '◷', '连接池', (d.pool || {}).created + '/' + (d.pool || {}).maxSize]
        ].map(k => '<div class="kpi-card ' + k[0] + '"><div class="kpi-icon">' + k[1] + '</div><div>'
            + '<div class="kpi-label">' + k[2] + '</div><div class="kpi-value">' + k[3] + '</div></div></div>').join('');
        document.getElementById('examMeta').textContent = ex.exam_name
            + ' · 防作弊：' + (ex.anti_cheat === 1 ? '开启（上限 ' + ex.max_violations + ' 次）' : '关闭')
            + ' · 时长 ' + (ex.time_limit || 30) + ' 分钟 · 题量 ' + (ex.question_count || 0);

        document.getElementById('studentBody').innerHTML = (d.students || []).length ? d.students.map(st => {
            const answered = Number(st.answered_count || 0), total = Number(st.question_count || 0);
            const pct = total ? Math.round(answered * 100 / total) : 0;
            return '<tr><td>' + esc(st.username) + '</td><td>' + esc(st.real_name || '-') + '</td><td>' + esc(st.class_name || '-') + '</td>'
                + '<td><div class="progress-track" style="width:110px"><div class="progress-fill' + (pct >= 80 ? ' warn' : '') + '" style="width:' + pct + '%"></div></div>'
                + '<small>' + answered + '/' + total + '</small></td>'
                + '<td>' + (st.submit_status === 1 ? '<span class="tag tag-green">已交卷</span>' : st.start_answer_time ? '<span class="tag tag-blue">答题中</span>' : '<span class="tag tag-gray">未进入</span>') + '</td>'
                + '<td>' + (st.violation_count ? '<span class="violation-badge">' + st.violation_count + '</span>' : '0') + '</td>'
                + '<td>' + (st.total_score == null ? '-' : st.total_score) + '</td>'
                + '<td>' + (st.auto_submitted === 1 ? '<span class="tag tag-orange">自动</span>' : '-') + '</td>'
                + '<td id="proctorCell_' + st.student_id + '">-</td>'
                + '<td>' + (st.submit_status !== 1 && !isAdmin
                    ? '<button class="btn btn-danger btn-sm" onclick="forceSubmit(' + examId + ',' + st.student_id + ')">强制交卷</button>' : '-') + '</td></tr>';
        }).join('') : '<tr><td colspan="10" class="empty">暂无作答数据</td></tr>';

        document.getElementById('violationBody').innerHTML = (d.violations || []).length ? d.violations.map(v =>
            '<tr><td>' + fmt(v.create_time) + '</td><td>' + esc(v.username) + ' ' + esc(v.real_name || '') + '</td>'
            + '<td><span class="tag tag-red">' + esc(v.violation_type) + '</span></td><td>' + esc(v.detail || '-') + '</td></tr>'
        ).join('') : '<tr><td colspan="4" class="empty">暂无违规记录</td></tr>';
        if (window.MonitorProctor) MonitorProctor.renderStudentCells();
    }
    window.forceSubmit = async function (examId, studentId) {
        if (!await confirmBox('确认强制该学生交卷？学生端将立即锁定答题，按当前已保存答案自动判分。')) return;
        try {
            await api('/api/teacher/forceSubmit', { examId: examId, studentId: studentId });
            toast('已强制交卷，学生端答题已锁定');
            load();
            if (window.MonitorProctor) MonitorProctor.refresh();
        }
        catch (e) { toast(e.message, 'error'); }
    };
    sel.onchange = function () {
        if (window.MonitorProctor) MonitorProctor.setExam(Number(sel.value));
        load();
    };
    document.getElementById('refreshBtn').onclick = function () {
        if (window.MonitorProctor) MonitorProctor.refresh();
        load();
    };
    await load();
    setInterval(load, 15000);
})();
