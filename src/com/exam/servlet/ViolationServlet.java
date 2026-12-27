package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.Exam;
import com.exam.entity.StudentAnswer;
import com.exam.entity.StudentScore;
import com.exam.entity.User;
import com.exam.service.ExamSubmitService;
import com.exam.util.DBUtil;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** 防作弊埋点：记录切屏/复制/右键/开发者工具等违规，达到阈值自动交卷 */
@WebServlet("/api/student/violation")
public class ViolationServlet extends BaseServlet {
    private final ExamDao examDao = new ExamDao();
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User student = currentUser(req);
        int examId = intParam(req, "examId", 0);
        String type = param(req, "type", "BLUR");
        String detail = param(req, "detail", "");
        Exam exam = examDao.findById(examId);
        if (exam == null) { fail(resp, "考试不存在", 404); return; }
        if (exam.getAntiCheat() != null && exam.getAntiCheat() == 0) {
            ok(resp, "未启用防作弊", null); return;
        }
        StudentScore score = scoreDao.findScore(examId, student.getId());
        if (score == null || score.getSubmitStatus() == null || score.getSubmitStatus() != 1) {
            Connection conn = null;
            try {
                conn = DBUtil.getConn();
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO exam_violation(exam_id,student_id,violation_type,detail) VALUES(?,?,?,?)")) {
                    ps.setInt(1, examId);
                    ps.setInt(2, student.getId());
                    ps.setString(3, type.length() > 40 ? type.substring(0, 40) : type);
                    ps.setString(4, detail == null ? "" : (detail.length() > 250 ? detail.substring(0, 250) : detail));
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO student_exam_score(exam_id,student_id,total_score,submit_status,violation_count) "
                        + "VALUES(?,?,0,0,1) ON DUPLICATE KEY UPDATE violation_count=violation_count+1")) {
                    ps.setInt(1, examId);
                    ps.setInt(2, student.getId());
                    ps.executeUpdate();
                }
                // 服务端可信留痕：结合服务端会话、IP 与设备指纹交叉验证，而非仅信前端 JS
                int riskLevel = "DEVTOOLS".equals(type) ? 3
                        : ("COPY".equals(type) || "PASTE".equals(type) || "CTX".equals(type)) ? 2 : 1;
                String fp = com.exam.util.AdmissionService.deviceFingerprint(req, req.getParameter("deviceId"));
                com.exam.util.AdmissionService.audit(examId, student.getId(), "VIOLATION", "CLIENT",
                        riskLevel, riskLevel >= 3 ? "MANUAL_REVIEW" : "REMIND",
                        fp, com.exam.util.LogUtil.clientIp(req),
                        "客户端上报违规 " + type + "：" + detail + "（最终认定需人工复核）");
            } catch (Exception e) {
                e.printStackTrace();
                fail(resp, "记录违规失败", 500); return;
            } finally {
                DBUtil.close(conn, null, null);
            }
        }

        int count = scoreDao.findScore(examId, student.getId()).getViolationCount() == null
                ? 0 : scoreDao.findScore(examId, student.getId()).getViolationCount();
        int max = exam.getMaxViolations() == null ? 3 : exam.getMaxViolations();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("violationCount", count);
        result.put("maxViolations", max);
        result.put("autoSubmitted", false);

        if (count >= max && score != null && (score.getSubmitStatus() == null || score.getSubmitStatus() != 1)) {
            Map<Integer, String> answers = new HashMap<>();
            for (StudentAnswer a : scoreDao.findAnswers(examId, student.getId())) {
                if (a.getStudentAnswer() != null) answers.put(a.getQuestionId(), a.getStudentAnswer());
            }
            Enumeration<String> names = req.getParameterNames();
            while (names.hasMoreElements()) {
                String n = names.nextElement();
                if (n.startsWith("q_")) {
                    try { answers.put(Integer.parseInt(n.substring(2)), param(req, n)); }
                    catch (NumberFormatException ignored) {}
                }
            }
            LogUtil.record(req, student, "违规自动交卷",
                    "考试：" + exam.getExamName() + "，累计违规 " + count + " 次");
            try {
                Map<String, Object> sub = new ExamSubmitService().submit(
                        examId, student.getId(), answers, true, true, req, student);
                result.put("autoSubmitted", true);
                result.put("message", "违规次数已达上限（" + count + "/" + max + "），系统已自动交卷");
                result.put("score", sub.get("totalScore"));
            } catch (ExamSubmitService.SubmitException e) {
                fail(resp, e.getMessage(), e.code); return;
            }
        } else {
            result.put("message", "已记录违规（" + count + "/" + max + "），请遵守考试纪律");
        }
        ok(resp, result);
    }
}
