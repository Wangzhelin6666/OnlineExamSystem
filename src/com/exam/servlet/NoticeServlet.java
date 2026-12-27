package com.exam.servlet;

import com.exam.dao.NoticeDao;
import com.exam.entity.User;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/** 通知公告：管理员发布/修改/删除，全体登录用户查看 */
@WebServlet({"/api/admin/notices", "/api/common/notices"})
public class NoticeServlet extends BaseServlet {
    private final NoticeDao dao = new NoticeDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        boolean admin = "/api/admin/notices".equals(req.getServletPath());
        ok(resp, dao.findAll(!admin));
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User user = currentUser(req);
        String action = param(req, "action", "add");
        int id = intParam(req, "id", 0);
        String rawAction = req.getParameter("action");
        if (rawAction == null || rawAction.trim().isEmpty() || "list".equals(action)) { doGet(req, resp); return; }
        if ("delete".equals(action)) {
            if (dao.delete(id)) {
                LogUtil.record(req, user, "删除公告", "公告编号：" + id);
                ok(resp, "删除成功", null);
            } else fail(resp, "删除失败");
            return;
        }
        String title = param(req, "title");
        String content = param(req, "content");
        if (title == null || title.isEmpty() || content == null || content.isEmpty()) {
            fail(resp, "标题和内容不能为空"); return;
        }
        boolean success = "update".equals(action)
                ? dao.update(id, title, content, intParam(req, "status", 1))
                : dao.add(title, content, user.getId());
        if (success) {
            LogUtil.record(req, user, "公告管理", action + "公告：" + title);
            ok(resp, "保存成功", null);
        } else fail(resp, "保存失败");
    }
}
