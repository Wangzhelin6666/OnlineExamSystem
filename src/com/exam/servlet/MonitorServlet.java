package com.exam.servlet;

import com.exam.dao.AnalyticsDao;
import com.exam.dao.ExamDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.User;
import com.exam.service.ExamSubmitService;
import com.exam.util.AdmissionService;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 考试监控：实时查看答题进度、违规记录，并支持教师强制交卷 */
@WebServlet({"/api/teacher/monitor", "/api/admin/monitor",
        "/api/teacher/forceSubmit", "/api/admin/forceSubmit"})
public class MonitorServlet extends BaseServlet {
    private final AnalyticsDao analyticsDao = new AnalyticsDao();
    private final ExamDao examDao = new ExamDao();
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User teacher = currentUser(req);
        int examId = intParam(req, "examId", 0);
        boolean admin = "/api/admin/monitor".equals(req.getServletPath());
        if (examId <= 0) { fail(resp, "缺少考试编号", 400); return; }
        if (!admin && examDao.findById(examId) == null) { fail(resp, "考试不存在", 404); return; }
        if (!admin && !scoreDao.isExamOwnedByTeacher(examId, teacher.getId())) {
            fail(resp, "无权监控该考试", 403); return;
        }
        ok(resp, analyticsDao.monitor(examId));
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User operator = currentUser(req);
        int examId = intParam(req, "examId", 0);
        int studentId = intParam(req, "studentId", 0);
        boolean admin = operator != null && Integer.valueOf(1).equals(operator.getRole());
        if (examId <= 0 || operator == null || (!admin && !scoreDao.isExamOwnedByTeacher(examId, operator.getId()))) {
            fail(resp, "无权操作该考试", 403); return;
        }
        if (examDao.findById(examId) == null) { fail(resp, "考试不存在", 404); return; }

        // studentId=0 表示对本场所有未交卷考生强制交卷
        List<Integer> targets = new ArrayList<>();
        if (studentId > 0) {
            targets.add(studentId);
        } else {
            try (Connection conn = DBUtil.getConn();
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT student_id FROM student_exam_score WHERE exam_id=? AND (submit_status IS NULL OR submit_status=0) "
                         + "UNION SELECT student_id FROM exam_monitor_share_state WHERE exam_id=? "
                         + "UNION SELECT DISTINCT student_id FROM student_exam_answer WHERE exam_id=?")) {
                ps.setInt(1, examId); ps.setInt(2, examId); ps.setInt(3, examId);
                ResultSet rs = ps.executeQuery();
                while (rs.next()) targets.add(rs.getInt(1));
            } catch (Exception e) {
                fail(resp, "读取待强制交卷考生失败", 500); return;
            }
        }
        if (targets.isEmpty()) { fail(resp, "当前没有需要强制交卷的考生", 400); return; }

        int done = 0;
        List<String> messages = new ArrayList<>();
        for (int sid : targets) {
            Map<Integer, String> answers = new HashMap<>();
            scoreDao.findAnswers(examId, sid).forEach(a -> {
                if (a.getStudentAnswer() != null) answers.put(a.getQuestionId(), a.getStudentAnswer());
            });
            try {
                new ExamSubmitService().submit(examId, sid, answers, true, true, req, operator);
                done++;
            } catch (ExamSubmitService.SubmitException e) {
                messages.add("考生#" + sid + "：" + e.getMessage());
                continue;
            }
            // 明确写 FORCE_SUBMIT 审计，供学生端心跳识别并立即锁定答题
            AdmissionService.audit(examId, sid, "FORCE_SUBMIT", "SERVER", 0, "LOG",
                    null, LogUtil.clientIp(req), "教师强制交卷，操作人：" + operator.getUsername()
                            + "，学生端答题已锁定并按已保存答案自动提交");
            insertSignal(examId, sid, operator.getId());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("examId", examId);
        result.put("forcedCount", done);
        result.put("totalTargets", targets.size());
        result.put("messages", messages);
        ok(resp, "已强制交卷 " + done + " 人，学生端答题已锁定", result);
    }

    /** 写入即时指令，学生端 5 秒轮询内即可锁定答题页（心跳为兜底） */
    private void insertSignal(int examId, int studentId, int operatorId) {
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO exam_monitor_signal(exam_id,student_id,cmd,params_json,status,created_by,"
                     + "created_at,handled_at,result_msg) VALUES(?,?,'FORCE_SUBMIT','{}',1,?,NOW(),NOW(),'已强制交卷')")) {
            ps.setInt(1, examId);
            ps.setInt(2, studentId);
            ps.setInt(3, operatorId);
            ps.executeUpdate();
        } catch (Exception e) {
            System.err.println("[MonitorServlet] 强制交卷信号写入失败: " + e.getMessage());
        }
    }
}
