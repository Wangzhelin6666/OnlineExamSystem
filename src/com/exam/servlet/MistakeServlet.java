package com.exam.servlet;

import com.exam.dao.AnalyticsDao;
import com.exam.entity.User;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** 学生错题本：汇总答错题目、知识点与解析，支持按科目/题型筛选 */
@WebServlet("/api/student/mistakes")
public class MistakeServlet extends BaseServlet {
    private final AnalyticsDao analyticsDao = new AnalyticsDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User student = currentUser(req);
        Integer subjectId = integerParam(req, "subjectId");
        Integer type = integerParam(req, "questionType");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", analyticsDao.mistakes(student.getId(), subjectId, type));
        ok(resp, data);
    }
}
