package com.exam.servlet;

import com.exam.dao.AnalyticsDao;
import com.exam.dao.ExamDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.User;
import com.exam.service.ExamSubmitService;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** 考试监控：实时查看答题进度、违规记录，并支持教师强制交卷 */
@WebServlet({"/api/teacher/monitor", "/api/admin/monitor", "/api/teacher/forceSubmit"})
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
        User teacher = currentUser(req);
        int examId = intParam(req, "examId", 0);
        int studentId = intParam(req, "studentId", 0);
        if (examId <= 0 || studentId <= 0 || !scoreDao.isExamOwnedByTeacher(examId, teacher.getId())) {
            fail(resp, "无权操作该考试", 403); return;
        }
        Map<Integer, String> answers = new HashMap<>();
        scoreDao.findAnswers(examId, studentId).forEach(a -> {
            if (a.getStudentAnswer() != null) answers.put(a.getQuestionId(), a.getStudentAnswer());
        });
        try {
            Map<String, Object> result = new ExamSubmitService().submit(
                    examId, studentId, answers, true, true, req, teacher);
            ok(resp, "已强制交卷", result);
        } catch (ExamSubmitService.SubmitException e) {
            fail(resp, e.getMessage(), e.code);
        }
    }
}
