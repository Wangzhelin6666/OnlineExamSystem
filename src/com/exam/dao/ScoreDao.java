package com.exam.dao;

import com.exam.entity.Question;
import com.exam.entity.StudentAnswer;
import com.exam.entity.StudentScore;
import com.exam.util.DBUtil;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 答卷保存、自动判分、阅卷与成绩查询数据访问层 */
public class ScoreDao {

    /** 保存或更新单题作答（支持考试过程中定时自动保存） */
    public boolean saveAnswer(StudentAnswer a) {
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            return saveAnswer(conn, a);
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, null, null);
        }
        return false;
    }

    public boolean saveAnswer(Connection conn, StudentAnswer a) throws Exception {
        String sql = "INSERT INTO student_exam_answer(exam_id,student_id,question_id,student_answer,is_right,score_got,submit_time,answer_seq,device_id) "
                + "VALUES(?,?,?,?,?,?,NOW(),?,?) "
                + "ON DUPLICATE KEY UPDATE student_answer=IF(VALUES(answer_seq)>=answer_seq,VALUES(student_answer),student_answer),"
                + "is_right=VALUES(is_right),score_got=VALUES(score_got),submit_time=NOW(),"
                + "answer_seq=GREATEST(answer_seq,VALUES(answer_seq)),"
                + "device_id=IF(VALUES(answer_seq)>=answer_seq,VALUES(device_id),device_id)";
        PreparedStatement pst = conn.prepareStatement(sql);
        try {
            pst.setInt(1, a.getExamId());
            pst.setInt(2, a.getStudentId());
            pst.setInt(3, a.getQuestionId());
            pst.setString(4, a.getStudentAnswer());
            if (a.getIsRight() == null) pst.setNull(5, java.sql.Types.INTEGER);
            else pst.setInt(5, a.getIsRight());
            if (a.getScoreGot() == null) pst.setNull(6, java.sql.Types.DECIMAL);
            else pst.setBigDecimal(6, a.getScoreGot());
            pst.setLong(7, a.getAnswerSeq() == null ? 0L : a.getAnswerSeq());
            pst.setString(8, a.getDeviceId());
            return pst.executeUpdate() > 0;
        } finally {
            DBUtil.closeQuietly(pst);
        }
    }

    public boolean deleteAnswers(Connection conn, int examId, int studentId) throws Exception {
        PreparedStatement pst = conn.prepareStatement(
                "DELETE FROM student_exam_answer WHERE exam_id=? AND student_id=?");
        try {
            pst.setInt(1, examId);
            pst.setInt(2, studentId);
            return pst.executeUpdate() >= 0;
        } finally {
            DBUtil.closeQuietly(pst);
        }
    }

    /** 记录首次进入答题的时间（服务端计时依据），不覆盖已有时间 */
    public boolean ensureStartAnswerTime(int examId, int studentId) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "INSERT INTO student_exam_score(exam_id,student_id,total_score,submit_status,start_answer_time) "
                    + "VALUES(?,?,0,0,NOW()) "
                    + "ON DUPLICATE KEY UPDATE start_answer_time=COALESCE(start_answer_time,NOW())");
            pst.setInt(1, examId);
            pst.setInt(2, studentId);
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean saveOrUpdateScore(StudentScore s) {
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            return saveOrUpdateScore(conn, s);
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, null, null);
        }
        return false;
    }

    public boolean saveOrUpdateScore(Connection conn, StudentScore s) throws Exception {
        String sql = "INSERT INTO student_exam_score(exam_id,student_id,total_score,submit_status,submit_time,start_answer_time) "
                + "VALUES(?,?,?,?,NOW(),NOW()) "
                + "ON DUPLICATE KEY UPDATE total_score=VALUES(total_score),submit_status=VALUES(submit_status),"
                + "submit_time=VALUES(submit_time),start_answer_time=COALESCE(start_answer_time,NOW())";
        PreparedStatement pst = conn.prepareStatement(sql);
        try {
            pst.setInt(1, s.getExamId());
            pst.setInt(2, s.getStudentId());
            pst.setBigDecimal(3, s.getTotalScore() == null ? BigDecimal.ZERO : s.getTotalScore());
            pst.setInt(4, s.getSubmitStatus() == null ? 1 : s.getSubmitStatus());
            return pst.executeUpdate() > 0;
        } finally {
            DBUtil.closeQuietly(pst);
        }
    }

    public StudentScore findScore(int examId, int studentId) {
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            return findScore(conn, examId, studentId);
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, null, null);
        }
        return null;
    }

    public StudentScore findScore(Connection conn, int examId, int studentId) throws Exception {
        PreparedStatement pst = conn.prepareStatement("SELECT * FROM student_exam_score WHERE exam_id=? AND student_id=?");
        try {
            pst.setInt(1, examId);
            pst.setInt(2, studentId);
            ResultSet rs = pst.executeQuery();
            try {
                if (!rs.next()) return null;
                StudentScore s = new StudentScore();
                s.setId(rs.getInt("id"));
                s.setExamId(rs.getInt("exam_id"));
                s.setStudentId(rs.getInt("student_id"));
                s.setTotalScore(rs.getBigDecimal("total_score"));
                s.setSubmitStatus(rs.getInt("submit_status"));
                s.setSubmitTime(rs.getTimestamp("submit_time"));
                s.setStartAnswerTime(rs.getTimestamp("start_answer_time"));
                try {
                    s.setViolationCount(rs.getObject("violation_count") == null ? 0 : rs.getInt("violation_count"));
                    s.setAutoSubmitted(rs.getObject("auto_submitted") == null ? 0 : rs.getInt("auto_submitted"));
                } catch (Exception ignored) {}
                return s;
            } finally {
                DBUtil.closeQuietly(rs);
            }
        } finally {
            DBUtil.closeQuietly(pst);
        }
    }

    /** 读取学生某场考试的全部作答（含试题信息） */
    public List<StudentAnswer> findAnswers(int examId, int studentId) {
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            return findAnswers(conn, examId, studentId);
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, null, null);
        }
        return new ArrayList<>();
    }

    public List<StudentAnswer> findAnswers(Connection conn, int examId, int studentId) throws Exception {
        List<StudentAnswer> list = new ArrayList<>();
        String sql = "SELECT a.*, q.title,q.question_type,q.option_a,q.option_b,q.option_c,q.option_d,"
                + "q.answer,q.score AS question_score,q.difficulty,q.chapter,q.teacher_id,pq.sort,"
                + "COALESCE(pq.score,q.score) AS paper_score "
                + "FROM student_exam_answer a "
                + "JOIN question q ON a.question_id=q.id "
                + "LEFT JOIN exam e ON a.exam_id=e.id "
                + "LEFT JOIN paper_question pq ON pq.paper_id=e.paper_id AND pq.question_id=a.question_id "
                + "WHERE a.exam_id=? AND a.student_id=? ORDER BY pq.sort, a.id";
        PreparedStatement pst = conn.prepareStatement(sql);
        try {
            pst.setInt(1, examId);
            pst.setInt(2, studentId);
            ResultSet rs = pst.executeQuery();
            try {
                while (rs.next()) {
                    StudentAnswer a = new StudentAnswer();
                    a.setId(rs.getInt("id"));
                    a.setExamId(rs.getInt("exam_id"));
                    a.setStudentId(rs.getInt("student_id"));
                    a.setQuestionId(rs.getInt("question_id"));
                    a.setStudentAnswer(rs.getString("student_answer"));
                    a.setIsRight(rs.getObject("is_right") == null ? null : rs.getInt("is_right"));
                    a.setScoreGot(rs.getObject("score_got") == null ? null : rs.getBigDecimal("score_got"));
                    a.setSubmitTime(rs.getTimestamp("submit_time"));
                    a.setPaperScore(rs.getBigDecimal("paper_score"));
                    try {
                        a.setAnswerSeq(rs.getObject("answer_seq") == null ? 0L : rs.getLong("answer_seq"));
                        a.setDeviceId(rs.getString("device_id"));
                    } catch (Exception ignored) {}

                    Question q = new Question();
                    q.setId(rs.getInt("question_id"));
                    q.setTitle(rs.getString("title"));
                    q.setQuestionType(rs.getInt("question_type"));
                    q.setOptionA(rs.getString("option_a"));
                    q.setOptionB(rs.getString("option_b"));
                    q.setOptionC(rs.getString("option_c"));
                    q.setOptionD(rs.getString("option_d"));
                    q.setAnswer(rs.getString("answer"));
                    q.setScore(rs.getBigDecimal("question_score"));
                    q.setDifficulty(rs.getInt("difficulty"));
                    q.setChapter(rs.getString("chapter"));
                    q.setTeacherId(rs.getInt("teacher_id"));
                    a.setQuestion(q);
                    list.add(a);
                }
            } finally {
                DBUtil.closeQuietly(rs);
            }
        } finally {
            DBUtil.closeQuietly(pst);
        }
        return list;
    }

    /** 教师批阅主观题后重新汇总该学生该场考试总分 */
    public boolean updateSubjectiveScore(int answerId, BigDecimal score) {
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            conn.setAutoCommit(false);
            PreparedStatement pst = conn.prepareStatement(
                    "UPDATE student_exam_answer SET score_got=?, is_right=NULL, submit_time=NOW() WHERE id=?");
            try {
                pst.setBigDecimal(1, score);
                pst.setInt(2, answerId);
                int rows = pst.executeUpdate();
                DBUtil.closeQuietly(pst);
                if (rows == 0) {
                    conn.rollback();
                    return false;
                }
                pst = conn.prepareStatement("SELECT exam_id,student_id FROM student_exam_answer WHERE id=?");
                pst.setInt(1, answerId);
                ResultSet rs = pst.executeQuery();
                if (rs.next()) {
                    recalcTotalScore(conn, rs.getInt("exam_id"), rs.getInt("student_id"));
                }
                DBUtil.closeQuietly(rs);
                conn.commit();
                return true;
            } catch (Exception e) {
                conn.rollback();
                throw e;
            } finally {
                DBUtil.closeQuietly(pst);
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, null, null);
        }
        return false;
    }

    /** 汇总所有已判分题目的得分（客观题自动判分 + 已批阅主观题） */
    public void recalcTotalScore(Connection conn, int examId, int studentId) throws Exception {
        PreparedStatement pst = conn.prepareStatement(
                "UPDATE student_exam_score SET total_score = COALESCE(("
                        + "SELECT SUM(score_got) FROM student_exam_answer "
                        + "WHERE exam_id=? AND student_id=? AND score_got IS NOT NULL),0) "
                        + "WHERE exam_id=? AND student_id=?");
        try {
            pst.setInt(1, examId);
            pst.setInt(2, studentId);
            pst.setInt(3, examId);
            pst.setInt(4, studentId);
            pst.executeUpdate();
        } finally {
            DBUtil.closeQuietly(pst);
        }
    }

    /** 某场考试的成绩列表（供教师查看与导出） */
    public List<Map<String, Object>> findScoresByExam(int examId) {
        List<Map<String, Object>> list = new ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            String sql = "SELECT s.*,u.username,u.real_name,c.class_name, "
                    + "(SELECT COUNT(*) FROM student_exam_answer a WHERE a.exam_id=s.exam_id "
                    + "  AND a.student_id=s.student_id AND a.score_got IS NULL "
                    + "  AND s.submit_status=1) AS pending_count "
                    + "FROM student_exam_score s JOIN user u ON s.student_id=u.id "
                    + "LEFT JOIN `class` c ON u.class_id=c.id "
                    + "WHERE s.exam_id=? ORDER BY s.total_score DESC, s.submit_time";
            pst = conn.prepareStatement(sql);
            pst.setInt(1, examId);
            rs = pst.executeQuery();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", rs.getInt("id"));
                m.put("examId", rs.getInt("exam_id"));
                m.put("studentId", rs.getInt("student_id"));
                m.put("username", rs.getString("username"));
                m.put("realName", rs.getString("real_name"));
                m.put("className", rs.getString("class_name"));
                m.put("totalScore", rs.getBigDecimal("total_score"));
                m.put("submitStatus", rs.getInt("submit_status"));
                m.put("submitTime", rs.getTimestamp("submit_time"));
                m.put("pendingCount", rs.getInt("pending_count"));
                list.add(m);
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return list;
    }

    /** 教师待批阅的主观题答卷列表 */
    public List<Map<String, Object>> findPendingSubjective(int teacherId) {
        List<Map<String, Object>> list = new ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            String sql = "SELECT a.id AS answer_id,a.exam_id,a.student_id,a.student_answer,a.score_got,"
                    + "a.submit_time,e.exam_name,q.id AS question_id,q.title,q.answer AS reference_answer,"
                    + "COALESCE(pq.score,q.score) AS full_score,u.username,u.real_name,c.class_name "
                    + "FROM student_exam_answer a "
                    + "JOIN exam e ON a.exam_id=e.id "
                    + "JOIN student_exam_score s ON s.exam_id=a.exam_id AND s.student_id=a.student_id AND s.submit_status=1 "
                    + "JOIN question q ON a.question_id=q.id "
                    + "JOIN user u ON a.student_id=u.id "
                    + "LEFT JOIN `class` c ON u.class_id=c.id "
                    + "LEFT JOIN paper_question pq ON pq.paper_id=e.paper_id AND pq.question_id=q.id "
                    + "WHERE e.teacher_id=? AND q.question_type IN (4,6) AND a.score_got IS NULL "
                    + "ORDER BY a.exam_id DESC, a.id";
            pst = conn.prepareStatement(sql);
            pst.setInt(1, teacherId);
            rs = pst.executeQuery();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("answerId", rs.getInt("answer_id"));
                m.put("examId", rs.getInt("exam_id"));
                m.put("examName", rs.getString("exam_name"));
                m.put("studentId", rs.getInt("student_id"));
                m.put("username", rs.getString("username"));
                m.put("realName", rs.getString("real_name"));
                m.put("className", rs.getString("class_name"));
                m.put("questionId", rs.getInt("question_id"));
                m.put("title", rs.getString("title"));
                m.put("studentAnswer", rs.getString("student_answer"));
                m.put("referenceAnswer", rs.getString("reference_answer"));
                m.put("fullScore", rs.getBigDecimal("full_score"));
                m.put("submitTime", rs.getTimestamp("submit_time"));
                list.add(m);
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return list;
    }

    /** 学生个人成绩列表 */
    public List<Map<String, Object>> findStudentScores(int studentId) {
        List<Map<String, Object>> list = new ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            String sql = "SELECT s.*,e.exam_name,e.start_time,e.end_time,p.paper_name,p.total_score AS full_score,"
                    + "(SELECT COUNT(*) FROM student_exam_answer a WHERE a.exam_id=s.exam_id "
                    + "  AND a.student_id=s.student_id AND a.score_got IS NULL "
                    + "  AND s.submit_status=1) AS pending_count "
                    + "FROM student_exam_score s JOIN exam e ON s.exam_id=e.id "
                    + "JOIN paper p ON e.paper_id=p.id "
                    + "WHERE s.student_id=? ORDER BY s.exam_id DESC";
            pst = conn.prepareStatement(sql);
            pst.setInt(1, studentId);
            rs = pst.executeQuery();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("examId", rs.getInt("exam_id"));
                m.put("examName", rs.getString("exam_name"));
                m.put("paperName", rs.getString("paper_name"));
                m.put("fullScore", rs.getBigDecimal("full_score"));
                m.put("startTime", rs.getTimestamp("start_time"));
                m.put("endTime", rs.getTimestamp("end_time"));
                m.put("totalScore", rs.getBigDecimal("total_score"));
                m.put("submitStatus", rs.getInt("submit_status"));
                m.put("submitTime", rs.getTimestamp("submit_time"));
                m.put("pendingCount", rs.getInt("pending_count"));
                list.add(m);
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return list;
    }

    /** 校验待批阅答卷是否属于该教师发布的考试 */
    public boolean isAnswerOwnedByTeacher(int answerId, int teacherId) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "SELECT 1 FROM student_exam_answer a JOIN exam e ON a.exam_id=e.id "
                    + "WHERE a.id=? AND e.teacher_id=?");
            pst.setInt(1, answerId);
            pst.setInt(2, teacherId);
            rs = pst.executeQuery();
            return rs.next();
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return false;
    }

    /** 校验考试是否属于该教师 */
    public boolean isExamOwnedByTeacher(int examId, int teacherId) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT 1 FROM exam WHERE id=? AND teacher_id=?");
            pst.setInt(1, examId);
            pst.setInt(2, teacherId);
            rs = pst.executeQuery();
            return rs.next();
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return false;
    }

    /** 成绩统计：参考人数、已交卷人数、最高/最低/平均分 */
    public Map<String, Object> examStats(int examId) {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("count", 0);
        stats.put("submitted", 0);
        stats.put("maxScore", BigDecimal.ZERO);
        stats.put("minScore", BigDecimal.ZERO);
        stats.put("avgScore", BigDecimal.ZERO);
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "SELECT COUNT(*) AS cnt,SUM(CASE WHEN submit_status=1 THEN 1 ELSE 0 END) AS submitted,"
                            + "MAX(CASE WHEN submit_status=1 THEN total_score END) AS max_score,"
                            + "MIN(CASE WHEN submit_status=1 THEN total_score END) AS min_score,"
                            + "AVG(CASE WHEN submit_status=1 THEN total_score END) AS avg_score "
                            + "FROM student_exam_score WHERE exam_id=?");
            pst.setInt(1, examId);
            rs = pst.executeQuery();
            if (rs.next()) {
                stats.put("count", rs.getInt("cnt"));
                stats.put("submitted", rs.getInt("submitted"));
                stats.put("maxScore", rs.getBigDecimal("max_score"));
                stats.put("minScore", rs.getBigDecimal("min_score"));
                stats.put("avgScore", rs.getBigDecimal("avg_score"));
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return stats;
    }
}
