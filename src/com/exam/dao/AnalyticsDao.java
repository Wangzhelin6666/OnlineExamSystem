package com.exam.dao;

import com.exam.util.DBUtil;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 学情分析、仪表盘、考试监控与错题本数据访问层。
 * 所有统计均使用单条聚合 SQL，避免 N+1 查询；教师数据按 teacher_id 隔离。
 */
public class AnalyticsDao {

    private static BigDecimal rate(int part, int total) {
        if (total <= 0) return BigDecimal.ZERO;
        return BigDecimal.valueOf(part).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP);
    }

    private static Map<String, Object> row(ResultSet rs, String... cols) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String c : cols) {
            Object o = rs.getObject(c);
            m.put(c, o);
        }
        return m;
    }

    /** 三角色首页仪表盘数据（统计卡 + 图表 + 待办 + 最近考试） */
    public Map<String, Object> dashboard(int role, int userId) {
        Map<String, Object> data = new LinkedHashMap<>();
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            Map<String, Object> cards = new LinkedHashMap<>();
            // 全局基础量
            cards.put("userCount", scalarInt(conn, "SELECT COUNT(*) FROM user WHERE status=1"));
            cards.put("studentCount", scalarInt(conn, "SELECT COUNT(*) FROM user WHERE role=3 AND status=1"));
            cards.put("teacherCount", scalarInt(conn, "SELECT COUNT(*) FROM user WHERE role=2 AND status=1"));
            cards.put("questionCount", scalarInt(conn, "SELECT COUNT(*) FROM question"));
            cards.put("paperCount", scalarInt(conn, "SELECT COUNT(*) FROM paper"));
            cards.put("examCount", scalarInt(conn, "SELECT COUNT(*) FROM exam"));
            cards.put("subjectCount", scalarInt(conn, "SELECT COUNT(*) FROM subject WHERE status=1"));
            cards.put("pendingMark", scalarInt(conn, "SELECT COUNT(*) FROM student_exam_answer a "
                    + "JOIN student_exam_score s ON s.exam_id=a.exam_id AND s.student_id=a.student_id AND s.submit_status=1 "
                    + "WHERE a.score_got IS NULL AND a.is_right IS NULL"));
            cards.put("pendingDispute", scalarInt(conn, "SELECT COUNT(*) FROM exam_dispute WHERE status IN (0,1)"));

            if (role == 2) {
                cards.put("myQuestionCount", scalarInt(conn, "SELECT COUNT(*) FROM question WHERE teacher_id=?", userId));
                cards.put("myPaperCount", scalarInt(conn, "SELECT COUNT(*) FROM paper WHERE teacher_id=?", userId));
                cards.put("myExamCount", scalarInt(conn, "SELECT COUNT(*) FROM exam WHERE teacher_id=?", userId));
                cards.put("myPendingMark", scalarInt(conn,
                        "SELECT COUNT(*) FROM student_exam_answer a JOIN exam e ON a.exam_id=e.id "
                        + "JOIN student_exam_score s ON s.exam_id=a.exam_id AND s.student_id=a.student_id AND s.submit_status=1 "
                        + "WHERE e.teacher_id=? AND a.score_got IS NULL AND a.is_right IS NULL", userId));
                cards.put("myPendingDispute", scalarInt(conn,
                        "SELECT COUNT(*) FROM exam_dispute d JOIN exam e ON d.exam_id=e.id "
                        + "WHERE e.teacher_id=? AND d.status IN (0,1)", userId));
            }
            if (role == 3) {
                cards.put("myExamCount", scalarInt(conn,
                        "SELECT COUNT(*) FROM student_exam_score WHERE student_id=? AND submit_status=1", userId));
                cards.put("myWrongCount", scalarInt(conn,
                        "SELECT COUNT(*) FROM student_exam_answer WHERE student_id=? AND is_right=0", userId));
                cards.put("myAvgScore", scalar(conn,
                        "SELECT ROUND(AVG(total_score),1) FROM student_exam_score WHERE student_id=? AND submit_status=1", userId));
                cards.put("myDisputeCount", scalarInt(conn,
                        "SELECT COUNT(*) FROM exam_dispute WHERE student_id=?", userId));
            }
            data.put("cards", cards);

            // 考试状态分布（环形图）
            List<Map<String, Object>> examStatus = new ArrayList<>();
            String[] statusNames = {"未开始", "进行中", "已结束"};
            String teacherWhere = role == 2 ? " WHERE teacher_id=" + userId : "";
            String statusSql = "SELECT CASE WHEN NOW()<start_time THEN 0 WHEN NOW()>end_time THEN 2 ELSE 1 END AS st, COUNT(*) AS cnt "
                    + "FROM exam" + teacherWhere + " GROUP BY st";
            int[] statusCounts = {0, 0, 0};
            try (PreparedStatement ps = conn.prepareStatement(statusSql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) statusCounts[rs.getInt("st")] = rs.getInt("cnt");
            }
            for (int i = 0; i < 3; i++) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", statusNames[i]); m.put("value", statusCounts[i]);
                examStatus.add(m);
            }
            data.put("examStatus", examStatus);

            // 题型分布（环形图）
            String tqWhere = role == 2 ? " AND teacher_id=" + userId : "";
            List<Map<String, Object>> typeDist = queryMaps(conn,
                    "SELECT question_type AS type, COUNT(*) AS cnt FROM question WHERE 1=1" + tqWhere + " GROUP BY question_type ORDER BY question_type");
            data.put("questionTypes", typeDist);

            // 各科目题目数量（柱状图）
            String subjWhere = role == 2 ? " AND q.teacher_id=" + userId : "";
            data.put("subjectCounts", queryMaps(conn,
                    "SELECT s.subject_name AS name, COUNT(q.id) AS cnt FROM subject s "
                    + "LEFT JOIN question q ON q.subject_id=s.id" + subjWhere
                    + " GROUP BY s.id, s.subject_name ORDER BY s.id"));

            // 近 7 天考试/交卷趋势（折线图）
            data.put("dailyTrend", queryMaps(conn,
                    "SELECT DATE_FORMAT(d.dt,'%m-%d') AS day, COUNT(s.id) AS cnt FROM ("
                    + " SELECT CURDATE() AS dt UNION ALL SELECT DATE_SUB(CURDATE(),INTERVAL 1 DAY)"
                    + " UNION ALL SELECT DATE_SUB(CURDATE(),INTERVAL 2 DAY)"
                    + " UNION ALL SELECT DATE_SUB(CURDATE(),INTERVAL 3 DAY)"
                    + " UNION ALL SELECT DATE_SUB(CURDATE(),INTERVAL 4 DAY)"
                    + " UNION ALL SELECT DATE_SUB(CURDATE(),INTERVAL 5 DAY)"
                    + " UNION ALL SELECT DATE_SUB(CURDATE(),INTERVAL 6 DAY)) d "
                    + "LEFT JOIN student_exam_score s ON DATE(s.submit_time)=d.dt AND s.submit_status=1 "
                    + "GROUP BY d.dt ORDER BY d.dt"));

            // 各班平均分（柱状图，仅管理员/教师）
            if (role != 3) {
                data.put("classAvg", queryMaps(conn,
                        "SELECT c.class_name AS name, COUNT(s.id) AS cnt, ROUND(AVG(s.total_score),1) AS avg_score "
                        + "FROM `class` c LEFT JOIN user u ON u.class_id=c.id AND u.role=3 "
                        + "LEFT JOIN student_exam_score s ON s.student_id=u.id AND s.submit_status=1 "
                        + "GROUP BY c.id, c.class_name ORDER BY c.id"));
            }

            // 高频错题 Top 5（错题本/学情）
            String topWhere = role == 3 ? " AND a.student_id=" + userId : "";
            data.put("topMistakes", queryMaps(conn,
                    "SELECT q.id, LEFT(q.title,42) AS title, COUNT(*) AS wrong_count, "
                    + "MAX(COALESCE(q.knowledge,q.chapter,'')) AS knowledge "
                    + "FROM student_exam_answer a JOIN question q ON a.question_id=q.id "
                    + "WHERE a.is_right=0" + topWhere + " GROUP BY q.id, q.title, q.knowledge, q.chapter "
                    + "ORDER BY wrong_count DESC, q.id LIMIT 5"));

            // 最近考试
            String recentWhere = role == 2 ? " WHERE e.teacher_id=" + userId : "";
            List<Map<String, Object>> exams = queryMaps(conn,
                    "SELECT e.id, e.exam_name, e.start_time, e.end_time, "
                    + "CASE WHEN NOW()<e.start_time THEN 0 WHEN NOW()>e.end_time THEN 2 ELSE 1 END AS status, "
                    + "p.paper_name, p.total_score, (SELECT COUNT(*) FROM student_exam_score s "
                    + "WHERE s.exam_id=e.id AND s.submit_status=1) AS submitted "
                    + "FROM exam e JOIN paper p ON e.paper_id=p.id" + recentWhere
                    + " ORDER BY e.start_time DESC LIMIT 6");
            data.put("recentExams", exams);

            // 待办事项
            List<Map<String, Object>> todos = new ArrayList<>();
            if (role == 1) {
                addTodo(todos, "待处理成绩争议", cards.get("pendingDispute"), "/admin/dispute.html");
                addTodo(todos, "待批阅主观题", cards.get("pendingMark"), "/teacher/mark.html");
            } else if (role == 2) {
                addTodo(todos, "待批阅主观题", cards.get("myPendingMark"), "/teacher/mark.html");
                addTodo(todos, "待处理成绩争议", cards.get("myPendingDispute"), "/teacher/dispute.html");
            } else {
                addTodo(todos, "我的错题数", cards.get("myWrongCount"), "/student/mistakes.html");
                addTodo(todos, "可参加考试", scalarInt(conn,
                        "SELECT COUNT(*) FROM exam WHERE NOW() BETWEEN start_time AND end_time "
                        + "AND id NOT IN (SELECT exam_id FROM student_exam_score WHERE student_id=? AND submit_status=1)", userId),
                        "/student/examList.html");
            }
            data.put("todos", todos);
            data.put("pool", DBUtil.poolStats());
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, null, null);
        }
        return data;
    }

    private void addTodo(List<Map<String, Object>> todos, String label, Object count, String href) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", label);
        m.put("count", count);
        m.put("href", href);
        todos.add(m);
    }

    /** 考试深度分析：指标、成绩分布、逐题正确率、知识点掌握度、排名 */
    public Map<String, Object> examAnalysis(int examId) {
        Map<String, Object> data = new LinkedHashMap<>();
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            Map<String, Object> exam = queryOne(conn,
                    "SELECT e.id,e.exam_name,e.start_time,e.end_time,p.paper_name,p.total_score, "
                    + "u.real_name AS teacher_name FROM exam e JOIN paper p ON e.paper_id=p.id "
                    + "LEFT JOIN user u ON e.teacher_id=u.id WHERE e.id=?", examId);
            if (exam == null) return data;
            data.put("exam", exam);

            Map<String, Object> stats = queryOne(conn,
                    "SELECT COUNT(*) AS attendees, "
                    + "SUM(CASE WHEN s.submit_status=1 THEN 1 ELSE 0 END) AS submitted, "
                    + "MAX(CASE WHEN s.submit_status=1 THEN s.total_score END) AS max_score, "
                    + "MIN(CASE WHEN s.submit_status=1 THEN s.total_score END) AS min_score, "
                    + "ROUND(AVG(CASE WHEN s.submit_status=1 THEN s.total_score END),1) AS avg_score, "
                    + "SUM(CASE WHEN s.submit_status=1 AND s.total_score >= p.total_score*0.6 THEN 1 ELSE 0 END) AS passed "
                    + "FROM student_exam_score s JOIN exam e ON s.exam_id=e.id JOIN paper p ON e.paper_id=p.id "
                    + "WHERE s.exam_id=?", examId);
            if (stats == null) stats = new LinkedHashMap<>();
            int submitted = toInt(stats.get("submitted"));
            int passed = toInt(stats.get("passed"));
            stats.put("passRate", rate(passed, submitted));
            stats.put("violations", scalarInt(conn, "SELECT COUNT(*) FROM exam_violation WHERE exam_id=?", examId));
            data.put("stats", stats);

            // 成绩分布：0-59,60-69,70-79,80-89,90-100（按比例归一化到试卷满分）
            String[] buckets = {"0-59", "60-69", "70-79", "80-89", "90-100"};
            int[] counts = new int[5];
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT total_score FROM student_exam_score WHERE exam_id=? AND submit_status=1")) {
                ps.setInt(1, examId);
                try (ResultSet rs = ps.executeQuery()) {
                    double full = exam.get("total_score") == null ? 100.0 : ((Number) exam.get("total_score")).doubleValue();
                    while (rs.next()) {
                        double pct = full > 0 ? rs.getDouble("total_score") * 100.0 / full : 0;
                        int idx = pct < 60 ? 0 : pct < 70 ? 1 : pct < 80 ? 2 : pct < 90 ? 3 : 4;
                        counts[idx]++;
                    }
                }
            }
            List<Map<String, Object>> dist = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("range", buckets[i]); m.put("count", counts[i]);
                dist.add(m);
            }
            data.put("distribution", dist);

            // 逐题正确率与得分明细
            List<Map<String, Object>> questions = queryMaps(conn,
                    "SELECT q.id, LEFT(q.title,60) AS title, q.question_type, "
                    + "COALESCE(q.knowledge,q.chapter,'未分类') AS knowledge, pq.sort, COALESCE(pq.score,q.score) AS full_score, "
                    + "COUNT(a.id) AS answered, "
                    + "SUM(CASE WHEN a.is_right=1 THEN 1 ELSE 0 END) AS correct, "
                    + "ROUND(AVG(a.score_got),1) AS avg_score "
                    + "FROM paper_question pq JOIN question q ON pq.question_id=q.id "
                    + "LEFT JOIN student_exam_answer a ON a.exam_id=? AND a.question_id=q.id "
                    + "AND a.student_id IN (SELECT student_id FROM student_exam_score WHERE exam_id=? AND submit_status=1) "
                    + "WHERE pq.paper_id=(SELECT paper_id FROM exam WHERE id=?) "
                    + "GROUP BY q.id, q.title, q.question_type, q.knowledge, q.chapter, pq.sort, pq.score, q.score "
                    + "ORDER BY pq.sort", examId, examId, examId);
            for (Map<String, Object> q : questions) {
                int answered = toInt(q.get("answered"));
                int correct = toInt(q.get("correct"));
                q.put("accuracy", rate(correct, answered));
            }
            data.put("questions", questions);

            // 知识点掌握度（雷达图：正确率百分比）
            data.put("knowledge", queryMaps(conn,
                    "SELECT COALESCE(q.knowledge,q.chapter,'未分类') AS name, "
                    + "COUNT(a.id) AS answered, SUM(CASE WHEN a.is_right=1 THEN 1 ELSE 0 END) AS correct, "
                    + "ROUND(AVG(a.score_got),1) AS avg_score "
                    + "FROM student_exam_answer a JOIN question q ON a.question_id=q.id "
                    + "JOIN student_exam_score s ON s.exam_id=a.exam_id AND s.student_id=a.student_id AND s.submit_status=1 "
                    + "WHERE a.exam_id=? AND a.is_right IS NOT NULL "
                    + "GROUP BY name ORDER BY answered DESC LIMIT 8", examId));

            // 排名明细
            data.put("ranking", queryMaps(conn,
                    "SELECT @rn:=@rn+1 AS rank_no, u.username, u.real_name, c.class_name, s.total_score, s.submit_time, "
                    + "s.violation_count, s.auto_submitted FROM student_exam_score s JOIN user u ON s.student_id=u.id "
                    + "LEFT JOIN `class` c ON u.class_id=c.id, (SELECT @rn:=0) t "
                    + "WHERE s.exam_id=? AND s.submit_status=1 "
                    + "ORDER BY s.total_score DESC, s.submit_time", examId));
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, null, null);
        }
        return data;
    }

    /** 学生错题本：按科目/知识点聚合错题，附最近一次作答与解析 */
    public List<Map<String, Object>> mistakes(int studentId, Integer subjectId, Integer questionType) {
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            StringBuilder sql = new StringBuilder(
                    "SELECT q.id AS question_id, LEFT(q.title,120) AS title, q.question_type, q.option_a, q.option_b, "
                    + "q.option_c, q.option_d, q.answer, q.analysis, COALESCE(q.knowledge,q.chapter,'未分类') AS knowledge, "
                    + "s.subject_name, e.exam_name, a.student_answer, a.submit_time, COUNT(*) AS wrong_times "
                    + "FROM student_exam_answer a JOIN question q ON a.question_id=q.id "
                    + "LEFT JOIN subject s ON q.subject_id=s.id "
                    + "LEFT JOIN exam e ON a.exam_id=e.id "
                    + "WHERE a.student_id=? AND a.is_right=0 ");
            List<Object> params = new ArrayList<>();
            params.add(studentId);
            if (subjectId != null && subjectId > 0) { sql.append(" AND q.subject_id=?"); params.add(subjectId); }
            if (questionType != null && questionType > 0) { sql.append(" AND q.question_type=?"); params.add(questionType); }
            sql.append(" GROUP BY q.id, q.title, q.question_type, q.option_a, q.option_b, q.option_c, q.option_d, "
                    + "q.answer, q.analysis, q.knowledge, q.chapter, s.subject_name, e.exam_name, a.student_answer, a.submit_time "
                    + "ORDER BY wrong_times DESC, a.submit_time DESC");
            return queryMaps(conn, sql.toString(), params.toArray());
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, null, null);
        }
        return new ArrayList<>();
    }

    /** 考试监控：参考进度、违规明细、学生实时状态 */
    public Map<String, Object> monitor(int examId) {
        Map<String, Object> data = new LinkedHashMap<>();
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            data.put("exam", queryOne(conn,
                    "SELECT e.id,e.exam_name,e.start_time,e.end_time,e.anti_cheat,e.max_violations,e.shuffle_questions,"
                    + "p.paper_name,p.time_limit,p.total_score, "
                    + "CASE WHEN NOW()<e.start_time THEN 0 WHEN NOW()>e.end_time THEN 2 ELSE 1 END AS status "
                    + "FROM exam e JOIN paper p ON e.paper_id=p.id WHERE e.id=?", examId));
            data.put("summary", queryOne(conn,
                    "SELECT COUNT(DISTINCT s.student_id) AS total, "
                    + "SUM(CASE WHEN s.submit_status=1 THEN 1 ELSE 0 END) AS submitted, "
                    + "SUM(CASE WHEN s.submit_status=0 AND s.start_answer_time IS NOT NULL THEN 1 ELSE 0 END) AS answering, "
                    + "SUM(CASE WHEN s.auto_submitted=1 THEN 1 ELSE 0 END) AS auto_submitted, "
                    + "(SELECT COUNT(*) FROM exam_violation WHERE exam_id=?) AS violations "
                    + "FROM student_exam_score s WHERE s.exam_id=?", examId, examId));
            data.put("students", queryMaps(conn,
                    "SELECT u.id AS student_id,u.username,u.real_name,c.class_name, "
                    + "s.submit_status,s.submit_time,s.start_answer_time,s.total_score,s.violation_count,s.auto_submitted, "
                    + "(SELECT COUNT(*) FROM student_exam_answer a WHERE a.exam_id=s.exam_id AND a.student_id=u.id "
                    + " AND a.student_answer IS NOT NULL AND a.student_answer<>'') AS answered_count, "
                    + "(SELECT COUNT(*) FROM paper_question pq WHERE pq.paper_id=e.paper_id) AS question_count "
                    + "FROM student_exam_score s JOIN exam e ON s.exam_id=e.id JOIN user u ON s.student_id=u.id "
                    + "LEFT JOIN `class` c ON u.class_id=c.id WHERE s.exam_id=? "
                    + "ORDER BY s.submit_status, s.violation_count DESC, u.username", examId));
            data.put("violations", queryMaps(conn,
                    "SELECT v.id,v.violation_type,v.detail,v.create_time,u.username,u.real_name,c.class_name "
                    + "FROM exam_violation v JOIN user u ON v.student_id=u.id LEFT JOIN `class` c ON u.class_id=c.id "
                    + "WHERE v.exam_id=? ORDER BY v.create_time DESC LIMIT 100", examId));
            data.put("pool", DBUtil.poolStats());
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, null, null);
        }
        return data;
    }

    /** 题库画像：供智能组卷页面展示可用题量、题型/难度/知识点分布 */
    public Map<String, Object> questionProfile(int teacherId) {
        Map<String, Object> data = new LinkedHashMap<>();
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            data.put("byType", queryMaps(conn,
                    "SELECT question_type AS type, COUNT(*) AS cnt FROM question WHERE teacher_id=? GROUP BY question_type", teacherId));
            data.put("byDifficulty", queryMaps(conn,
                    "SELECT difficulty, COUNT(*) AS cnt FROM question WHERE teacher_id=? GROUP BY difficulty", teacherId));
            data.put("byKnowledge", queryMaps(conn,
                    "SELECT COALESCE(knowledge,chapter,'未分类') AS name, COUNT(*) AS cnt "
                    + "FROM question WHERE teacher_id=? GROUP BY name ORDER BY cnt DESC LIMIT 20", teacherId));
            data.put("bySubject", queryMaps(conn,
                    "SELECT COALESCE(s.subject_name,'未分类') AS name, COUNT(*) AS cnt FROM question q "
                    + "LEFT JOIN subject s ON q.subject_id=s.id WHERE q.teacher_id=? GROUP BY s.subject_name", teacherId));
            data.put("total", scalarInt(conn, "SELECT COUNT(*) FROM question WHERE teacher_id=?", teacherId));
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, null, null);
        }
        return data;
    }

    private int scalarInt(Connection conn, String sql, Object... params) throws Exception {
        Object o = scalar(conn, sql, params);
        return o == null ? 0 : ((Number) o).intValue();
    }

    private Object scalar(Connection conn, String sql, Object... params) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getObject(1) : null;
            }
        }
    }

    private Map<String, Object> queryOne(Connection conn, String sql, Object... params) throws Exception {
        List<Map<String, Object>> list = queryMaps(conn, sql, params);
        return list.isEmpty() ? null : list.get(0);
    }

    private List<Map<String, Object>> queryMaps(Connection conn, String sql, Object... params) throws Exception {
        List<Map<String, Object>> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                int cols = rs.getMetaData().getColumnCount();
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    for (int i = 1; i <= cols; i++) {
                        m.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
                    }
                    list.add(m);
                }
            }
        }
        return list;
    }

    private int toInt(Object o) {
        return o == null ? 0 : ((Number) o).intValue();
    }
}
