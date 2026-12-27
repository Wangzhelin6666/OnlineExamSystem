package com.exam.servlet;

import com.exam.dao.ScoreDao;
import com.exam.entity.StudentScore;
import com.exam.entity.User;
import com.exam.util.DBUtil;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 成绩争议申诉：学生提交/查看，教师与管理员受理、调整得分或驳回 */
@WebServlet({"/api/student/disputes", "/api/teacher/disputes", "/api/admin/disputes"})
public class DisputeServlet extends BaseServlet {
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User user = currentUser(req);
        String path = req.getServletPath();
        StringBuilder sql = new StringBuilder(
                "SELECT d.*, e.exam_name, u.username, u.real_name, c.class_name, "
                + "t.real_name AS handler_name, q.title AS question_title, "
                + "COALESCE(pq.score,q.score) AS full_score "
                + "FROM exam_dispute d JOIN exam e ON d.exam_id=e.id "
                + "JOIN user u ON d.student_id=u.id LEFT JOIN `class` c ON u.class_id=c.id "
                + "LEFT JOIN user t ON d.handle_teacher_id=t.id "
                + "LEFT JOIN student_exam_answer a ON d.answer_id=a.id "
                + "LEFT JOIN question q ON a.question_id=q.id "
                + "LEFT JOIN paper_question pq ON pq.paper_id=e.paper_id AND pq.question_id=a.question_id ");
        List<Object> params = new ArrayList<>();
        if ("/api/student/disputes".equals(path)) {
            sql.append("WHERE d.student_id=? "); params.add(user.getId());
        } else if ("/api/teacher/disputes".equals(path)) {
            sql.append("WHERE e.teacher_id=? "); params.add(user.getId());
        }
        String status = param(req, "status");
        if (status != null && !status.isEmpty()) {
            try { sql.append("AND d.status=? "); params.add(Integer.parseInt(status)); } catch (NumberFormatException ignored) {}
        }
        sql.append("ORDER BY d.create_time DESC LIMIT 200");
        List<Map<String, Object>> list = new ArrayList<>();
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
                for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
                try (ResultSet rs = ps.executeQuery()) {
                    int cols = rs.getMetaData().getColumnCount();
                    while (rs.next()) {
                        Map<String, Object> m = new LinkedHashMap<>();
                        for (int i = 1; i <= cols; i++) m.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
                        list.add(m);
                    }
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
        String path = req.getServletPath();
        String action = param(req, "action", "submit");
        int id = intParam(req, "id", 0);
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            if ("/api/student/disputes".equals(path)) {
                int examId = intParam(req, "examId", 0);
                int answerId = intParam(req, "answerId", 0);
                String reason = param(req, "reason");
                StudentScore score = scoreDao.findScore(examId, user.getId());
                if (score == null || score.getSubmitStatus() == null || score.getSubmitStatus() != 1) {
                    fail(resp, "尚未交卷，不能发起成绩争议", 403); return;
                }
                if (reason == null || reason.trim().length() < 5) { fail(resp, "请填写不少于 5 个字的申诉理由"); return; }
                // 同一场考试同一题目不允许重复申诉（待处理/已通过状态）
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT id FROM exam_dispute WHERE exam_id=? AND student_id=? AND status IN (0,2) "
                        + "AND ((answer_id IS NULL AND ?=0) OR answer_id=?) LIMIT 1")) {
                    ps.setInt(1, examId); ps.setInt(2, user.getId());
                    ps.setInt(3, answerId); ps.setInt(4, answerId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) { fail(resp, "该考试已存在未处理或已通过的申诉，请勿重复提交", 403); return; }
                    }
                }
                // 校验 answer_id 归属本人本场考试
                if (answerId > 0) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "SELECT id FROM student_exam_answer WHERE id=? AND exam_id=? AND student_id=?")) {
                        ps.setInt(1, answerId); ps.setInt(2, examId); ps.setInt(3, user.getId());
                        try (ResultSet rs = ps.executeQuery()) {
                            if (!rs.next()) { fail(resp, "申诉题目不存在或不属于本场考试", 403); return; }
                        }
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO exam_dispute(exam_id,student_id,answer_id,reason,status) VALUES(?,?,?,?,0)")) {
                    ps.setInt(1, examId); ps.setInt(2, user.getId());
                    ps.setObject(3, answerId > 0 ? answerId : null);
                    ps.setString(4, reason.trim());
                    ps.executeUpdate();
                }
                LogUtil.record(req, user, "提交成绩争议", "考试 " + examId + "：" + reason.trim());
                ok(resp, "申诉已提交，教师将尽快处理", null);
                return;
            }
            // 教师/管理员处理
            if (user.getRole() != 2 && user.getRole() != 1) { fail(resp, "无权限处理争议", 403); return; }
            if (id <= 0) { fail(resp, "缺少争议编号"); return; }
            int status = intParam(req, "status", 3);
            if (status != 2 && status != 3) { fail(resp, "处理结果不合法"); return; }
            String reply = param(req, "reply", "");
            BigDecimal newScore = decimalParam(req, "newScore", null);

            // 校验归属
            int ownerExamId = 0, stuId = 0, ansId = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT d.exam_id,d.student_id,d.answer_id FROM exam_dispute d JOIN exam e ON d.exam_id=e.id "
                    + "WHERE d.id=?" + (user.getRole() == 2 ? " AND e.teacher_id=" + user.getId() : ""))) {
                ps.setInt(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) { fail(resp, "争议不存在或无权处理", 403); return; }
                    ownerExamId = rs.getInt(1); stuId = rs.getInt(2); ansId = rs.getInt(3);
                }
            }
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE exam_dispute SET status=?,teacher_reply=?,new_score=?,handle_teacher_id=?,handle_time=NOW() WHERE id=?")) {
                    ps.setInt(1, status); ps.setString(2, reply);
                    if (status == 2 && newScore != null) ps.setBigDecimal(3, newScore); else ps.setNull(3, java.sql.Types.DECIMAL);
                    ps.setInt(4, user.getId()); ps.setInt(5, id);
                    ps.executeUpdate();
                }
                if (status == 2 && newScore != null && ansId > 0) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE student_exam_answer SET score_got=? WHERE id=? AND exam_id=? AND student_id=?")) {
                        ps.setBigDecimal(1, newScore); ps.setInt(2, ansId);
                        ps.setInt(3, ownerExamId); ps.setInt(4, stuId);
                        ps.executeUpdate();
                    }
                    scoreDao.recalcTotalScore(conn, ownerExamId, stuId);
                } else if (status == 2 && newScore != null) {
                    // 申诉未关联具体题目：按教师裁定的总分直接修正（例如整卷复核）
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE student_exam_score SET total_score=? WHERE exam_id=? AND student_id=?")) {
                        ps.setBigDecimal(1, newScore);
                        ps.setInt(2, ownerExamId); ps.setInt(3, stuId);
                        ps.executeUpdate();
                    }
                }
                conn.commit();
                LogUtil.record(req, user, "处理成绩争议", "争议 " + id + (status == 2 ? " 已通过" : " 已驳回"));
                ok(resp, status == 2 ? "已通过并更新成绩" : "已驳回申诉", null);
            } catch (Exception e) {
                conn.rollback(); throw e;
            }
        } catch (Exception e) {
            DBUtil.rollbackAndClose(conn);
            conn = null;
            e.printStackTrace();
            fail(resp, "处理失败：" + e.getMessage(), 500);
        } finally {
            if (conn != null) DBUtil.close(conn, null, null);
        }
    }
}
