package com.exam.servlet;

import com.exam.dao.UserDao;
import com.exam.entity.User;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 管理员用户管理：师生账号增删改查、重置密码、禁用启用 */
@WebServlet("/api/admin/users")
public class UserManageServlet extends BaseServlet {
    private final UserDao userDao = new UserDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        List<User> users = userDao.findAll(integerParam(req, "role"), param(req, "keyword"), integerParam(req, "classId"));
        List<Map<String, Object>> list = new ArrayList<>();
        for (User u : users) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", u.getId());
            m.put("username", u.getUsername());
            m.put("realName", u.getRealName());
            m.put("role", u.getRole());
            m.put("classId", u.getClassId());
            m.put("className", u.getClassName());
            m.put("phone", u.getPhone());
            m.put("status", u.getStatus());
            m.put("createTime", u.getCreateTime());
            list.add(m);
        }
        ok(resp, list);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User operator = currentUser(req);
        String action = param(req, "action");
        int id = intParam(req, "id", 0);

        // 无 action 的 POST 视为列表查询（前端筛选请求误用 POST 时的兜底，与 GET 行为一致）
        if (action == null || action.isEmpty()) {
            doGet(req, resp);
            return;
        }

        if ("add".equals(action)) {
            String username = param(req, "username");
            String realName = param(req, "realName");
            String phone = param(req, "phone");
            String password = param(req, "password", "123456");
            int role = intParam(req, "role", 3);
            Integer classId = integerParam(req, "classId");
            if (username == null || username.length() < 2 || username.length() > 50) {
                fail(resp, "账号长度需为 2-50 个字符"); return;
            }
            if (role < 1 || role > 3) { fail(resp, "角色不合法"); return; }
            if (userDao.existsUsername(username)) { fail(resp, "账号已存在"); return; }
            if (password.length() < 6) { fail(resp, "初始密码至少 6 位"); return; }
            User u = new User();
            u.setUsername(username);
            u.setPassword(password);
            u.setRealName(realName);
            u.setRole(role);
            u.setClassId(role == 3 ? classId : null);
            u.setPhone(phone);
            u.setStatus(1);
            if (userDao.add(u)) {
                LogUtil.record(req, operator, "新增用户", "新增账号：" + username);
                ok(resp, "新增成功", null);
            } else {
                fail(resp, "新增失败，请检查班级是否存在");
            }
        } else if ("update".equals(action)) {
            if (id <= 0) { fail(resp, "缺少用户编号"); return; }
            User u = userDao.findById(id);
            if (u == null) { fail(resp, "用户不存在"); return; }
            int newRole = intParam(req, "role", u.getRole());
            int newStatus = intParam(req, "status", u.getStatus());
            if (operator != null && id == operator.getId()
                    && (newRole != u.getRole() || newStatus != u.getStatus())) {
                fail(resp, "不能修改当前登录账号的角色或状态"); return;
            }
            if (u.getRole() == 1 && (newRole != 1 || newStatus != 1)
                    && new com.exam.dao.UserDao().countActiveAdmins() <= 1) {
                fail(resp, "系统至少需保留一个启用状态的管理员"); return;
            }
            u.setRealName(param(req, "realName"));
            u.setRole(newRole);
            u.setClassId(u.getRole() == 3 ? integerParam(req, "classId") : null);
            u.setPhone(param(req, "phone"));
            u.setStatus(newStatus);
            if (userDao.update(u)) {
                LogUtil.record(req, operator, "修改用户", "修改账号：" + u.getUsername());
                ok(resp, "修改成功", null);
            } else {
                fail(resp, "修改失败");
            }
        } else if ("delete".equals(action)) {
            if (id <= 0) { fail(resp, "缺少用户编号"); return; }
            if (operator != null && id == operator.getId()) { fail(resp, "不能删除当前登录账号"); return; }
            User u = userDao.findById(id);
            if (u != null && u.getRole() == 1) { fail(resp, "不能删除管理员账号"); return; }
            if (u == null) { fail(resp, "用户不存在"); return; }
            if (userDao.delete(id)) {
                LogUtil.record(req, operator, "删除用户", "删除账号：" + (u == null ? id : u.getUsername()));
                ok(resp, "删除成功", null);
            } else {
                fail(resp, "删除失败：该账号已关联试题、试卷或答卷，建议改为禁用");
            }
        } else if ("resetPwd".equals(action)) {
            if (id <= 0) { fail(resp, "缺少用户编号"); return; }
            String newPwd = param(req, "password", "123456");
            if (newPwd.length() < 6) { fail(resp, "新密码至少 6 位"); return; }
            User u = userDao.findById(id);
            if (userDao.updatePassword(id, newPwd)) {
                LogUtil.record(req, operator, "重置密码", "重置账号密码：" + (u == null ? id : u.getUsername()));
                ok(resp, "密码已重置", null);
            } else {
                fail(resp, "重置失败");
            }
        } else if ("status".equals(action)) {
            int status = intParam(req, "status", 1);
            if (id <= 0) { fail(resp, "缺少用户编号"); return; }
            if (operator != null && id == operator.getId()) { fail(resp, "不能禁用当前登录账号"); return; }
            if (userDao.updateStatus(id, status)) {
                LogUtil.record(req, operator, "修改账号状态", "用户 " + id + " 状态改为 " + status);
                ok(resp, status == 1 ? "已启用" : "已禁用", null);
            } else {
                fail(resp, "操作失败");
            }
        } else {
            fail(resp, "未知的操作类型：" + action + "（支持 add/update/delete/resetPwd/status）");
        }
    }
}
