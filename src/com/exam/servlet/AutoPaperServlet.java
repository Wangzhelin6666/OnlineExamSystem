package com.exam.servlet;

import com.exam.dao.AnalyticsDao;
import com.exam.dao.PaperDao;
import com.exam.dao.QuestionDao;
import com.exam.entity.Question;
import com.exam.entity.User;
import com.exam.util.DBUtil;
import com.exam.util.LogUtil;
import com.exam.util.SmartPaperUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 智能组卷：按题型配额、难度比例与知识点覆盖度自动抽题并生成试卷 */
@WebServlet("/api/teacher/autoPaper")
public class AutoPaperServlet extends BaseServlet {
    private final AnalyticsDao analyticsDao = new AnalyticsDao();
    private final QuestionDao questionDao = new QuestionDao();
    private final PaperDao paperDao = new PaperDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ok(resp, analyticsDao.questionProfile(currentUser(req).getId()));
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User teacher = currentUser(req);
        String paperName = param(req, "paperName", "智能组卷试卷");
        int timeLimit = intParam(req, "timeLimit", 45);
        int subjectId = intParam(req, "subjectId", 0);
        double knowledgeWeight = Math.max(0, Math.min(1,
                decimalParam(req, "knowledgeWeight", new BigDecimal("0.6")).doubleValue()));

        int c1 = intParam(req, "type1", 0);
        int c2 = intParam(req, "type2", 0);
        int c3 = intParam(req, "type3", 0);
        int c4 = intParam(req, "type4", 0);
        int c5 = intParam(req, "type5", 0);
        int c6 = intParam(req, "type6", 0);
        int totalNeed = c1 + c2 + c3 + c4 + c5 + c6;
        if (totalNeed <= 0) { fail(resp, "请至少设置一种题型题量"); return; }
        if (totalNeed > 100) { fail(resp, "单次组卷题量不能超过 100 道"); return; }

        Map<Integer, Integer> typeCounts = new LinkedHashMap<>();
        typeCounts.put(1, c1); typeCounts.put(2, c2); typeCounts.put(3, c3);
        typeCounts.put(4, c4); typeCounts.put(5, c5); typeCounts.put(6, c6);

        double r1 = decimalParam(req, "ratio1", new BigDecimal("0.5")).doubleValue();
        double r2 = decimalParam(req, "ratio2", new BigDecimal("0.3")).doubleValue();
        double r3 = decimalParam(req, "ratio3", new BigDecimal("0.2")).doubleValue();
        double sum = r1 + r2 + r3;
        if (sum <= 0) { fail(resp, "难度比例之和必须大于 0"); return; }
        Map<Integer, Double> diffRatio = new LinkedHashMap<>();
        diffRatio.put(1, r1 / sum); diffRatio.put(2, r2 / sum); diffRatio.put(3, r3 / sum);

        List<Question> candidates = questionDao.findByFilter(null, null, param(req, "chapter"),
                teacher.getId(), subjectId > 0 ? subjectId : null);
        SmartPaperUtil.Result result;
        try {
            result = SmartPaperUtil.generate(candidates, typeCounts, diffRatio, knowledgeWeight);
        } catch (IllegalArgumentException e) {
            fail(resp, e.getMessage()); return;
        }

        BigDecimal totalScore = (BigDecimal) result.metrics.get("totalScore");
        String code = "P-AUTO-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            conn.setAutoCommit(false);
            int paperId;
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO paper(paper_name,total_score,time_limit,remark,teacher_id,paper_code,subject_id,difficulty,question_count) "
                    + "VALUES(?,?,?,?,?,?,?,?,?)", PreparedStatement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, paperName);
                ps.setBigDecimal(2, totalScore);
                ps.setInt(3, Math.max(5, Math.min(300, timeLimit)));
                ps.setString(4, "智能组卷生成：难度 " + (int) (r1 / sum * 100) + "/" + (int) (r2 / sum * 100)
                        + "/" + (int) (r3 / sum * 100) + "，知识点覆盖 " + result.metrics.get("knowledgeCoverage") + " 个");
                ps.setInt(5, teacher.getId());
                ps.setString(6, code);
                ps.setObject(7, subjectId > 0 ? subjectId : null);
                ps.setString(8, r2 >= r1 && r2 >= r3 ? "中等" : (r3 >= r1 ? "偏难" : "偏易"));
                ps.setInt(9, result.questions.size());
                ps.executeUpdate();
                try (java.sql.ResultSet rs = ps.getGeneratedKeys()) {
                    paperId = rs.next() ? rs.getInt(1) : 0;
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO paper_question(paper_id,question_id,sort,score) VALUES(?,?,?,?)")) {
                int sort = 1;
                for (Question q : result.questions) {
                    ps.setInt(1, paperId);
                    ps.setInt(2, q.getId());
                    ps.setInt(3, sort++);
                    ps.setBigDecimal(4, q.getScore() == null ? new BigDecimal("5.00") : q.getScore());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            conn.commit();
            LogUtil.record(req, teacher, "智能组卷", paperName + "（" + result.questions.size() + "题 / " + totalScore + "分）");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("paperId", paperId);
            out.put("paperCode", code);
            out.put("paperName", paperName);
            out.put("totalScore", totalScore);
            out.put("metrics", result.metrics);
            List<Map<String, Object>> items = new ArrayList<>();
            for (Question q : result.questions) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", q.getId());
                item.put("title", q.getTitle());
                item.put("questionType", q.getQuestionType());
                item.put("difficulty", q.getDifficulty());
                item.put("knowledge", q.getKnowledge());
                item.put("chapter", q.getChapter());
                item.put("subjectId", q.getSubjectId());
                item.put("score", q.getScore() == null ? new BigDecimal("5.00") : q.getScore());
                items.add(item);
            }
            out.put("questions", items);
            ok(resp, out);
        } catch (Exception e) {
            DBUtil.rollbackAndClose(conn);
            conn = null;
            e.printStackTrace();
            fail(resp, "生成试卷失败：" + e.getMessage(), 500);
        } finally {
            if (conn != null) DBUtil.close(conn, null, null);
        }
    }
}
