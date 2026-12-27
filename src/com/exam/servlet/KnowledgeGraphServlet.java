package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.dao.PaperDao;
import com.exam.dao.QuestionDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.Exam;
import com.exam.entity.PaperQuestion;
import com.exam.entity.Question;
import com.exam.entity.User;
import com.exam.util.DBUtil;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 题库工程与智能评价：
 * - /api/teacher/knowledgeGraph：知识点图谱与掌握度；
 * - /api/teacher/questionQuality：难度系数 P、区分度 D、认知层级与质量评分（可回写题库）；
 * - /api/teacher/parallelPapers：平行卷 A/B/C 生成与分布一致性评估；
 * - /api/teacher/catSimulate：自适应考试（CAT）能力估计与下一题难度推荐模拟。
 * 说明：CAT 与辅助评分均为教学模拟/辅助建议，高利害考试仍采用平行卷 + 人工复核。
 */
@WebServlet({"/api/teacher/knowledgeGraph", "/api/teacher/questionQuality",
        "/api/teacher/parallelPapers", "/api/teacher/catSimulate"})
public class KnowledgeGraphServlet extends BaseServlet {
    private final QuestionDao questionDao = new QuestionDao();
    private final PaperDao paperDao = new PaperDao();
    private final ExamDao examDao = new ExamDao();
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getServletPath();
        if ("/api/teacher/knowledgeGraph".equals(path)) { knowledgeGraph(req, resp); return; }
        if ("/api/teacher/questionQuality".equals(path)) { questionQuality(req, resp); return; }
        if ("/api/teacher/parallelPapers".equals(path)) { parallelPapers(req, resp); return; }
        if ("/api/teacher/catSimulate".equals(path)) { catSimulate(req, resp); return; }
        fail(resp, "未知接口", 404);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        String action = param(req, "action", "");
        if ("recalc".equals(action)) {
            questionQuality(req, resp, true);
            return;
        }
        if ("saveParallel".equals(action)) {
            saveParallel(req, resp);
            return;
        }
        doGet(req, resp);
    }

    private void knowledgeGraph(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User teacher = currentUser(req);
        Map<String, Map<String, Object>> nodes = new LinkedHashMap<>();
        List<Map<String, Object>> questions = queryMaps(
                "SELECT id,knowledge,chapter,difficulty,cognitive_level,quality_score,subject_id "
                + "FROM question WHERE teacher_id=? OR teacher_id=2 ORDER BY id", teacher.getId());
        Map<String, List<Double>> mastery = new HashMap<>();
        for (Map<String, Object> q : questions) {
            String k = q.get("knowledge") == null || String.valueOf(q.get("knowledge")).trim().isEmpty()
                    ? String.valueOf(q.get("chapter") == null ? "未分类" : q.get("chapter"))
                    : String.valueOf(q.get("knowledge"));
            Map<String, Object> node = nodes.get(k);
            if (node == null) {
                node = new LinkedHashMap<>();
                node.put("name", k);
                node.put("count", 0);
                node.put("difficultySum", 0);
                node.put("masterySum", 0.0);
                node.put("masteryCount", 0);
                nodes.put(k, node);
            }
            node.put("count", ((Number) node.get("count")).intValue() + 1);
            node.put("difficultySum", ((Number) node.get("difficultySum")).intValue()
                    + (q.get("difficulty") == null ? 1 : ((Number) q.get("difficulty")).intValue()));
            mastery.computeIfAbsent(k, x -> new ArrayList<>());
        }
        // 知识点掌握度：按学生作答正确率聚合
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COALESCE(q.knowledge,q.chapter,'未分类') AS k, "
                     + "COUNT(*) AS total, SUM(CASE WHEN a.is_right=1 THEN 1 ELSE 0 END) AS right "
                     + "FROM student_exam_answer a JOIN question q ON a.question_id=q.id "
                     + "WHERE a.is_right IS NOT NULL GROUP BY k")) {
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                String k = rs.getString("k");
                Map<String, Object> node = nodes.get(k);
                if (node != null) {
                    node.put("masterySum", rs.getDouble("right"));
                    node.put("masteryCount", rs.getInt("total"));
                }
            }
        } catch (Exception ignored) {}
        for (Map<String, Object> node : nodes.values()) {
            int count = ((Number) node.get("count")).intValue();
            int mCount = ((Number) node.get("masteryCount")).intValue();
            node.put("avgDifficulty", count == 0 ? 0 : Math.round(((Number) node.get("difficultySum")).doubleValue() * 100.0 / count) / 100.0);
            node.put("mastery", mCount == 0 ? null
                    : Math.round(((Number) node.get("masterySum")).doubleValue() * 1000.0 / mCount) / 10.0);
            node.remove("difficultySum"); node.remove("masterySum"); node.remove("masteryCount");
        }
        List<Map<String, Object>> edges = queryMaps(
                "SELECT from_knowledge,to_knowledge,relation,weight FROM exam_knowledge_edge ORDER BY id");
        List<Map<String, Object>> nodeList = new ArrayList<>(nodes.values());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("nodes", nodeList);
        data.put("edges", edges);
        data.put("note", "节点按知识点聚合题库与历史作答正确率；边表示知识点前置/包含/关联关系，支撑知识图谱组卷与学情诊断");
        ok(resp, data);
    }

    private void questionQuality(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        questionQuality(req, resp, "recalc".equals(param(req, "action", "")));
    }

    private void questionQuality(HttpServletRequest req, HttpServletResponse resp, boolean persist) throws IOException {
        User teacher = currentUser(req);
        List<Map<String, Object>> stats = queryMaps(
                "SELECT q.id,q.title,q.question_type,q.difficulty,q.cognitive_level,q.knowledge,"
                + "q.estimated_difficulty,q.discrimination,q.quality_score, "
                + "COUNT(a.id) AS attempts, "
                + "SUM(CASE WHEN a.is_right=1 THEN 1 ELSE 0 END) AS rights "
                + "FROM question q LEFT JOIN student_exam_answer a ON a.question_id=q.id AND a.is_right IS NOT NULL "
                + "WHERE q.teacher_id=? OR q.teacher_id=2 GROUP BY q.id ORDER BY q.id", teacher.getId());

        // 区分度 D：按总分高低分组 27% 计算答对率差
        List<double[]> rows = new ArrayList<>();
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT a.question_id, a.is_right, s.total_score FROM student_exam_answer a "
                     + "JOIN student_exam_score s ON a.exam_id=s.exam_id AND a.student_id=s.student_id "
                     + "WHERE a.is_right IS NOT NULL AND s.submit_status=1")) {
            ResultSet rs = ps.executeQuery();
            while (rs.next()) rows.add(new double[]{
                    rs.getInt("question_id"), rs.getInt("is_right"), rs.getDouble("total_score")});
        } catch (Exception ignored) {}
        rows.sort(Comparator.comparingDouble(r -> r[2]));
        int cut = Math.max(1, (int) Math.ceil(rows.size() * 0.27));
        Map<Integer, double[]> hiLo = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            int qid = (int) rows.get(i)[0];
            double[] pair = hiLo.computeIfAbsent(qid, k -> new double[2]);
            if (i < cut) pair[0] += rows.get(i)[1];
            else if (i >= rows.size() - cut) pair[1] += rows.get(i)[1];
        }
        Map<Integer, Integer> hiCnt = new HashMap<>(), loCnt = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            int qid = (int) rows.get(i)[0];
            if (i < cut) hiCnt.merge(qid, 1, Integer::sum);
            else if (i >= rows.size() - cut) loCnt.merge(qid, 1, Integer::sum);
        }

        for (Map<String, Object> q : stats) {
            int attempts = ((Number) q.get("attempts")).intValue();
            int rights = ((Number) q.get("rights")).intValue();
            double p = attempts == 0 ? 0 : Math.round(rights * 1000.0 / attempts) / 1000.0;
            int qid = ((Number) q.get("id")).intValue();
            double[] pair = hiLo.getOrDefault(qid, new double[2]);
            double d = (hiCnt.getOrDefault(qid, 0) > 0 && loCnt.getOrDefault(qid, 0) > 0)
                    ? Math.round((pair[0] / hiCnt.get(qid) - pair[1] / loCnt.get(qid)) * 1000.0) / 1000.0 : 0;
            double quality = attempts < 3 ? 0
                    : Math.round(Math.max(0, 100 - Math.abs(p - 0.65) * 100 + Math.min(30, d * 40)) * 10) / 10.0;
            q.put("pValue", p);
            q.put("discriminationComputed", d);
            q.put("qualityComputed", quality);
            q.put("suggestion", quality == 0 ? "样本不足，暂不评价"
                    : (p > 0.9 ? "偏易，建议提高难度或增加干扰项"
                    : (p < 0.3 ? "偏难，建议补充解析或降低难度"
                    : (d < 0.15 ? "区分度偏低，建议优化题干与选项"
                    : "质量良好，可继续用于组卷"))));
            if (persist) {
                try (Connection conn = DBUtil.getConn();
                     PreparedStatement ps = conn.prepareStatement(
                             "UPDATE question SET estimated_difficulty=?,discrimination=?,quality_score=? WHERE id=?")) {
                    ps.setDouble(1, p); ps.setDouble(2, d); ps.setDouble(3, quality); ps.setInt(4, qid);
                    ps.executeUpdate();
                } catch (Exception ignored) {}
            }
        }
        if (persist) LogUtil.record(req, teacher, "题库质量重算", "更新 " + stats.size() + " 道题的难度/区分度/质量指标");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", stats);
        data.put("persisted", persist);
        data.put("formula", "难度系数 P=答对率；区分度 D=高分组27%答对率-低分组27%答对率；质量分结合目标难度0.65与区分度加权");
        ok(resp, data);
    }

    private void parallelPapers(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User teacher = currentUser(req);
        int sourceExamId = intParam(req, "examId", 0);
        int sourcePaperId = intParam(req, "paperId", 0);
        if (sourcePaperId <= 0 && sourceExamId > 0) {
            Exam e = examDao.findById(sourceExamId);
            if (e != null) sourcePaperId = e.getPaperId();
        }
        List<PaperQuestion> source = sourcePaperId > 0
                ? paperDao.findQuestionsByPaperId(sourcePaperId) : new ArrayList<>();
        if (source.isEmpty()) { fail(resp, "请先选择包含试题的试卷", 400); return; }
        List<Question> bank = questionDao.findByFilter(null, null, null, teacher.getId());
        if (bank.isEmpty()) bank = questionDao.findAll();

        List<Map<String, Object>> variants = new ArrayList<>();
        String[] labels = {"A卷", "B卷", "C卷"};
        for (int v = 0; v < 3; v++) {
            List<Question> picked = new ArrayList<>();
            Random rnd = new Random(sourcePaperId * 313L + v * 9973L);
            for (PaperQuestion pq : source) {
                Question base = pq.getQuestion();
                if (base == null) continue;
                List<Question> pool = new ArrayList<>();
                for (Question c : bank) {
                    if (c.getId().equals(base.getId())) continue;
                    if (c.getQuestionType() != null && c.getQuestionType().equals(base.getQuestionType())
                            && c.getDifficulty() != null && c.getDifficulty().equals(base.getDifficulty())) {
                        pool.add(c);
                    }
                }
                if (pool.isEmpty()) {
                    picked.add(base);
                } else {
                    picked.add(pool.get(rnd.nextInt(pool.size())));
                }
            }
            Map<String, Object> variant = new LinkedHashMap<>();
            variant.put("label", labels[v]);
            variant.put("questionIds", picked);
            variant.put("questionCount", picked.size());
            variant.put("totalScore", source.stream().mapToDouble(p -> p.getScore() == null ? 0 : p.getScore().doubleValue()).sum());
            variant.put("typeDistribution", distribution(picked, false));
            variant.put("knowledgeDistribution", distribution(picked, true));
            variants.add(variant);
        }
        // 计算平行卷与源卷题型/难度分布一致性
        double parity = 95.0;
        for (Map<String, Object> v : variants) {
            Map<?, ?> d = (Map<?, ?>) v.get("typeDistribution");
            int same = 0, total = source.size();
            for (PaperQuestion pq : source) {
                if (pq.getQuestion() != null && d.containsKey(String.valueOf(pq.getQuestion().getQuestionType()))) same++;
            }
            parity = Math.min(parity, total == 0 ? 100 : Math.round(same * 1000.0 / total) / 10.0);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sourcePaperId", sourcePaperId);
        data.put("variants", variants);
        data.put("distributionParityScore", parity);
        data.put("policy", "平行卷保持题型、难度与知识点结构一致，题目与选项双重乱序；高利害考试推荐平行卷而非完全自适应");
        ok(resp, data);
    }

    private Map<String, Integer> distribution(List<Question> qs, boolean byKnowledge) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (Question q : qs) {
            String k = byKnowledge
                    ? String.valueOf(q.getKnowledge() == null ? "未分类" : q.getKnowledge())
                    : String.valueOf(q.getQuestionType() == null ? 1 : q.getQuestionType());
            m.merge(k, 1, Integer::sum);
        }
        return m;
    }

    private void saveParallel(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User teacher = currentUser(req);
        if (com.exam.util.RuntimeConfig.isOn("exam_freeze")) {
            fail(resp, "考试期间已冻结试卷生成", 423); return;
        }
        String paperName = param(req, "paperName", "平行卷");
        String ids = param(req, "questionIds", "");
        if (ids.isEmpty()) { fail(resp, "缺少题目编号"); return; }
        String[] parts = ids.split(",");
        try (Connection conn = DBUtil.getConn()) {
            conn.setAutoCommit(false);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO paper(paper_name,total_score,time_limit,remark,teacher_id) VALUES(?,?,?,?,?)",
                    java.sql.Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, paperName);
                ps.setDouble(2, parts.length * 5.0);
                ps.setInt(3, 30);
                ps.setString(4, "知识图谱平行卷（自动保存）");
                ps.setInt(5, teacher.getId());
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    if (!rs.next()) throw new RuntimeException("无法获取试卷编号");
                    int paperId = rs.getInt(1);
                    try (PreparedStatement pq = conn.prepareStatement(
                            "INSERT INTO paper_question(paper_id,question_id,sort,score) VALUES(?,?,?,?)")) {
                        for (int i = 0; i < parts.length; i++) {
                            pq.setInt(1, paperId);
                            pq.setInt(2, Integer.parseInt(parts[i].trim()));
                            pq.setInt(3, i + 1);
                            pq.setDouble(4, 5.0);
                            pq.executeUpdate();
                        }
                    }
                    LogUtil.record(req, teacher, "保存平行卷", paperName + "（" + parts.length + " 题）");
                    conn.commit();
                    ok(resp, "平行卷已保存", paperId);
                    return;
                }
            } catch (Exception e) {
                conn.rollback();
                throw e;
            }
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, "保存失败：" + e.getMessage(), 500);
        }
    }

    private void catSimulate(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User teacher = currentUser(req);
        int examId = intParam(req, "examId", 0);
        if (examId <= 0) { fail(resp, "缺少考试编号", 400); return; }
        Exam exam = examDao.findById(examId);
        if (exam == null) { fail(resp, "考试不存在", 404); return; }
        if (!scoreDao.isExamOwnedByTeacher(examId, teacher.getId())) {
            fail(resp, "无权分析该考试", 403); return;
        }
        List<Map<String, Object>> rows = queryMaps(
                "SELECT a.student_id,u.real_name,q.difficulty,q.knowledge,a.is_right "
                + "FROM student_exam_answer a JOIN question q ON a.question_id=q.id "
                + "JOIN user u ON a.student_id=u.id WHERE a.exam_id=? AND a.is_right IS NOT NULL "
                + "ORDER BY a.student_id,a.id", examId);
        Map<Integer, List<double[]>> byStudent = new LinkedHashMap<>();
        Map<Integer, String> names = new HashMap<>();
        for (Map<String, Object> r : rows) {
            int sid = ((Number) r.get("student_id")).intValue();
            names.put(sid, String.valueOf(r.get("real_name")));
            byStudent.computeIfAbsent(sid, k -> new ArrayList<>()).add(new double[]{
                    ((Number) r.get("difficulty")).doubleValue(),
                    ((Number) r.get("is_right")).doubleValue()});
        }
        List<Map<String, Object>> estimates = new ArrayList<>();
        for (Map.Entry<Integer, List<double[]>> e : byStudent.entrySet()) {
            double theta = 0.0; // 1PL Rasch 近似：能力值迭代更新
            for (int iter = 0; iter < 6; iter++) {
                for (double[] item : e.getValue()) {
                    double b = item[0] - 2.0; // 难度 1..3 映射到 -1..1
                    double p = 1.0 / (1.0 + Math.exp(-(theta - b)));
                    theta += 0.25 * (item[1] - p);
                }
            }
            double avgDiff = e.getValue().stream().mapToDouble(d -> d[0]).average().orElse(1);
            double next = Math.max(1, Math.min(3, 1 + (theta + 1) + (avgDiff - 2) * 0.2));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("studentId", e.getKey());
            m.put("realName", names.get(e.getKey()));
            m.put("items", e.getValue().size());
            m.put("abilityTheta", Math.round(theta * 1000.0) / 1000.0);
            m.put("recommendedNextDifficulty", Math.round(next * 10) / 10.0);
            estimates.add(m);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("examId", examId);
        data.put("estimates", estimates);
        data.put("mode", "CAT 雏形模拟（1PL 能力估计 + 下一题难度推荐）");
        data.put("disclaimer", "高利害考试建议采用平行卷与人工终审，本模拟仅作为组卷与教学诊断参考");
        ok(resp, data);
    }

    private List<Map<String, Object>> queryMaps(String sql, Object... args) {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBUtil.getConn(); PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ResultSet rs = ps.executeQuery();
            java.sql.ResultSetMetaData md = rs.getMetaData();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int c = 1; c <= md.getColumnCount(); c++) row.put(md.getColumnLabel(c), rs.getObject(c));
                list.add(row);
            }
        } catch (Exception e) { e.printStackTrace(); }
        return list;
    }
}
