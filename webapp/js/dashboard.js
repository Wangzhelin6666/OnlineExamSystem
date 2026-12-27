/* 三角色仪表盘公共渲染 */
(async function () {
    const role = Number(document.body.getAttribute('data-role') || 0);
    const profile = await initPage(document.title.split(' - ')[0], 'home', role);
    if (!profile) return;
    const root = document.getElementById('dashboardRoot');
    try {
        const [d, notices] = await Promise.all([api('/api/common/dashboard'), api('/api/common/notices')]);
        const c = d.cards || {};
        const kpi = [];
        if (role === 1) {
            kpi.push(['k1', '◈', '注册用户', c.userCount],
                     ['k2', '✎', '题库试题', c.questionCount],
                     ['k3', '▣', '试卷总数', c.paperCount],
                     ['k4', '◷', '考试场次', c.examCount],
                     ['k5', '⚖', '待处理争议', c.pendingDispute],
                     ['k6', '✓', '待批阅答卷', c.pendingMark]);
        } else if (role === 2) {
            kpi.push(['k1', '✎', '我的试题', c.myQuestionCount],
                     ['k2', '▣', '我的试卷', c.myPaperCount],
                     ['k3', '◷', '发布考试', c.myExamCount],
                     ['k4', '✓', '待批阅答卷', c.myPendingMark],
                     ['k5', '⚖', '待处理争议', c.myPendingDispute],
                     ['k6', '❖', '科目总数', c.subjectCount]);
        } else {
            kpi.push(['k1', '◷', '已交卷考试', c.myExamCount],
                     ['k2', '▦', '我的平均分', c.myAvgScore || 0],
                     ['k3', '⚑', '错题数量', c.myWrongCount],
                     ['k4', '⚖', '我的申诉', c.myDisputeCount],
                     ['k5', '✎', '题库总题数', c.questionCount],
                     ['k6', '◉', '进行中考试', d.examStatus ? (d.examStatus[1] || {}).value : 0]);
        }
        let html = '<div class="banner-gradient"><div><h2>'
            + (role === 3 ? '你好，' + esc(profile.realName || profile.username) + '，欢迎参加在线考试'
                : (role === 1 ? '系统运行总览 · 学情数据看板' : '教学工作台 · 学情数据看板'))
            + '</h2><p>实时汇总题库、考试、成绩与防作弊监控数据 · 数据库连接池 '
            + esc((d.pool || {}).created || 0) + '/' + esc((d.pool || {}).maxSize || 20) + ' 活跃</p></div>'
            + '<div class="btn-group">'
            + (role === 1 ? '<a class="btn btn-light" href="subjectList.html">科目管理</a><a class="btn btn-light" href="monitor.html">考试监控</a>'
                : role === 2 ? '<a class="btn btn-light" href="autoPaper.html">智能组卷</a><a class="btn btn-light" href="analysis.html">考试分析</a>'
                    : '<a class="btn btn-light" href="examList.html">立即考试</a><a class="btn btn-light" href="mistakes.html">错题本</a>')
            + '</div></div>';
        html += '<div class="kpi-grid">' + kpi.map(k =>
            '<div class="kpi-card ' + k[0] + '"><div class="kpi-icon">' + k[1] + '</div><div>'
            + '<div class="kpi-label">' + k[2] + '</div><div class="kpi-value">' + (k[3] == null ? 0 : k[3]) + '</div></div></div>'
        ).join('') + '</div>';

        html += '<div class="chart-grid">'
            + '<div class="card chart-card"><div class="card-header"><h3>考试状态分布</h3></div><div class="card-body" id="chartExamStatus"></div></div>'
            + '<div class="card chart-card"><div class="card-header"><h3>题型分布</h3></div><div class="card-body" id="chartTypes"></div></div>'
            + '<div class="card chart-card"><div class="card-header"><h3>各科目题目数量</h3></div><div class="card-body" id="chartSubjects"></div></div>'
            + '<div class="card chart-card"><div class="card-header"><h3>近 7 天交卷趋势</h3></div><div class="card-body" id="chartTrend"></div></div>'
            + (role !== 3 ? '<div class="card chart-card"><div class="card-header"><h3>各班平均分</h3></div><div class="card-body" id="chartClass"></div></div>' : '')
            + '<div class="card chart-card"><div class="card-header"><h3>高频错题 Top 5</h3></div><div class="card-body" id="chartMistakes"></div></div>'
            + '</div>';

        html += '<div class="chart-grid">'
            + '<div class="card"><div class="card-header"><h3>最近考试</h3><a href="' + (role === 1 ? 'monitor.html' : role === 2 ? 'examList.html' : 'examList.html') + '">查看全部</a></div>'
            + '<div class="card-body"><table class="table"><thead><tr><th>考试名称</th><th>状态</th><th>已交卷</th><th>时间</th></tr></thead><tbody>'
            + (d.recentExams || []).map(e => '<tr><td>' + esc(e.exam_name) + '</td><td>'
                + (e.status === 1 ? '<span class="tag tag-green">进行中</span>' : e.status === 0 ? '<span class="tag tag-blue">未开始</span>' : '<span class="tag tag-gray">已结束</span>')
                + '</td><td>' + esc(e.submitted) + '</td><td>' + fmt(e.start_time) + '</td></tr>').join('')
            + '</tbody></table></div></div>'
            + '<div class="card"><div class="card-header"><h3>待办事项 / 系统公告</h3>'
            + '<a href="' + CTX + (role === 1 ? '/admin/noticeList.html' : '/common/notice.html') + '">查看全部</a></div><div class="card-body">'
            + '<ul class="todo-list">' + (d.todos || []).map(t =>
                '<li><a href="' + CTX + t.href + '">' + esc(t.label) + '</a><span class="todo-count' + (Number(t.count) ? '' : ' zero') + '">' + esc(t.count) + '</span></li>'
            ).join('') + '</ul>'
            + '<div style="border-top:1px solid var(--border);margin:12px 0"></div>'
            + '<ul class="notice-list">' + ((notices || []).length
                ? (notices || []).slice(0, 3).map(n =>
                    '<li style="cursor:pointer" onclick="showNoticeDetail(' + n.id + ')">'
                    + '<div class="notice-title">' + esc(n.title) + '</div>'
                    + '<div class="notice-meta">' + esc(n.authorName || '系统') + ' · ' + fmt(n.createTime) + ' · 点击查看全文</div>'
                    + '<div class="notice-content">' + esc(String(n.content || '').replace(/\s+/g, ' ').slice(0, 80))
                    + (String(n.content || '').length > 80 ? '…' : '') + '</div></li>').join('')
                : '<li class="notice-meta">暂无已发布公告</li>')
            + '</ul></div></div></div>';
        root.innerHTML = html;

        Charts.donut(document.getElementById('chartExamStatus'), (d.examStatus || []).map(x => ({ name: x.name, value: x.value })), { centerLabel: '考试场次' });
        Charts.donut(document.getElementById('chartTypes'), (d.questionTypes || []).map(x => ({ name: typeName(x.type), value: x.cnt })), { centerLabel: '试题总数' });
        Charts.bar(document.getElementById('chartSubjects'), (d.subjectCounts || []).map(x => ({ name: x.name, value: x.cnt })), { color: '#2563eb' });
        Charts.line(document.getElementById('chartTrend'), (d.dailyTrend || []).map(x => ({ name: x.day, value: x.cnt })));
        if (document.getElementById('chartClass')) Charts.bar(document.getElementById('chartClass'), (d.classAvg || []).map(x => ({ name: x.name, value: x.avg_score || 0 })), { color: '#10b981' });
        Charts.bar(document.getElementById('chartMistakes'), (d.topMistakes || []).map(x => ({ name: x.title || x.knowledge, value: x.wrong_count })), { color: '#f59e0b' });
    } catch (e) { toast(e.message, 'error'); }
})();
