package com.exam.servlet;

import com.exam.dao.LogDao;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/** 管理员查看系统操作日志 */
@WebServlet("/api/admin/logs")
public class LogServlet extends BaseServlet {
    private final LogDao dao = new LogDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ok(resp, dao.findRecent(intParam(req, "limit", 100)));
    }
}
