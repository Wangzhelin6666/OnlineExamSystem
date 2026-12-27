package com.exam.servlet;

import com.exam.dao.ClassInfoDao;
import com.exam.entity.ClassInfo;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 管理员班级管理 */
@WebServlet("/api/admin/classes")
public class ClassManageServlet extends BaseServlet {
    private final ClassInfoDao dao = new ClassInfoDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        List<Map<String, Object>> list = new ArrayList<>();
        for (ClassInfo c : dao.findAll()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("className", c.getClassName());
            m.put("remark", c.getRemark());
            m.put("createTime", c.getCreateTime());
            m.put("studentCount", dao.countStudents(c.getId()));
            list.add(m);
        }
        ok(resp, list);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        String action = param(req, "action");
        int id = intParam(req, "id", 0);
        String className = param(req, "className");
        String remark = param(req, "remark");
        if (action == null || action.isEmpty()) { doGet(req, resp); return; }
        if ("add".equals(action) || "update".equals(action)) {
            if (className == null || className.isEmpty()) { fail(resp, "班级名称不能为空"); return; }
            for (ClassInfo exist : dao.findAll()) {
                if (className.equals(exist.getClassName()) && exist.getId() != id) {
                    fail(resp, "班级名称已存在，请勿重复添加"); return;
                }
            }
            ClassInfo c = new ClassInfo();
            c.setId(id);
            c.setClassName(className);
            c.setRemark(remark);
            boolean success = "add".equals(action) ? dao.add(c) : dao.update(c);
            if (success) {
                LogUtil.record(req, currentUser(req), "班级管理", action + "班级：" + className);
                ok(resp, "保存成功", null);
            } else {
                fail(resp, "保存失败，请检查班级名称是否重复");
            }
        } else if ("delete".equals(action)) {
            if (id <= 0) { fail(resp, "缺少班级编号"); return; }
            if (dao.delete(id)) {
                LogUtil.record(req, currentUser(req), "班级管理", "删除班级：" + id);
                ok(resp, "删除成功", null);
            } else {
                fail(resp, "删除失败：该班级下仍有学生账号");
            }
        } else {
            fail(resp, "未知的操作类型：" + action + "（支持 add/update/delete）");
        }
    }
}
