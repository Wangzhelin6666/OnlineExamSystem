package com.exam.util;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 历史答卷分层归档：将已结束考试的答卷与成绩快照转为冷存储 JSON，
 * 支撑「在线热表轻量化 + 历史数据低成本留存」的存储分层策略。
 * 归档不删除原始业务表，保证可审计与可回溯。
 */
public final class ArchiveService {
    private ArchiveService() {}

    public static Map<String, Object> archiveExam(int examId) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT exam_name,end_time FROM exam WHERE id=?");
            pst.setInt(1, examId);
            rs = pst.executeQuery();
            if (!rs.next()) throw new RuntimeException("考试不存在：" + examId);
            String examName = rs.getString("exam_name");
            Date endTime = rs.getTimestamp("end_time");
            if (endTime != null && endTime.after(new Date())) {
                throw new RuntimeException("考试尚未结束，不允许归档");
            }
            DBUtil.closeQuietly(rs); DBUtil.closeQuietly(pst);

            StringBuilder json = new StringBuilder("{\"examId\":").append(examId)
                    .append(",\"examName\":\"").append(escape(examName)).append("\",\"scores\":[");
            pst = conn.prepareStatement(
                    "SELECT s.student_id,u.username,u.real_name,s.total_score,s.submit_status,s.submit_time,"
                    + "s.violation_count,s.auto_submitted FROM student_exam_score s "
                    + "LEFT JOIN user u ON s.student_id=u.id WHERE s.exam_id=? ORDER BY s.student_id");
            pst.setInt(1, examId);
            rs = pst.executeQuery();
            int studentCount = 0;
            while (rs.next()) {
                if (studentCount++ > 0) json.append(",");
                json.append("{\"studentId\":").append(rs.getInt("student_id"))
                        .append(",\"username\":\"").append(escape(rs.getString("username"))).append("\"")
                        .append(",\"totalScore\":").append(rs.getBigDecimal("total_score"))
                        .append(",\"submitted\":").append(rs.getInt("submit_status"))
                        .append(",\"violations\":").append(rs.getInt("violation_count"))
                        .append(",\"autoSubmitted\":").append(rs.getInt("auto_submitted")).append("}");
            }
            json.append("],\"answers\":[");
            DBUtil.closeQuietly(rs); DBUtil.closeQuietly(pst);
            pst = conn.prepareStatement(
                    "SELECT student_id,question_id,student_answer,is_right,score_got FROM student_exam_answer "
                    + "WHERE exam_id=? ORDER BY student_id,question_id");
            pst.setInt(1, examId);
            rs = pst.executeQuery();
            int answerCount = 0;
            while (rs.next()) {
                if (answerCount++ > 0) json.append(",");
                json.append("{\"studentId\":").append(rs.getInt("student_id"))
                        .append(",\"questionId\":").append(rs.getInt("question_id"))
                        .append(",\"answer\":\"").append(escape(rs.getString("student_answer"))).append("\"")
                        .append(",\"isRight\":").append(rs.getObject("is_right") == null ? "null" : rs.getInt("is_right"))
                        .append(",\"scoreGot\":").append(rs.getObject("score_got") == null ? "null" : rs.getBigDecimal("score_got"))
                        .append("}");
            }
            json.append("]}");
            String payload = json.toString();

            DBUtil.closeQuietly(rs); DBUtil.closeQuietly(pst);
            pst = conn.prepareStatement(
                    "INSERT INTO exam_archive(exam_id,exam_name,student_count,answer_count,archive_size,storage_tier,payload) "
                    + "VALUES(?,?,?,?,?,'COLD_JSON',?) ON DUPLICATE KEY UPDATE exam_name=VALUES(exam_name),"
                    + "student_count=VALUES(student_count),answer_count=VALUES(answer_count),"
                    + "archive_size=VALUES(archive_size),payload=VALUES(payload),create_time=NOW()");
            pst.setInt(1, examId);
            pst.setString(2, examName);
            pst.setInt(3, studentCount);
            pst.setInt(4, answerCount);
            pst.setLong(5, payload.getBytes("UTF-8").length);
            pst.setString(6, payload);
            pst.executeUpdate();

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("examId", examId);
            result.put("examName", examName);
            result.put("studentCount", studentCount);
            result.put("answerCount", answerCount);
            result.put("archiveSize", payload.getBytes("UTF-8").length);
            result.put("storageTier", "COLD_JSON");
            return result;
        } catch (Exception e) {
            throw new RuntimeException(e.getMessage());
        } finally {
            DBUtil.close(conn, pst, rs);
        }
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "");
    }
}
