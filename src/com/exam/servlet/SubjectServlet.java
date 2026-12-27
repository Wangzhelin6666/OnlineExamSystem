package com.exam.servlet;

import com.exam.entity.User;
import com.exam.util.DBUtil;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 科目管理（管理员维护，教师/学生只读） */
@WebServlet("/api/common/subjects")
public class SubjectServlet extends BaseServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        List<Map<String, Object>> list = new ArrayList<>();
        java.sql.Connection conn = null;
        try {
            conn = DBUtil.getConn();
            String sql = "SELECT s.*, u.real_name AS teacher_name, "
                    + "(SELECT COUNT(*) FROM question q WHERE q.subject_id=s.id) AS question_count, "
                    + "(SELECT COUNT(*) FROM exam e WHERE e.subject_id=s.id) AS exam_count "
                    + "FROM subject s LEFT JOIN user u ON s.teacher_id=u.id ORDER BY s.id";
            try (PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
                int cols = rs.getMetaData().getColumnCount();
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    for (int i = 1; i <= cols; i++) m.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
                    list.add(m);
                }
            }
        } catch (Exception e) { e.printStackTrace(); }
        finally { DBUtil.close(conn, null, null); }
        ok(resp, list);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User user = currentUser(req);
        if (user.getRole() != 1) { fail(resp, "仅管理员可维护科目", 403); return; }
        String action = param(req, "action", "add");
        int id = intParam(req, "id", 0);
        String name = param(req, "subjectName");
        String rawAction = req.getParameter("action");
        if (rawAction == null || rawAction.trim().isEmpty() || "list".equals(action)) { doGet(req, resp); return; }
        // 删除操作只需科目编号，不应校验科目名称
        if (!"delete".equals(action) && (name == null || name.isEmpty())) {
            fail(resp, "科目名称不能为空"); return;
        }
        int teacherId = intParam(req, "teacherId", 0);
        String code = param(req, "code");
        String desc = param(req, "description");
        int status = intParam(req, "status", 1);
        try {
            java.sql.Connection conn = DBUtil.getConn();
            try {
                if ("delete".equals(action)) {
                    if (id <= 0) { fail(resp, "缺少科目编号"); return; }
                    try (PreparedStatement ps = conn.prepareStatement("DELETE FROM subject WHERE id=?")) {
                        ps.setInt(1, id);
                        if (ps.executeUpdate() == 0) { fail(resp, "删除失败，科目不存在或被引用"); return; }
                    }
                } else if ("update".equals(action)) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE subject SET subject_name=?,code=?,description=?,teacher_id=?,status=? WHERE id=?")) {
                        ps.setString(1, name); ps.setString(2, code); ps.setString(3, desc);
                        ps.setObject(4, teacherId > 0 ? teacherId : null);
                        ps.setInt(5, status); ps.setInt(6, id);
                        ps.executeUpdate();
                    }
                } else {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO subject(subject_name,code,description,teacher_id,status) VALUES(?,?,?,?,?)")) {
                        ps.setString(1, name); ps.setString(2, code); ps.setString(3, desc);
                        ps.setObject(4, teacherId > 0 ? teacherId : null);
                        ps.setInt(5, status);
                        ps.executeUpdate();
                    }
                }
            } finally { DBUtil.close(conn, null, null); }
            LogUtil.record(req, user, "科目管理", action + "科目：" + name);
            ok(resp, "保存成功", null);
        } catch (java.sql.SQLIntegrityConstraintViolationException e) {
            fail(resp, "科目名称已存在或该科目已被试题/考试引用，无法保存或删除");
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, "操作失败：" + e.getMessage(), 500);
        }
    }
}
