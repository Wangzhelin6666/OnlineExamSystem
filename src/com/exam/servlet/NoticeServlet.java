package com.exam.servlet;

import com.exam.dao.NoticeDao;
import com.exam.entity.User;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;

/** 通知公告：管理员发布/修改/删除，全体登录用户查看 */
@WebServlet({"/api/admin/notices", "/api/common/notices"})
public class NoticeServlet extends BaseServlet {
    private final NoticeDao dao = new NoticeDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        boolean admin = "/api/admin/notices".equals(req.getServletPath());
        String action = param(req, "action", "");
        if ("detail".equals(action)) {
            int id = intParam(req, "id", 0);
            if (id <= 0) { fail(resp, "公告编号无效"); return; }
            Map<String, Object> notice = dao.findById(id, !admin);
            if (notice == null) { fail(resp, "公告不存在或未发布", 404); return; }
            ok(resp, notice);
            return;
        }
        ok(resp, dao.findAll(!admin));
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User user = currentUser(req);
        String action = param(req, "action", "add");
        int id = intParam(req, "id", 0);
        String rawAction = req.getParameter("action");
        if (rawAction == null || rawAction.trim().isEmpty()
                || "list".equals(action) || "detail".equals(action)) { doGet(req, resp); return; }
        if ("delete".equals(action)) {
            if (dao.delete(id)) {
                LogUtil.record(req, user, "删除公告", "公告编号：" + id);
                ok(resp, "删除成功", null);
            } else fail(resp, "删除失败");
            return;
        }
        String title = param(req, "title");
        String content = param(req, "content");
        int status = intParam(req, "status", 1);
        boolean success;
        if ("update".equals(action)) {
            Map<String, Object> old = dao.findById(id, false);
            if (old == null) { fail(resp, "公告不存在"); return; }
            if (title == null || title.isEmpty()) title = String.valueOf(old.get("title"));
            if (content == null || content.isEmpty()) content = String.valueOf(old.get("content"));
            if (req.getParameter("status") == null || req.getParameter("status").trim().isEmpty()) {
                status = old.get("status") == null ? 1 : Integer.parseInt(String.valueOf(old.get("status")));
            }
            success = dao.update(id, title, content, status);
        } else {
            if (title == null || title.isEmpty() || content == null || content.isEmpty()) {
                fail(resp, "标题和内容不能为空"); return;
            }
            success = dao.add(title, content, user.getId());
        }
        if (success) {
            LogUtil.record(req, user, "公告管理", action + "公告：" + title);
            ok(resp, "保存成功", null);
        } else fail(resp, "保存失败");
    }
}
