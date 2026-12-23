package com.exam.servlet;

import com.exam.dao.UserDao;
import com.exam.entity.User;
import com.exam.util.LogUtil;
import com.exam.util.PasswordUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/** 已登录用户修改自己的密码 */
@WebServlet("/api/common/changePassword")
public class ChangePasswordServlet extends BaseServlet {

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User user = currentUser(req);
        if (user == null) {
            fail(resp, "未登录", 401);
            return;
        }
        String oldPwd = param(req, "oldPassword");
        String newPwd = param(req, "newPassword");
        if (newPwd == null || newPwd.length() < 6 || newPwd.length() > 30) {
            fail(resp, "新密码长度需为 6-30 位");
            return;
        }
        User fresh = new UserDao().findById(user.getId());
        if (fresh == null || !PasswordUtil.matches(oldPwd == null ? "" : oldPwd, fresh.getPassword())) {
            fail(resp, "原密码不正确");
            return;
        }
        if (new UserDao().updatePassword(user.getId(), newPwd)) {
            LogUtil.record(req, user, "修改密码", "用户修改个人登录密码");
            ok(resp, "密码修改成功", null);
        } else {
            fail(resp, "密码修改失败，请稍后重试");
        }
    }
}
