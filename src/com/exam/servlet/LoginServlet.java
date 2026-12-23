package com.exam.servlet;

import com.exam.dao.UserDao;
import com.exam.entity.User;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/** 登录控制：校验账号密码与状态，根据角色跳转对应主页 */
@WebServlet("/login")
public class LoginServlet extends BaseServlet {

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        String username = param(req, "username");
        String password = param(req, "password");
        User user = new UserDao().login(username, password);
        if (user == null) {
            LogUtil.record(req, null, "登录失败", "账号或密码错误：" + username);
            resp.sendRedirect(req.getContextPath() + "/login.html?error=1");
            return;
        }
        // 认证成功后重建会话，防止会话固定攻击
        javax.servlet.http.HttpSession old = req.getSession(false);
        if (old != null) old.invalidate();
        req.getSession(true).setAttribute("loginUser", user);
        LogUtil.record(req, user, "登录", "用户登录成功");
        String home;
        if (user.getRole() != null && user.getRole() == 1) home = "/admin/home.html";
        else if (user.getRole() != null && user.getRole() == 2) home = "/teacher/home.html";
        else home = "/student/home.html";
        resp.sendRedirect(req.getContextPath() + home);
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.sendRedirect(req.getContextPath() + "/login.html");
    }
}
