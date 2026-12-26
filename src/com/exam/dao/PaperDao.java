package com.exam.dao;

import com.exam.entity.Paper;
import com.exam.entity.PaperQuestion;
import com.exam.entity.Question;
import com.exam.util.DBUtil;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/** 试卷与组卷数据访问层 */
public class PaperDao {

    /** 查询试卷中的题目（含完整试题信息，按 sort 排序） */
    public List<PaperQuestion> findQuestionsByPaperId(int paperId) {
        List<PaperQuestion> list = new ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            String sql = "SELECT pq.id,pq.paper_id,pq.question_id,pq.sort,pq.score, "
                    + "q.title,q.question_type,q.option_a,q.option_b,q.option_c,q.option_d,q.answer,"
                    + "q.score AS origin_score,q.difficulty,q.chapter,q.teacher_id "
                    + "FROM paper_question pq JOIN question q ON pq.question_id=q.id "
                    + "WHERE pq.paper_id=? ORDER BY pq.sort, pq.id";
            pst = conn.prepareStatement(sql);
            pst.setInt(1, paperId);
            rs = pst.executeQuery();
            while (rs.next()) {
                PaperQuestion pq = new PaperQuestion();
                pq.setId(rs.getInt("id"));
                pq.setPaperId(rs.getInt("paper_id"));
                pq.setQuestionId(rs.getInt("question_id"));
                pq.setSort(rs.getInt("sort"));
                pq.setScore(rs.getBigDecimal("score"));

                Question q = new Question();
                q.setId(rs.getInt("question_id"));
                q.setTitle(rs.getString("title"));
                q.setQuestionType(rs.getInt("question_type"));
                q.setOptionA(rs.getString("option_a"));
                q.setOptionB(rs.getString("option_b"));
                q.setOptionC(rs.getString("option_c"));
                q.setOptionD(rs.getString("option_d"));
                q.setAnswer(rs.getString("answer"));
                q.setScore(rs.getBigDecimal("origin_score"));
                q.setDifficulty(rs.getInt("difficulty"));
                q.setChapter(rs.getString("chapter"));
                q.setTeacherId(rs.getInt("teacher_id"));
                pq.setQuestion(q);
                list.add(pq);
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return list;
    }

    public List<Paper> findAll() {
        return findByTeacher(null);
    }

    public List<Paper> findByTeacher(Integer teacherId) {
        List<Paper> list = new ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            String sql = "SELECT p.*, (SELECT COUNT(*) FROM paper_question pq WHERE pq.paper_id=p.id) AS question_count "
                    + "FROM paper p " + (teacherId == null ? "" : "WHERE p.teacher_id=? ") + "ORDER BY p.id DESC";
            pst = conn.prepareStatement(sql);
            if (teacherId != null) pst.setInt(1, teacherId);
            rs = pst.executeQuery();
            while (rs.next()) list.add(map(rs));
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return list;
    }

    public Paper findById(int paperId) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT * FROM paper WHERE id=?");
            pst.setInt(1, paperId);
            rs = pst.executeQuery();
            return rs.next() ? map(rs) : null;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return null;
    }

    public boolean add(Paper p) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "INSERT INTO paper(paper_name,total_score,time_limit,remark,teacher_id) VALUES(?,?,?,?,?)");
            pst.setString(1, p.getPaperName());
            pst.setBigDecimal(2, p.getTotalScore() == null ? BigDecimal.ZERO : p.getTotalScore());
            pst.setInt(3, p.getTimeLimit() == null ? 30 : p.getTimeLimit());
            pst.setString(4, p.getRemark());
            pst.setInt(5, p.getTeacherId());
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean update(Paper p) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "UPDATE paper SET paper_name=?,time_limit=?,remark=? WHERE id=? AND teacher_id=?");
            pst.setString(1, p.getPaperName());
            pst.setInt(2, p.getTimeLimit() == null ? 30 : p.getTimeLimit());
            pst.setString(3, p.getRemark());
            pst.setInt(4, p.getId());
            pst.setInt(5, p.getTeacherId());
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean delete(int paperId, int teacherId) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT COUNT(*) FROM exam WHERE paper_id=?");
            pst.setInt(1, paperId);
            rs = pst.executeQuery();
            if (rs.next() && rs.getInt(1) > 0) return false;
            DBUtil.closeQuietly(rs);
            DBUtil.closeQuietly(pst);
            pst = conn.prepareStatement("DELETE FROM paper WHERE id=? AND teacher_id=?");
            pst.setInt(1, paperId);
            pst.setInt(2, teacherId);
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return false;
    }

    public boolean addQuestion(int paperId, int questionId, int sort, BigDecimal score) {
        // 规范化题序：已有题目保持原顺序，新增题目取当前最大序号+1，避免删除中间题后序号冲突
        List<PaperQuestion> current = findQuestionsByPaperId(paperId);
        int maxSort = 0;
        boolean conflict = sort <= 0;
        for (PaperQuestion pq : current) {
            if (pq.getQuestionId() == questionId) {
                sort = pq.getSort();
                conflict = false;
            }
            if (pq.getSort() == sort && pq.getQuestionId() != questionId) conflict = true;
            if (pq.getSort() > maxSort) maxSort = pq.getSort();
        }
        if (conflict) sort = maxSort + 1;
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "INSERT INTO paper_question(paper_id,question_id,sort,score) VALUES(?,?,?,?) "
                    + "ON DUPLICATE KEY UPDATE sort=VALUES(sort), score=VALUES(score)");
            pst.setInt(1, paperId);
            pst.setInt(2, questionId);
            pst.setInt(3, sort);
            pst.setBigDecimal(4, score);
            boolean ok = pst.executeUpdate() > 0;
            recalcTotalScore(paperId);
            return ok;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean removeQuestion(int paperId, int questionId) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("DELETE FROM paper_question WHERE paper_id=? AND question_id=?");
            pst.setInt(1, paperId);
            pst.setInt(2, questionId);
            boolean ok = pst.executeUpdate() > 0;
            recalcTotalScore(paperId);
            return ok;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public void recalcTotalScore(int paperId) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "UPDATE paper SET total_score = COALESCE((SELECT SUM(score) FROM paper_question WHERE paper_id=?),0) "
                    + "WHERE id=?");
            pst.setInt(1, paperId);
            pst.setInt(2, paperId);
            pst.executeUpdate();
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
    }

    private Paper map(ResultSet rs) throws Exception {
        Paper p = new Paper();
        p.setId(rs.getInt("id"));
        p.setPaperName(rs.getString("paper_name"));
        p.setTotalScore(rs.getBigDecimal("total_score"));
        p.setTimeLimit(rs.getInt("time_limit"));
        p.setRemark(rs.getString("remark"));
        p.setTeacherId(rs.getInt("teacher_id"));
        p.setCreateTime(rs.getTimestamp("create_time"));
        try {
            p.setPaperCode(rs.getString("paper_code"));
            p.setSubjectId(rs.getObject("subject_id") == null ? null : rs.getInt("subject_id"));
            p.setDifficulty(rs.getString("difficulty"));
            p.setQuestionCount(rs.getObject("question_count") == null ? 0 : rs.getInt("question_count"));
        } catch (Exception ignored) {}
        return p;
    }
}
