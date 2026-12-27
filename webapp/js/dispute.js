/* 成绩争议：学生提交与查看 / 教师与管理员受理处理 */
(async function () {
    const role = Number(document.body.getAttribute('data-role') || 3);
    const folder = role === 1 ? 'admin' : role === 2 ? 'teacher' : 'student';
    await initPage('成绩争议', 'dispute', role);
    const apiPath = '/api/' + folder + '/disputes';
    const canHandle = role !== 3;

    if (!canHandle) {
        document.getElementById('studentPanel').style.display = '';
        const exams = await api('/api/student/exams');
        document.getElementById('examSel').innerHTML = '<option value="">选择考试</option>'
            + exams.filter(e => e.submitStatus === 1).map(e => '<option value="' + e.id + '">' + esc(e.examName) + '</option>').join('');
        const qExam = new URLSearchParams(location.search).get('examId');
        if (qExam) document.getElementById('examSel').value = qExam;

        async function loadQuestions() {
            const examId = document.getElementById('examSel').value;
            const sel = document.getElementById('answerSel');
            if (!examId) { sel.innerHTML = '<option value="">整卷申诉（不针对具体题目）</option>'; return; }
            try {
                const d = await api('/api/student/scores', { action: 'detail', examId: examId }, 'GET');
                sel.innerHTML = '<option value="">整卷申诉（不针对具体题目）</option>'
                    + (d.answers || []).map((a, i) => '<option value="' + a.answerId + '">'
                        + '第' + (i + 1) + '题 [' + (typeName(a.questionType) || '试题') + '] '
                        + esc(String(a.title || '').substring(0, 18)) + (a.title && a.title.length > 18 ? '…' : '')
                        + '（得分 ' + (a.scoreGot === null ? '待批阅' : a.scoreGot) + '）</option>').join('');
            } catch (e) { sel.innerHTML = '<option value="">整卷申诉（不针对具体题目）</option>'; }
        }
        document.getElementById('examSel').onchange = loadQuestions;
        await loadQuestions();

        document.getElementById('submitForm').onsubmit = async function (e) {
            e.preventDefault();
            const f = e.target;
            try {
                await api('/api/student/disputes', {
                    examId: f.examId.value, answerId: f.answerId ? f.answerId.value : '',
                    reason: f.reason.value, action: 'submit'
                });
                toast('申诉已提交'); f.reset(); load();
            } catch (err) { toast(err.message, 'error'); }
        };
    } else {
        document.getElementById('filterBar').style.display = '';
        document.getElementById('statusSel').onchange = load;
    }

    async function load() {
        const params = canHandle && document.getElementById('statusSel').value
            ? { status: document.getElementById('statusSel').value } : {};
        const list = await api(apiPath, params, 'GET');
        document.getElementById('list').innerHTML = list.length ? list.map(d =>
            '<div class="dispute-card"><div class="d-head"><div><b>' + esc(d.exam_name) + '</b> · '
            + (canHandle ? esc(d.real_name || d.username) + ' (' + esc(d.class_name || '-') + ')' : esc(d.exam_name))
            + ' · ' + fmt(d.create_time) + '</div>'
            + '<span class="tag ' + (d.status === 2 ? 'tag-green' : d.status === 3 ? 'tag-red' : d.status === 1 ? 'tag-blue' : 'tag-orange') + '">'
            + DISPUTE_NAMES[d.status] + '</span></div>'
            + (d.question_title ? '<div style="font-size:12px;color:var(--muted);margin-bottom:6px">关联题目：' + esc(d.question_title) + '</div>' : '')
            + '<div class="d-reason">申诉理由：' + esc(d.reason) + '</div>'
            + (d.teacher_reply ? '<div class="d-reply">处理意见：' + esc(d.teacher_reply)
                + (d.new_score != null ? '（调整为 ' + d.new_score + ' 分）' : '') + '</div>' : '')
                + (canHandle && d.status !== 2 && d.status !== 3
                ? '<div style="margin-top:10px;display:flex;gap:8px;align-items:center;flex-wrap:wrap">'
                + (d.answer_id ? '' : '<div style="width:100%;font-size:12px;color:var(--muted)">该申诉未关联具体题目，填写的调整得分将直接作为该生本场考试总分。</div>')
                + '<input class="input" style="width:220px" placeholder="处理意见" id="reply_' + d.id + '">'
                + '<input class="input" type="number" step="0.5" style="width:110px" placeholder="' + (d.answer_id ? '调整该题得分' : '调整总得分') + '" id="score_' + d.id + '">'
                + '<button class="btn btn-success btn-sm" onclick="handle(' + d.id + ',2)">通过并改分</button>'
                + '<button class="btn btn-danger btn-sm" onclick="handle(' + d.id + ',3)">驳回</button></div>' : '')
            + '</div>').join('') : '<div class="empty">暂无争议记录</div>';
    }
    window.handle = async function (id, status) {
        const reply = (document.getElementById('reply_' + id) || {}).value || '';
        const score = (document.getElementById('score_' + id) || {}).value || '';
        if (status === 2 && !score) { toast('通过申诉时请填写调整后的得分', 'error'); return; }
        if (!await confirmBox(status === 2 ? '确认通过申诉并更新学生成绩？' : '确认驳回该申诉？')) return;
        try {
            await api(apiPath, { action: 'handle', id: id, status: status, reply: reply, newScore: score });
            toast('处理完成'); load();
        } catch (e) { toast(e.message, 'error'); }
    };
    await load();
})();
