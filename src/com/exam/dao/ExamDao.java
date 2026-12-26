package com.exam.dao;

import com.exam.entity.Exam;
import com.exam.util.DBUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** 考试安排数据访问层 */
public class ExamDao {

    /** 按当前时间计算考试状态：0未开始 1进行中 2已结束 */
    public static int computeStatus(Exam exam) {
        if (exam == null || exam.getStartTime() == null || exam.getEndTime() == null) return 2;
        Date now = new Date();
        if (now.before(exam.getStartTime())) return 0;
        if (now.after(exam.getEndTime())) return 2;
        return 1;
    }

    public List<Exam> findAll() {
        return findByTeacher(null);
    }

    public List<Exam> findByTeacher(Integer teacherId) {
        List<Exam> list = new ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            String sql = "SELECT e.*, p.paper_name, p.time_limit, p.total_score, u.real_name AS teacher_name "
                    + "FROM exam e JOIN paper p ON e.paper_id=p.id LEFT JOIN user u ON e.teacher_id=u.id "
                    + (teacherId == null ? "" : "WHERE e.teacher_id=? ") + "ORDER BY e.id DESC";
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

    public Exam findById(int id) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            String sql = "SELECT e.*, p.paper_name, p.time_limit, p.total_score, u.real_name AS teacher_name "
                    + "FROM exam e JOIN paper p ON e.paper_id=p.id LEFT JOIN user u ON e.teacher_id=u.id "
                    + "WHERE e.id=?";
            pst = conn.prepareStatement(sql);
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

    public boolean add(Exam e) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "INSERT INTO exam(paper_id,exam_name,start_time,end_time,allow_retry,teacher_id,status,"
                    + "subject_id,anti_cheat,max_violations,shuffle_questions,show_answer,exam_desc) "
                    + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)");
            pst.setInt(1, e.getPaperId());
            pst.setString(2, e.getExamName());
            pst.setTimestamp(3, new java.sql.Timestamp(e.getStartTime().getTime()));
            pst.setTimestamp(4, new java.sql.Timestamp(e.getEndTime().getTime()));
            pst.setInt(5, e.getAllowRetry() == null ? 0 : e.getAllowRetry());
            pst.setInt(6, e.getTeacherId());
            pst.setInt(7, computeStatus(e));
            pst.setObject(8, e.getSubjectId());
            pst.setInt(9, e.getAntiCheat() == null ? 1 : e.getAntiCheat());
            pst.setInt(10, e.getMaxViolations() == null ? 3 : e.getMaxViolations());
            pst.setInt(11, e.getShuffleQuestions() == null ? 0 : e.getShuffleQuestions());
            pst.setInt(12, e.getShowAnswer() == null ? 1 : e.getShowAnswer());
            pst.setString(13, e.getExamDesc());
            return pst.executeUpdate() > 0;
        } catch (Exception err) {
            err.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean update(Exam e) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "UPDATE exam SET exam_name=?,paper_id=?,start_time=?,end_time=?,allow_retry=?,status=?, "
                    + "subject_id=?,anti_cheat=?,max_violations=?,shuffle_questions=?,show_answer=?,exam_desc=? "
                    + "WHERE id=? AND teacher_id=?");
            pst.setString(1, e.getExamName());
            pst.setInt(2, e.getPaperId());
            pst.setTimestamp(3, new java.sql.Timestamp(e.getStartTime().getTime()));
            pst.setTimestamp(4, new java.sql.Timestamp(e.getEndTime().getTime()));
            pst.setInt(5, e.getAllowRetry() == null ? 0 : e.getAllowRetry());
            pst.setInt(6, computeStatus(e));
            pst.setObject(7, e.getSubjectId());
            pst.setInt(8, e.getAntiCheat() == null ? 1 : e.getAntiCheat());
            pst.setInt(9, e.getMaxViolations() == null ? 3 : e.getMaxViolations());
            pst.setInt(10, e.getShuffleQuestions() == null ? 0 : e.getShuffleQuestions());
            pst.setInt(11, e.getShowAnswer() == null ? 1 : e.getShowAnswer());
            pst.setString(12, e.getExamDesc());
            pst.setInt(13, e.getId());
            pst.setInt(14, e.getTeacherId());
            return pst.executeUpdate() > 0;
        } catch (Exception err) {
            err.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean delete(int examId, int teacherId) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("DELETE FROM exam WHERE id=? AND teacher_id=?");
            pst.setInt(1, examId);
            pst.setInt(2, teacherId);
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            // 已有学生作答记录时禁止删除
            return false;
        } finally {
            DBUtil.close(conn, pst, null);
        }
    }

    private Exam map(ResultSet rs) throws Exception {
        Exam e = new Exam();
        e.setId(rs.getInt("id"));
        e.setPaperId(rs.getInt("paper_id"));
        e.setExamName(rs.getString("exam_name"));
        e.setStartTime(rs.getTimestamp("start_time"));
        e.setEndTime(rs.getTimestamp("end_time"));
        e.setAllowRetry(rs.getInt("allow_retry"));
        e.setTeacherId(rs.getInt("teacher_id"));
        e.setStatus(rs.getInt("status"));
        e.setCreateTime(rs.getTimestamp("create_time"));
        try {
            e.setSubjectId(rs.getObject("subject_id") == null ? null : rs.getInt("subject_id"));
            e.setAntiCheat(rs.getObject("anti_cheat") == null ? 1 : rs.getInt("anti_cheat"));
            e.setMaxViolations(rs.getObject("max_violations") == null ? 3 : rs.getInt("max_violations"));
            e.setShuffleQuestions(rs.getObject("shuffle_questions") == null ? 0 : rs.getInt("shuffle_questions"));
            e.setShowAnswer(rs.getObject("show_answer") == null ? 1 : rs.getInt("show_answer"));
            e.setExamDesc(rs.getString("exam_desc"));
        } catch (Exception ignored) {}
        try {
            e.setPaper(new com.exam.entity.Paper());
            e.getPaper().setPaperName(rs.getString("paper_name"));
            e.getPaper().setTimeLimit(rs.getInt("time_limit"));
            e.getPaper().setTotalScore(rs.getBigDecimal("total_score"));
        } catch (Exception ignored) {}
        return e;
    }
}
