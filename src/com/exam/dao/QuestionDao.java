package com.exam.dao;

import com.exam.entity.Question;
import com.exam.util.DBUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/** 题库数据访问层 */
public class QuestionDao {

    public List<Question> findAll() {
        return findByFilter(null, null, null, null);
    }

    public List<Question> findByFilter(Integer questionType, Integer difficulty, String chapter, Integer teacherId) {
        return findByFilter(questionType, difficulty, chapter, teacherId, null);
    }

    public List<Question> findByFilter(Integer questionType, Integer difficulty, String chapter,
                                       Integer teacherId, Integer subjectId) {
        List<Question> list = new ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            StringBuilder sql = new StringBuilder("SELECT * FROM question WHERE 1=1");
            List<Object> params = new ArrayList<>();
            if (questionType != null && questionType > 0) {
                sql.append(" AND question_type=?"); params.add(questionType);
            }
            if (difficulty != null && difficulty > 0) {
                sql.append(" AND difficulty=?"); params.add(difficulty);
            }
            if (chapter != null && !chapter.trim().isEmpty()) {
                sql.append(" AND chapter LIKE ?"); params.add("%" + chapter.trim() + "%");
            }
            if (teacherId != null && teacherId > 0) {
                sql.append(" AND teacher_id=?"); params.add(teacherId);
            }
            if (subjectId != null && subjectId > 0) {
                sql.append(" AND subject_id=?"); params.add(subjectId);
            }
            sql.append(" ORDER BY id DESC");
            pst = conn.prepareStatement(sql.toString());
            for (int i = 0; i < params.size(); i++) pst.setObject(i + 1, params.get(i));
            rs = pst.executeQuery();
            while (rs.next()) list.add(map(rs));
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return list;
    }

    public Question findById(int id) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT * FROM question WHERE id=?");
            pst.setInt(1, id);
            rs = pst.executeQuery();
            return rs.next() ? map(rs) : null;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return null;
    }

    public boolean add(Question q) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            String sql = "INSERT INTO question(title,question_type,option_a,option_b,option_c,option_d,"
                    + "answer,score,difficulty,chapter,teacher_id,subject_id,knowledge,analysis) "
                    + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
            pst = conn.prepareStatement(sql);
            pst.setString(1, q.getTitle());
            pst.setInt(2, q.getQuestionType());
            pst.setString(3, q.getOptionA());
            pst.setString(4, q.getOptionB());
            pst.setString(5, q.getOptionC());
            pst.setString(6, q.getOptionD());
            pst.setString(7, q.getAnswer());
            pst.setBigDecimal(8, q.getScore());
            pst.setInt(9, q.getDifficulty() == null ? 1 : q.getDifficulty());
            pst.setString(10, q.getChapter());
            pst.setInt(11, q.getTeacherId());
            pst.setObject(12, q.getSubjectId());
            pst.setString(13, q.getKnowledge());
            pst.setString(14, q.getAnalysis());
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean update(Question q) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            String sql = "UPDATE question SET title=?,question_type=?,option_a=?,option_b=?,option_c=?,"
                    + "option_d=?,answer=?,score=?,difficulty=?,chapter=?,subject_id=?,knowledge=?,analysis=? "
                    + "WHERE id=? AND teacher_id=?";
            pst = conn.prepareStatement(sql);
            pst.setString(1, q.getTitle());
            pst.setInt(2, q.getQuestionType());
            pst.setString(3, q.getOptionA());
            pst.setString(4, q.getOptionB());
            pst.setString(5, q.getOptionC());
            pst.setString(6, q.getOptionD());
            pst.setString(7, q.getAnswer());
            pst.setBigDecimal(8, q.getScore());
            pst.setInt(9, q.getDifficulty() == null ? 1 : q.getDifficulty());
            pst.setString(10, q.getChapter());
            pst.setObject(11, q.getSubjectId());
            pst.setString(12, q.getKnowledge());
            pst.setString(13, q.getAnalysis());
            pst.setInt(14, q.getId());
            pst.setInt(15, q.getTeacherId());
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    /** 批量导入试题（单次事务，任一行非法则整体回滚） */
    public int batchAdd(List<Question> list) throws Exception {
        Connection conn = null;
        try {
            conn = DBUtil.getConn();
            conn.setAutoCommit(false);
            String sql = "INSERT INTO question(title,question_type,option_a,option_b,option_c,option_d,"
                    + "answer,score,difficulty,chapter,teacher_id,subject_id,knowledge,analysis) "
                    + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
            try (PreparedStatement pst = conn.prepareStatement(sql)) {
                for (Question q : list) {
                    pst.setString(1, q.getTitle());
                    pst.setInt(2, q.getQuestionType());
                    pst.setString(3, q.getOptionA());
                    pst.setString(4, q.getOptionB());
                    pst.setString(5, q.getOptionC());
                    pst.setString(6, q.getOptionD());
                    pst.setString(7, q.getAnswer());
                    pst.setBigDecimal(8, q.getScore());
                    pst.setInt(9, q.getDifficulty() == null ? 1 : q.getDifficulty());
                    pst.setString(10, q.getChapter());
                    pst.setInt(11, q.getTeacherId());
                    pst.setObject(12, q.getSubjectId());
                    pst.setString(13, q.getKnowledge());
                    pst.setString(14, q.getAnalysis());
                    pst.addBatch();
                }
                pst.executeBatch();
            }
            conn.commit();
            return list.size();
        } catch (Exception e) {
            DBUtil.rollbackAndClose(conn);
            conn = null;
            throw e;
        } finally {
            if (conn != null) DBUtil.close(conn, null, null);
        }
    }

    /** 已被试卷引用的试题不允许删除，防止破坏历史试卷 */
    public boolean delete(int id, int teacherId) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT COUNT(*) FROM paper_question WHERE question_id=?");
            pst.setInt(1, id);
            rs = pst.executeQuery();
            if (rs.next() && rs.getInt(1) > 0) return false;
            DBUtil.closeQuietly(rs);
            DBUtil.closeQuietly(pst);
            pst = conn.prepareStatement("DELETE FROM question WHERE id=? AND teacher_id=?");
            pst.setInt(1, id);
            pst.setInt(2, teacherId);
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return false;
    }

    private Question map(ResultSet rs) throws Exception {
        Question q = new Question();
        q.setId(rs.getInt("id"));
        q.setTitle(rs.getString("title"));
        q.setQuestionType(rs.getInt("question_type"));
        q.setOptionA(rs.getString("option_a"));
        q.setOptionB(rs.getString("option_b"));
        q.setOptionC(rs.getString("option_c"));
        q.setOptionD(rs.getString("option_d"));
        q.setAnswer(rs.getString("answer"));
        q.setScore(rs.getBigDecimal("score"));
        q.setDifficulty(rs.getInt("difficulty"));
        q.setChapter(rs.getString("chapter"));
        q.setTeacherId(rs.getInt("teacher_id"));
        q.setCreateTime(rs.getTimestamp("create_time"));
        q.setSubjectId(rs.getObject("subject_id") == null ? null : rs.getInt("subject_id"));
        q.setKnowledge(rs.getString("knowledge"));
        q.setAnalysis(rs.getString("analysis"));
        return q;
    }
}
