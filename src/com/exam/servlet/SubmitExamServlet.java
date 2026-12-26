package com.exam.servlet;

import com.exam.entity.User;
import com.exam.service.ExamSubmitService;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** 交卷与客观题自动判分（委托统一判分服务，支持正常交卷与超时自动交卷） */
@WebServlet("/submitExam")
public class SubmitExamServlet extends BaseServlet {

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User student = currentUser(req);
        int examId = intParam(req, "examId", 0);
        boolean auto = "1".equals(param(req, "auto"));
        Map<Integer, String> answers = new HashMap<>();
        java.util.Enumeration<String> names = req.getParameterNames();
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            if (name.startsWith("q_")) {
                try {
                    answers.put(Integer.parseInt(name.substring(2)), param(req, name));
                } catch (NumberFormatException ignored) {}
            }
        }
        try {
            Map<String, Object> result = new ExamSubmitService().submit(
                    examId, student.getId(), answers, auto, false, req, student);
            if ("html".equals(param(req, "format"))) {
                resp.sendRedirect(req.getContextPath() + "/student/result.html?examId=" + examId);
                return;
            }
            ok(resp, result);
        } catch (ExamSubmitService.SubmitException e) {
            fail(resp, e.getMessage(), e.code);
        }
    }
}
