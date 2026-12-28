package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.entity.Exam;
import com.exam.entity.User;
import com.exam.util.AdmissionService;
import com.exam.util.ArchiveService;
import com.exam.util.AsyncTaskEngine;
import com.exam.util.DBUtil;
import com.exam.util.ExamCache;
import com.exam.util.LogUtil;
import com.exam.util.Observability;
import com.exam.util.RuntimeConfig;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 运维与可观测性统一入口：
 * 监控告警、无状态节点与弹性预案、缓存与异步队列、模拟压测演练、
 * 灰度/考试隔离、历史归档、全链路审计与隐私合规、数据中台评价。
 */
@WebServlet({"/api/admin/observability", "/api/admin/runtimeConfig", "/api/admin/cache",
        "/api/admin/asyncTasks", "/api/admin/loadtest", "/api/admin/archive", "/api/admin/audit",
        "/api/admin/compliance", "/api/admin/alerts", "/api/admin/dataHub", "/api/admin/dataHub/report"})
public class ObservabilityServlet extends BaseServlet {
    private final ExamDao examDao = new ExamDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getServletPath();
        if ("/api/admin/asyncTasks".equals(path)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("stats", AsyncTaskEngine.getInstance().stats());
            m.put("tasks", AsyncTaskEngine.recentTasks(40));
            ok(resp, m); return;
        }
        if ("/api/admin/archive".equals(path)) {
            ok(resp, queryMaps("SELECT id,exam_id,exam_name,student_count,answer_count,archive_size,storage_tier,create_time "
                    + "FROM exam_archive ORDER BY id DESC")); return;
        }
        if ("/api/admin/audit".equals(path)) { audit(req, resp); return; }
        if ("/api/admin/compliance".equals(path)) { compliance(req, resp); return; }
        if ("/api/admin/dataHub".equals(path)) { dataHub(req, resp); return; }
        if ("/api/admin/dataHub/report".equals(path)) { dataHubReport(req, resp); return; }
        if ("/api/admin/observability".equals(path)) {
            Map<String, Object> m = Observability.getInstance().snapshot();
            m.put("nodes", queryMaps("SELECT * FROM exam_cluster_node ORDER BY last_heartbeat DESC"));
            m.put("loadtests", queryMaps("SELECT * FROM exam_loadtest_record ORDER BY id DESC LIMIT 12"));
            m.put("archives", queryMaps("SELECT id,exam_id,exam_name,student_count,answer_count,archive_size,create_time "
                    + "FROM exam_archive ORDER BY id DESC LIMIT 10"));
            m.put("policies", queryMaps("SELECT * FROM exam_compliance_policy ORDER BY id"));
            m.put("tasks", AsyncTaskEngine.recentTasks(12));
            ok(resp, m); return;
        }
        fail(resp, "未知查询接口", 404);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        String path = req.getServletPath();
        User op = currentUser(req);
        String action = param(req, "action", "");
        if ("/api/admin/runtimeConfig".equals(path)) {
            String key = param(req, "key", "");
            String value = param(req, "value", "");
            if (key.isEmpty()) { fail(resp, "缺少配置键"); return; }
            if (!param(req, "force", "").equals("1") && RuntimeConfig.isOn("exam_freeze")
                    && !"exam_freeze".equals(key)) {
                fail(resp, "考试隔离期间仅允许调整考试冻结开关", 423); return;
            }
            RuntimeConfig.set(key, value, op.getId());
            LogUtil.record(req, op, "运行时配置", key + "=" + value);
            ok(resp, "配置已生效", null); return;
        }
        if ("/api/admin/cache".equals(path)) {
            if ("clear".equals(action)) {
                ExamCache.getInstance().clear();
                ok(resp, "缓存已清空", ExamCache.getInstance().stats()); return;
            }
            int examId = intParam(req, "examId", 0);
            if ("invalidate".equals(action) && examId > 0) {
                ExamCache.getInstance().invalidate("exam:meta:" + examId);
                ExamCache.getInstance().invalidate("paper:questions:" + examId);
                ok(resp, "相关缓存已失效", ExamCache.getInstance().stats()); return;
            }
            if (examId > 0) AsyncTaskEngine.getInstance().warmupExam(examId);
            else for (Exam e : examDao.findAll()) AsyncTaskEngine.getInstance().warmupExam(e.getId());
            ExamCache.getInstance().markWarmup();
            LogUtil.record(req, op, "热点预热", examId > 0 ? "考试 " + examId : "全部考试");
            ok(resp, "试卷与考生热点数据预热完成", ExamCache.getInstance().stats()); return;
        }
        if ("/api/admin/asyncTasks".equals(path)) {
            if ("retry".equals(action)) {
                long id = Long.parseLong(param(req, "taskId", "0"));
                if (AsyncTaskEngine.getInstance().retryTask(id)) ok(resp, "任务已重新入队", null);
                else fail(resp, "仅失败任务可重试", 400);
                return;
            }
            String type = param(req, "taskType", "PAPER_WARMUP");
            int examId = intParam(req, "examId", 0);
            boolean queued = AsyncTaskEngine.getInstance().enqueue(type, examId > 0 ? examId : null, null,
                    null, type + ":" + examId + ":" + System.currentTimeMillis());
            ok(resp, queued ? "任务已入队" : "任务队列未启用或已存在相同幂等任务", AsyncTaskEngine.getInstance().stats());
            return;
        }
        if ("/api/admin/loadtest".equals(path)) { loadtest(req, resp); return; }
        if ("/api/admin/archive".equals(path)) {
            int examId = intParam(req, "examId", 0);
            if (examId <= 0) { fail(resp, "请选择要归档的已结束考试", 400); return; }
            try {
                Map<String, Object> r = ArchiveService.archiveExam(examId);
                LogUtil.record(req, op, "历史答卷归档", "考试 " + examId + "，答题 " + r.get("answerCount") + " 条");
                ok(resp, "归档完成", r);
            } catch (Exception e) {
                fail(resp, e.getMessage(), 400);
            }
            return;
        }
        if ("/api/admin/audit".equals(path)) { auditAction(req, resp); return; }
        if ("/api/admin/compliance".equals(path)) { complianceAction(req, resp); return; }
        if ("/api/admin/alerts".equals(path)) {
            int id = intParam(req, "alertId", 0);
            try (Connection conn = DBUtil.getConn();
                 PreparedStatement ps = conn.prepareStatement(
                         "UPDATE exam_alert SET status=1,resolve_time=NOW() WHERE id=?")) {
                ps.setInt(1, id); ps.executeUpdate();
                ok(resp, "告警已处理", null);
            } catch (Exception e) { fail(resp, "处理失败", 500); }
            return;
        }
        fail(resp, "未知操作：" + action, 400);
    }

    /** 全链路审计复核：考前核验 → 考中留痕 → 考后交卷/争议 → 人工裁定 */
    private void audit(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int examId = intParam(req, "examId", 0);
        int studentId = intParam(req, "studentId", 0);
        if (examId <= 0 || studentId <= 0) { fail(resp, "请选择考试与考生", 400); return; }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("candidate", queryMaps(
                "SELECT c.*, u.username,u.real_name,s.site_name FROM exam_candidate c "
                + "JOIN user u ON c.student_id=u.id LEFT JOIN exam_site s ON c.site_id=s.id "
                + "WHERE c.exam_id=? AND c.student_id=?", examId, studentId));
        data.put("score", queryMaps(
                "SELECT s.*,u.real_name FROM student_exam_score s JOIN user u ON s.student_id=u.id "
                + "WHERE s.exam_id=? AND s.student_id=?", examId, studentId));
        data.put("timeline", queryMaps(
                "SELECT a.id,a.event_type,a.source,a.risk_level,a.action,a.device_fp,a.ip,a.detail,a.create_time "
                + "FROM exam_audit_event a WHERE a.exam_id=? AND a.student_id=? ORDER BY a.id DESC LIMIT 200",
                examId, studentId));
        data.put("violations", queryMaps(
                "SELECT * FROM exam_violation WHERE exam_id=? AND student_id=? ORDER BY id DESC", examId, studentId));
        data.put("disputes", queryMaps(
                "SELECT d.*,u.real_name AS handler_name FROM exam_dispute d "
                + "LEFT JOIN user u ON d.handle_teacher_id=u.id WHERE d.exam_id=? AND d.student_id=? ORDER BY d.id DESC",
                examId, studentId));
        data.put("answerEvents", queryMaps(
                "SELECT question_id,MAX(seq) AS max_seq,COUNT(*) AS edits FROM exam_answer_event "
                + "WHERE exam_id=? AND student_id=? GROUP BY question_id ORDER BY question_id", examId, studentId));
        data.put("risk", AdmissionService.risk(examId, studentId));
        data.put("policyNote", "服务端规则评分（AdmissionService.risk：违规/心跳缺口/设备切换加权）仅生成风险预警，最终违规认定与成绩处置须由考务人员人工复核确认");
        // 隐私合规：记录本次敏感数据访问
        LogUtil.record(req, currentUser(req), "审计数据访问",
                "查看考试 " + examId + " 考生 " + studentId + " 的全链路留痕（脱敏展示）");
        ok(resp, data);
    }

    private void auditAction(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int examId = intParam(req, "examId", 0);
        int studentId = intParam(req, "studentId", 0);
        String conclusion = param(req, "conclusion", "");
        if (examId <= 0 || studentId <= 0 || conclusion.isEmpty()) { fail(resp, "参数不完整", 400); return; }
        User op = currentUser(req);
        AdmissionService.audit(examId, studentId, "MANUAL_REVIEW_CONCLUSION", "SERVER", 0, "LOG",
                null, LogUtil.clientIp(req), "人工复核结论（" + op.getRealName() + "）：" + conclusion);
        com.exam.util.PrivacyAuditChain.append(examId, studentId, op.getRealName(), "管理员",
                LogUtil.clientIp(req), null, "MANUAL_REVIEW_CONCLUSION", "REVIEW",
                "EXAM:" + examId + "/STU:" + studentId, "疑似异常预警", conclusion, "SUCCESS", 0, null);
        LogUtil.record(req, op, "人工复核裁定", "考试 " + examId + " 考生 " + studentId + "：" + conclusion);
        ok(resp, "人工复核结论已归档", null);
    }

    private void compliance(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("policies", queryMaps("SELECT * FROM exam_compliance_policy ORDER BY id"));
        data.put("accessLogs", queryMaps(
                "SELECT id,username,operation,content,ip,create_time FROM sys_log "
                + "WHERE operation LIKE '%审计%' OR operation LIKE '%离线应急包%' ORDER BY id DESC LIMIT 30"));
        ok(resp, data);
    }

    private void complianceAction(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User op = currentUser(req);
        String key = param(req, "policyKey", "");
        String action = param(req, "action", "save");
        if ("accessLog".equals(action)) {
            LogUtil.record(req, op, "合规策略访问", "查阅考生隐私与音视频留存策略：" + key);
            ok(resp, "访问已记入合规审计日志", null); return;
        }
        int retention = Math.max(0, Math.min(3650, intParam(req, "retentionDays", 180)));
        String scope = param(req, "captureScope", "");
        String mask = param(req, "maskLevel", "部分脱敏");
        String consent = param(req, "consentText", "");
        int enabled = intParam(req, "enabled", 1);
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE exam_compliance_policy SET capture_scope=?,retention_days=?,mask_level=?,"
                     + "consent_text=?,enabled=? WHERE policy_key=?")) {
            ps.setString(1, scope); ps.setInt(2, retention); ps.setString(3, mask);
            ps.setString(4, consent); ps.setInt(5, enabled); ps.setString(6, key);
            int n = ps.executeUpdate();
            LogUtil.record(req, op, "合规策略调整", key + "，留存 " + retention + " 天，脱敏 " + mask);
            if (n > 0) ok(resp, "策略已更新", null); else fail(resp, "策略不存在", 404);
        } catch (Exception e) { fail(resp, "更新失败", 500); }
    }

    /** 单机读链路模拟压测（非十万级实测）：真实并发执行缓存+考试查询链路 */
    private void loadtest(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User op = currentUser(req);
        String scenario = param(req, "scenario", "OPEN_BURST");
        int users = Math.max(1, Math.min(100, intParam(req, "users", 20)));
        int loops = Math.max(1, Math.min(20, intParam(req, "loops", 5)));
        Exam exam = examDao.findById(intParam(req, "examId", 1));
        if (exam == null) { fail(resp, "压测目标考试不存在", 404); return; }
        int paperId = exam.getPaperId();
        final AtomicInteger successes = new AtomicInteger();
        final AtomicInteger errors = new AtomicInteger();
        final List<Integer> latencies = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch latch = new CountDownLatch(users);
        long t0 = System.currentTimeMillis();
        for (int u = 0; u < users; u++) {
            final int uid = u;
            new Thread(() -> {
                try {
                    for (int i = 0; i < loops; i++) {
                        long s = System.currentTimeMillis();
                        try {
                            Exam e = examDao.findById(exam.getId());
                            @SuppressWarnings("unchecked")
                            List<?> pq = ExamCache.getInstance().get("paper:questions:" + paperId);
                            if (pq == null) {
                                pq = new com.exam.dao.PaperDao().findQuestionsByPaperId(paperId);
                                ExamCache.getInstance().put("paper:questions:" + paperId, pq, 300_000L);
                            }
                            AdmissionService.risk(exam.getId(), 3 + (uid % 6));
                            if (e == null || pq.isEmpty()) errors.incrementAndGet();
                            else successes.incrementAndGet();
                        } catch (Exception ex) {
                            errors.incrementAndGet();
                        }
                        latencies.add((int) (System.currentTimeMillis() - s));
                    }
                } finally {
                    latch.countDown();
                }
            }, "loadtest-" + u).start();
        }
        try { latch.await(); } catch (InterruptedException ignored) {}
        long duration = Math.max(1, System.currentTimeMillis() - t0);
        Collections.sort(latencies);
        int n = latencies.size();
        int p50 = n == 0 ? 0 : latencies.get((int) Math.round((n - 1) * 0.50D));
        int p95 = n == 0 ? 0 : latencies.get((int) Math.round((n - 1) * 0.95D));
        int p99 = n == 0 ? 0 : latencies.get((int) Math.round((n - 1) * 0.99D));
        double tps = Math.round(n * 1000.0 / duration * 10) / 10.0;
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO exam_loadtest_record(scenario,users,duration_ms,requests,successes,errors,tps,p50_ms,p95_ms,p99_ms,operator_id) "
                     + "VALUES(?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, scenario); ps.setInt(2, users); ps.setLong(3, duration);
            ps.setInt(4, n); ps.setInt(5, successes.get()); ps.setInt(6, errors.get());
            ps.setDouble(7, tps); ps.setInt(8, p50); ps.setInt(9, p95); ps.setInt(10, p99);
            ps.setInt(11, op.getId());
            ps.executeUpdate();
        } catch (Exception e) { e.printStackTrace(); }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scenario", scenario);
        result.put("users", users);
        result.put("loopsPerUser", loops);
        result.put("durationMs", duration);
        result.put("requests", n);
        result.put("successes", successes.get());
        result.put("errors", errors.get());
        result.put("tps", tps);
        result.put("p50Ms", p50); result.put("p95Ms", p95); result.put("p99Ms", p99);
        result.put("limitation", "单机模拟压测（开考读链路），非万人级生产实测；全链路 1.5–2 倍峰值压测需在独立演练环境执行");
        LogUtil.record(req, op, "模拟压测演练", scenario + " 并发 " + users + "，TPS " + tps + "，P95 " + p95 + "ms");
        ok(resp, result);
    }

    /** 考试数据中台：长期信效度、题库质量迭代与教学改进建议 */
    private void dataHub(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("overview", queryMaps(
                "SELECT (SELECT COUNT(*) FROM exam) AS exams,"
                + "(SELECT COUNT(*) FROM question) AS questions,"
                + "(SELECT COUNT(*) FROM user WHERE role=3) AS students,"
                + "(SELECT COUNT(*) FROM student_exam_score WHERE submit_status=1) AS submitted,"
                + "(SELECT COUNT(*) FROM exam_answer_event) AS answer_events,"
                + "(SELECT COUNT(*) FROM exam_audit_event) AS audit_events,"
                + "(SELECT COUNT(*) FROM exam_archive) AS archives"));
        data.put("subjects", queryMaps(
                "SELECT s.subject_name,COUNT(DISTINCT q.id) AS questions,"
                + "COUNT(DISTINCT e.id) AS exams,ROUND(AVG(sc.total_score),2) AS avg_score "
                + "FROM subject s LEFT JOIN question q ON q.subject_id=s.id "
                + "LEFT JOIN exam e ON e.subject_id=s.id "
                + "LEFT JOIN student_exam_score sc ON sc.exam_id=e.id AND sc.submit_status=1 "
                + "GROUP BY s.id ORDER BY s.id"));
        data.put("knowledge", queryMaps(
                "SELECT COALESCE(q.knowledge,q.chapter,'未分类') AS knowledge,COUNT(a.id) AS attempts,"
                + "ROUND(AVG(a.is_right)*100,1) AS mastery_rate "
                + "FROM student_exam_answer a JOIN question q ON a.question_id=q.id "
                + "WHERE a.is_right IS NOT NULL GROUP BY knowledge ORDER BY mastery_rate ASC"));
        data.put("examTrend", queryMaps(
                "SELECT e.id,e.exam_name,e.start_time,COUNT(sc.id) AS submitted,"
                + "ROUND(AVG(sc.total_score),2) AS avg_score,"
                + "MAX(p.total_score) AS full_score "
                + "FROM exam e LEFT JOIN student_exam_score sc ON sc.exam_id=e.id AND sc.submit_status=1 "
                + "LEFT JOIN paper p ON e.paper_id=p.id GROUP BY e.id ORDER BY e.id DESC LIMIT 12"));
        data.put("reliability", reliability());
        data.put("suggestions", new String[]{
                "对掌握率低于 60% 的知识点增加专题练习与讲解视频，并在题库补充不同认知层级试题",
                "针对区分度 D<0.15 的题目组织教师复核选项干扰项，结合质量重算迭代题库",
                "将考试事件流与服务端留痕纳入长期教学诊断，形成「报名—作答—评价—改进」闭环",
                "历史考试完成后按周期执行冷归档，保持在线热表轻量与查询性能"
        });
        ok(resp, data);
    }

    private Map<String, Object> reliability() {
        // Cronbach α 近似：基于最近一场已有多人作答的考试客观题 0/1 矩阵
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("alpha", null);
        m.put("sampleSize", 0);
        m.put("note", "样本不足，暂不计算信度系数");
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT student_id,question_id,is_right FROM student_exam_answer "
                     + "WHERE exam_id=(SELECT exam_id FROM student_exam_score WHERE submit_status=1 "
                     + "GROUP BY exam_id ORDER BY COUNT(*) DESC LIMIT 1) AND is_right IS NOT NULL")) {
            ResultSet rs = ps.executeQuery();
            Map<Integer, Map<Integer, Integer>> mat = new LinkedHashMap<>();
            Map<Integer, Double> qMeans = new LinkedHashMap<>();
            while (rs.next()) {
                int sid = rs.getInt("student_id"), qid = rs.getInt("question_id");
                int v = rs.getInt("is_right");
                mat.computeIfAbsent(sid, k -> new LinkedHashMap<>()).put(qid, v);
                qMeans.merge(qid, (double) v, Double::sum);
            }
            if (mat.size() >= 3 && qMeans.size() >= 2) {
                int n = mat.size(), k = qMeans.size();
                for (Map.Entry<Integer, Double> e : qMeans.entrySet()) e.setValue(e.getValue() / n);
                double sumItemVar = 0;
                for (double mean : qMeans.values()) sumItemVar += mean * (1 - mean);
                double sumTotalVar = 0;
                for (Map<Integer, Integer> row : mat.values()) {
                    double total = 0;
                    for (Integer qid : qMeans.keySet()) total += row.getOrDefault(qid, 0);
                    // 用每行总分近似均值
                    sumTotalVar += total * total;
                }
                double meanTotal = sumTotalVar / n;
                double varTotal = sumTotalVar / n - meanTotal * meanTotal;
                double alpha = varTotal <= 0 ? 0 : (k / (k - 1.0)) * (1 - sumItemVar / varTotal);
                m.put("alpha", Math.round(alpha * 1000.0) / 1000.0);
                m.put("sampleSize", n);
                m.put("itemCount", k);
                m.put("note", "Cronbach α 近似（0-1 客观题矩阵），>0.7 表示内部一致性较好");
            }
        } catch (Exception ignored) {}
        return m;
    }

    private void dataHubReport(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        List<Map<String, Object>> knowledge = queryMaps(
                "SELECT COALESCE(q.knowledge,q.chapter,'未分类') AS knowledge,COUNT(a.id) AS attempts,"
                + "ROUND(AVG(a.is_right)*100,1) AS mastery_rate "
                + "FROM student_exam_answer a JOIN question q ON a.question_id=q.id "
                + "WHERE a.is_right IS NOT NULL GROUP BY knowledge ORDER BY mastery_rate ASC");
        StringBuilder rows = new StringBuilder();
        for (Map<String, Object> r : knowledge) {
            double rate = r.get("mastery_rate") == null ? 0 : ((Number) r.get("mastery_rate")).doubleValue();
            int bar = (int) Math.round(rate * 2.4);
            rows.append("<tr><td>").append(esc(String.valueOf(r.get("knowledge"))))
                    .append("</td><td>").append(r.get("attempts"))
                    .append("</td><td><div class='bar'><span style='width:").append(bar)
                    .append("px;background:").append(rate < 60 ? "#ef4444" : "#2563eb").append("'></span></div>")
                    .append(rate).append("%</td></tr>");
        }
        resp.setContentType("text/html;charset=UTF-8");
        PrintWriter out = resp.getWriter();
        out.println("<!DOCTYPE html><html lang='zh-CN'><head><meta charset='UTF-8'>"
                + "<title>考试数据中台 · 长期评价报告</title><style>"
                + "body{font-family:'Microsoft YaHei',sans-serif;max-width:900px;margin:30px auto;color:#1e293b;padding:0 20px}"
                + "h1{color:#0f172a;border-bottom:3px solid #2563eb;padding-bottom:10px}"
                + "table{width:100%;border-collapse:collapse;margin:18px 0;font-size:14px}"
                + "th,td{border:1px solid #e2e8f0;padding:8px 10px;text-align:left}"
                + "th{background:#eff6ff}.bar{display:inline-block;width:240px;height:10px;background:#f1f5f9;border-radius:5px;margin-right:8px}"
                + ".bar span{display:block;height:100%;border-radius:5px}.card{background:#f8fafc;border-left:4px solid #2563eb;padding:12px 16px;margin:16px 0}"
                + "@media print{button{display:none}}</style></head><body>"
                + "<h1>考试数据中台 · 长期评价与教学改进报告</h1>"
                + "<p>本报告由在线考试系统 v3 自动汇总，覆盖报名、作答、评价与题库迭代全链路数据，用于课程设计架构展示与教学诊断。</p>"
                + "<div class='card'><b>分析边界：</b>系统定位为「面向超大型场景的架构设计与模拟」，"
                + "本报告基于本机演示数据生成，不代表万人级生产实测结果；AI/规则风险仅作预警，最终判定由人工复核。</div>"
                + "<h2>一、知识点掌握度热力分析</h2>"
                + "<table><tr><th>知识点</th><th>作答次数</th><th>掌握率</th></tr>" + rows + "</table>"
                + "<h2>二、数据治理与教学改进建议</h2><ul>"
                + "<li>对掌握率低于 60% 的知识点安排专题教学与分层作业；</li>"
                + "<li>定期重算题目难度系数 P 与区分度 D，淘汰或改写低质量试题；</li>"
                + "<li>对已结束考试执行分层归档，保持在线查询轻量化；</li>"
                + "<li>严格按合规策略控制音视频与操作留痕的采集范围、留存周期与访问权限。</li></ul>"
                + "<button onclick='window.print()'>打印 / 导出 PDF</button></body></html>");
    }

    private String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private List<Map<String, Object>> queryMaps(String sql, Object... args) {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBUtil.getConn(); PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ResultSet rs = ps.executeQuery();
            java.sql.ResultSetMetaData md = rs.getMetaData();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int c = 1; c <= md.getColumnCount(); c++) row.put(md.getColumnLabel(c), rs.getObject(c));
                list.add(row);
            }
        } catch (Exception e) { e.printStackTrace(); }
        return list;
    }
}
