package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.dao.ScoreDao;
import com.exam.dao.UserDao;
import com.exam.entity.Exam;
import com.exam.entity.User;
import com.exam.util.AsyncTaskEngine;
import com.exam.util.DBUtil;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 考前资格校验、错峰批次与身份/环境核验（教师/管理员） */
@WebServlet({"/api/teacher/candidates", "/api/admin/candidates", "/api/teacher/candidate/verify"})
public class CandidateServlet extends BaseServlet {
    private final ExamDao examDao = new ExamDao();
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User user = currentUser(req);
        boolean admin = "/api/admin/candidates".equals(req.getServletPath());
        int examId = intParam(req, "examId", 0);
        if (examId <= 0) { fail(resp, "缺少考试编号", 400); return; }
        Exam exam = examDao.findById(examId);
        if (exam == null) { fail(resp, "考试不存在", 404); return; }
        if (!admin && !scoreDao.isExamOwnedByTeacher(examId, user.getId())) {
            fail(resp, "无权查看该考试考生", 403); return;
        }
        List<Map<String, Object>> list = new ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "SELECT c.*, u.username, u.real_name, cl.class_name, s.site_name, s.city, "
                    + "sc.total_score, sc.submit_status, sc.risk_score, sc.risk_level, "
                    + "(SELECT COUNT(*) FROM exam_violation v WHERE v.exam_id=c.exam_id AND v.student_id=c.student_id) AS violations, "
                    + "(SELECT COUNT(*) FROM exam_audit_event a WHERE a.exam_id=c.exam_id AND a.student_id=c.student_id) AS audit_events "
                    + "FROM exam_candidate c JOIN user u ON c.student_id=u.id "
                    + "LEFT JOIN `class` cl ON u.class_id=cl.id "
                    + "LEFT JOIN exam_site s ON c.site_id=s.id "
                    + "LEFT JOIN student_exam_score sc ON sc.exam_id=c.exam_id AND sc.student_id=c.student_id "
                    + "WHERE c.exam_id=? ORDER BY c.batch_no, c.student_id");
            pst.setInt(1, examId);
            rs = pst.executeQuery();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", rs.getInt("id"));
                m.put("examId", rs.getInt("exam_id"));
                m.put("studentId", rs.getInt("student_id"));
                m.put("username", rs.getString("username"));
                m.put("realName", rs.getString("real_name"));
                m.put("className", rs.getString("class_name"));
                m.put("siteId", rs.getObject("site_id"));
                m.put("siteName", rs.getString("site_name"));
                m.put("city", rs.getString("city"));
                m.put("batchNo", rs.getInt("batch_no"));
                m.put("admitOffsetSec", rs.getInt("admit_offset_sec"));
                m.put("eligible", rs.getInt("eligible"));
                m.put("verifyStatus", rs.getInt("verify_status"));
                m.put("verifyMethod", rs.getString("verify_method"));
                m.put("verifyTime", rs.getTimestamp("verify_time"));
                m.put("checkinTime", rs.getTimestamp("checkin_time"));
                m.put("submitStatus", rs.getObject("submit_status") == null ? 0 : rs.getInt("submit_status"));
                m.put("totalScore", rs.getObject("total_score"));
                m.put("riskScore", rs.getObject("risk_score") == null ? 0 : rs.getInt("risk_score"));
                m.put("riskLevel", rs.getObject("risk_level") == null ? 0 : rs.getInt("risk_level"));
                m.put("violations", rs.getInt("violations"));
                m.put("auditEvents", rs.getInt("audit_events"));
                list.add(m);
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        int verified = 0, eligible = 0, highRisk = 0, submitted = 0;
        for (Map<String, Object> m : list) {
            if (((Number) m.get("verifyStatus")).intValue() > 0) verified++;
            if (((Number) m.get("eligible")).intValue() == 1) eligible++;
            if (((Number) m.get("riskLevel")).intValue() >= 2) highRisk++;
            if (((Number) m.get("submitStatus")).intValue() == 1) submitted++;
        }
        summary.put("total", list.size());
        summary.put("verified", verified);
        summary.put("eligible", eligible);
        summary.put("highRisk", highRisk);
        summary.put("submitted", submitted);
        summary.put("staggerSeconds", exam.getStaggerSeconds() == null ? 0 : exam.getStaggerSeconds());
        summary.put("batches", Math.max(1, list.isEmpty() ? 1
                : ((Number) list.get(list.size() - 1).get("batchNo")).intValue()));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("examId", examId);
        data.put("examName", exam.getExamName());
        data.put("summary", summary);
        data.put("list", list);
        Connection c2 = null;
        PreparedStatement p2 = null;
        ResultSet r2 = null;
        List<Map<String, Object>> sites = new ArrayList<>();
        try {
            c2 = DBUtil.getConn();
            p2 = c2.prepareStatement("SELECT id,site_code,site_name,city FROM exam_site WHERE status=1 ORDER BY id");
            r2 = p2.executeQuery();
            while (r2.next()) {
                Map<String, Object> sm = new LinkedHashMap<>();
                sm.put("id", r2.getInt("id"));
                sm.put("siteCode", r2.getString("site_code"));
                sm.put("siteName", r2.getString("site_name"));
                sm.put("city", r2.getString("city"));
                sites.add(sm);
            }
        } catch (Exception ignored) {
        } finally {
            DBUtil.close(c2, p2, r2);
        }
        data.put("sites", sites);
        ok(resp, data);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User user = currentUser(req);
        boolean admin = "/api/admin/candidates".equals(req.getServletPath());
        String action = param(req, "action", "list");
        if ("list".equals(action)) { doGet(req, resp); return; }
        int examId = intParam(req, "examId", 0);
        Exam exam = examDao.findById(examId);
        if (exam == null) { fail(resp, "考试不存在", 404); return; }
        if (!admin && !scoreDao.isExamOwnedByTeacher(examId, user.getId())) {
            fail(resp, "无权操作该考试", 403); return;
        }
        if (com.exam.util.RuntimeConfig.isOn("exam_freeze") && !"verify".equals(action)) {
            fail(resp, "考试期间已冻结考生名单变更", 423); return;
        }

        if ("build".equals(action)) {
            AsyncTaskEngine.getInstance().buildEligibility(examId);
            AsyncTaskEngine.getInstance().enqueue("PAPER_WARMUP", examId, null, null,
                    "WARMUP:" + examId + ":" + System.currentTimeMillis());
            LogUtil.record(req, user, "生成资格名单", "考试：" + exam.getExamName() + "，按错峰批次生成考生资格并预热试卷");
            ok(resp, "考生资格与错峰批次已生成，试卷预热任务已入队", null);
            return;
        }

        int studentId = intParam(req, "studentId", 0);
        if (studentId <= 0) { fail(resp, "缺少考生编号", 400); return; }

        String sql;
        Object[] args;
        if ("verify".equals(action)) {
            int status = Math.max(0, Math.min(4, intParam(req, "verifyStatus", 2)));
            String method = param(req, "verifyMethod", status >= 2 ? "FACE_AND_ENV" : "MANUAL_REVIEW");
            sql = "UPDATE exam_candidate SET verify_status=?,verify_method=?,verify_time=NOW(),verify_by=? "
                    + "WHERE exam_id=? AND student_id=?";
            args = new Object[]{status, method, user.getId(), examId, studentId};
            com.exam.util.AdmissionService.audit(examId, studentId, "VERIFY", "SERVER", 0, "LOG",
                    null, LogUtil.clientIp(req), "考前核验状态更新为 " + status + "（" + method + "）");
        } else if ("eligible".equals(action)) {
            int eligible = intParam(req, "eligible", 1) == 1 ? 1 : 0;
            sql = "UPDATE exam_candidate SET eligible=? WHERE exam_id=? AND student_id=?";
            args = new Object[]{eligible, examId, studentId};
        } else if ("batch".equals(action)) {
            int siteId = intParam(req, "siteId", 0);
            int batchNo = Math.max(1, Math.min(20, intParam(req, "batchNo", 1)));
            int offset = Math.max(0, Math.min(7200, intParam(req, "admitOffsetSec", 0)));
            sql = "UPDATE exam_candidate SET site_id=?,batch_no=?,admit_offset_sec=? WHERE exam_id=? AND student_id=?";
            args = new Object[]{siteId == 0 ? null : siteId, batchNo, offset, examId, studentId};
        } else if ("checkin".equals(action)) {
            sql = "UPDATE exam_candidate SET checkin_time=NOW() WHERE exam_id=? AND student_id=?";
            args = new Object[]{examId, studentId};
        } else {
            fail(resp, "未知的操作：" + action + "（支持 build/verify/eligible/batch/checkin）"); return;
        }
        try (Connection conn = DBUtil.getConn(); PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            int n = ps.executeUpdate();
            if (n == 0) {
                // 资格记录不存在时自动补齐后重试一次
                com.exam.util.AdmissionService.ensureCandidate(exam, new UserDao().findById(studentId));
                try (PreparedStatement ps2 = conn.prepareStatement(sql)) {
                    for (int i = 0; i < args.length; i++) ps2.setObject(i + 1, args[i]);
                    n = ps2.executeUpdate();
                }
            }
            com.exam.util.ExamCache.getInstance().invalidate("exam:candidates:" + examId);
            LogUtil.record(req, user, "考务核验", action + " 考试" + examId + " 考生" + studentId);
            if (n > 0) ok(resp, "操作成功", null); else fail(resp, "考生不存在或操作失败", 404);
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, "操作失败：" + e.getMessage(), 500);
        }
    }
}
