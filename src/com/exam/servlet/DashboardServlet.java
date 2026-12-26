package com.exam.servlet;

import com.exam.dao.AnalyticsDao;
import com.exam.entity.User;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/** 三角色首页仪表盘：统计指标、图表数据、待办与最近考试 */
@WebServlet("/api/common/dashboard")
public class DashboardServlet extends BaseServlet {
    private final AnalyticsDao analyticsDao = new AnalyticsDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User user = currentUser(req);
        ok(resp, analyticsDao.dashboard(user.getRole(), user.getId()));
    }
}
