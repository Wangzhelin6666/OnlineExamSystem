package com.exam.servlet;

import com.exam.dao.ScoreDao;
import com.exam.entity.User;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 教师主观题阅卷：查看待批阅答卷、保存得分并自动汇总总分 */
@WebServlet("/api/teacher/mark")
public class MarkServlet extends BaseServlet {
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User teacher = currentUser(req);
        if ("assist".equals(param(req, "action", ""))) { assist(req, resp, teacher); return; }
        List<Map<String, Object>> list = scoreDao.findPendingSubjective(teacher.getId());
        ok(resp, list);
    }

    /** 辅助阅卷建议：关键词/要点覆盖率估算，仅作参考，最终得分由教师确认 */
    private void assist(HttpServletRequest req, HttpServletResponse resp, User teacher) throws IOException {
        int answerId = intParam(req, "answerId", 0);
        if (answerId <= 0 || !scoreDao.isAnswerOwnedByTeacher(answerId, teacher.getId())) {
            fail(resp, "无权查看该答卷", 403); return;
        }
        String stu = "", ref = "";
        java.math.BigDecimal full = java.math.BigDecimal.ZERO;
        try (java.sql.Connection conn = com.exam.util.DBUtil.getConn();
             java.sql.PreparedStatement ps = conn.prepareStatement(
                     "SELECT a.student_answer,q.answer,COALESCE(pq.score,q.score) AS full_score "
                     + "FROM student_exam_answer a JOIN question q ON a.question_id=q.id "
                     + "JOIN exam e ON a.exam_id=e.id "
                     + "LEFT JOIN paper_question pq ON pq.paper_id=e.paper_id AND pq.question_id=q.id "
                     + "WHERE a.id=?")) {
            ps.setInt(1, answerId);
            java.sql.ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                stu = rs.getString("student_answer") == null ? "" : rs.getString("student_answer");
                ref = rs.getString("answer") == null ? "" : rs.getString("answer");
                full = rs.getBigDecimal("full_score");
            }
        } catch (Exception e) { e.printStackTrace(); }
        if (full == null) full = java.math.BigDecimal.ZERO;
        java.util.List<String> keywords = new java.util.ArrayList<>();
        for (String part : ref.split("[,，;；、。\\s/|]+")) {
            String t = part.trim();
            if (t.length() >= 2 && keywords.size() < 12) keywords.add(t);
        }
        int hit = 0;
        for (String k : keywords) if (stu.contains(k)) hit++;
        double ratio = keywords.isEmpty() ? (stu.trim().isEmpty() ? 0 : 0.5)
                : hit * 1.0 / keywords.size();
        double suggested = Math.round(full.doubleValue() * Math.min(1, ratio) * 10) / 10.0;
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("answerId", answerId);
        m.put("keywords", keywords);
        m.put("matchedKeywords", hit);
        m.put("coverageRate", Math.round(ratio * 1000) / 10.0);
        m.put("suggestedScore", suggested);
        m.put("fullScore", full);
        m.put("confidence", keywords.isEmpty() ? "低（参考答案未拆分要点）" : (keywords.size() >= 4 ? "中" : "低"));
        m.put("disclaimer", "辅助评分仅依据关键词覆盖估算，不评估语义准确性，最终得分必须由教师人工复核确认");
        ok(resp, m);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User teacher = currentUser(req);
        String action = param(req, "action", "save");
        String rawAction = req.getParameter("action");
        if (rawAction == null || rawAction.trim().isEmpty() || "list".equals(action) || "assist".equals(action)) {
            doGet(req, resp); return;
        }
        if ("save".equals(action)) {
            int answerId = intParam(req, "answerId", 0);
            BigDecimal score = decimalParam(req, "score", null);
            BigDecimal fullScore = decimalParam(req, "fullScore", null);
            if (answerId <= 0 || score == null) { fail(resp, "参数不完整"); return; }
            if (!scoreDao.isAnswerOwnedByTeacher(answerId, teacher.getId())) {
                fail(resp, "无权批阅该答卷", 403); return;
            }
            if (score.compareTo(BigDecimal.ZERO) < 0) { fail(resp, "分数不能为负数"); return; }
            if (fullScore != null && score.compareTo(fullScore) > 0) {
                fail(resp, "分数不能超过该题满分 " + fullScore); return;
            }
            if (scoreDao.updateSubjectiveScore(answerId, score)) {
                LogUtil.record(req, teacher, "批阅主观题", "答卷 " + answerId + " 得分：" + score);
                ok(resp, "批阅成功，总分已更新", null);
            } else {
                fail(resp, "批阅失败");
            }
        } else {
            fail(resp, "未知的操作类型：" + action + "（支持 save）");
        }
    }
}
