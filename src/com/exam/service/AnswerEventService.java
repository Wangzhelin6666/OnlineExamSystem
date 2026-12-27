package com.exam.service;

import com.exam.entity.StudentAnswer;
import com.exam.util.DBUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 答题事件流幂等处理器：
 * 1) client_event_id 唯一键保证网络重试不重复写入；
 * 2) 单调递增 seq 与服务端当前序号比较，拒绝乱序旧请求覆盖新答案；
 * 3) 事件流与最新答案在同一事务内落库，保证「不丢、不乱、可追溯」。
 */
public final class AnswerEventService {
    private AnswerEventService() {}

    public static class EventResult {
        public String status; // APPLIED / DUPLICATE / STALE
        public long serverSeq;
        public String serverAnswer;
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", status);
            m.put("serverSeq", serverSeq);
            m.put("serverAnswer", serverAnswer);
            return m;
        }
    }

    public static EventResult apply(int examId, int studentId, int questionId, String answer,
                                    long seq, String clientEventId, long clientTs,
                                    String deviceId, String deviceFp, String ip) throws Exception {
        if (answer == null) answer = "";
        if (answer.length() > 20000) answer = answer.substring(0, 20000);
        EventResult result = new EventResult();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            conn.setAutoCommit(false);

            if (clientEventId != null && !clientEventId.isEmpty()) {
                pst = conn.prepareStatement(
                        "SELECT seq FROM exam_answer_event WHERE exam_id=? AND student_id=? AND client_event_id=?");
                pst.setInt(1, examId); pst.setInt(2, studentId); pst.setString(3, clientEventId);
                rs = pst.executeQuery();
                if (rs.next()) {
                    result.status = "DUPLICATE";
                    result.serverSeq = rs.getLong("seq");
                    DBUtil.closeQuietly(rs); DBUtil.closeQuietly(pst);
                    pst = conn.prepareStatement(
                            "SELECT student_answer,answer_seq FROM student_exam_answer "
                            + "WHERE exam_id=? AND student_id=? AND question_id=?");
                    pst.setInt(1, examId); pst.setInt(2, studentId); pst.setInt(3, questionId);
                    rs = pst.executeQuery();
                    if (rs.next()) {
                        result.serverSeq = rs.getLong("answer_seq");
                        result.serverAnswer = rs.getString("student_answer");
                    }
                    conn.commit();
                    return result;
                }
                DBUtil.closeQuietly(rs); DBUtil.closeQuietly(pst);
            }

            long currentSeq = 0;
            String currentAnswer = "";
            pst = conn.prepareStatement(
                    "SELECT student_answer,answer_seq FROM student_exam_answer "
                    + "WHERE exam_id=? AND student_id=? AND question_id=?");
            pst.setInt(1, examId); pst.setInt(2, studentId); pst.setInt(3, questionId);
            rs = pst.executeQuery();
            if (rs.next()) {
                currentSeq = rs.getLong("answer_seq");
                currentAnswer = rs.getString("student_answer");
            }
            DBUtil.closeQuietly(rs); DBUtil.closeQuietly(pst);

            // 乱序旧请求拒绝覆盖新答案（seq=0 为旧版接口兼容）
            if (seq > 0 && currentSeq > 0 && seq < currentSeq) {
                result.status = "STALE";
                result.serverSeq = currentSeq;
                result.serverAnswer = currentAnswer;
                conn.commit();
                return result;
            }
            long effectiveSeq = Math.max(seq, currentSeq + 1);

            if (clientEventId != null && !clientEventId.isEmpty()) {
                pst = conn.prepareStatement(
                        "INSERT IGNORE INTO exam_answer_event(exam_id,student_id,question_id,client_event_id,"
                        + "seq,answer,client_ts,device_id) VALUES(?,?,?,?,?,?,?,?)");
                pst.setInt(1, examId); pst.setInt(2, studentId); pst.setInt(3, questionId);
                pst.setString(4, clientEventId.length() > 64 ? clientEventId.substring(0, 64) : clientEventId);
                pst.setLong(5, effectiveSeq);
                pst.setString(6, answer);
                pst.setLong(7, clientTs);
                pst.setString(8, deviceId);
                pst.executeUpdate();
                DBUtil.closeQuietly(pst);
            }

            StudentAnswer a = new StudentAnswer();
            a.setExamId(examId);
            a.setStudentId(studentId);
            a.setQuestionId(questionId);
            a.setStudentAnswer(answer);
            a.setAnswerSeq(effectiveSeq);
            a.setDeviceId(deviceId == null ? deviceFp : deviceId);
            new com.exam.dao.ScoreDao().saveAnswer(conn, a);

            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE student_exam_score SET device_id=?,first_device_fp=COALESCE(first_device_fp,?) "
                    + "WHERE exam_id=? AND student_id=?")) {
                ps.setString(1, deviceId);
                ps.setString(2, deviceFp);
                ps.setInt(3, examId);
                ps.setInt(4, studentId);
                ps.executeUpdate();
            }

            if (effectiveSeq % 25 == 0) {
                com.exam.util.AdmissionService.audit(examId, studentId, "ANSWER_CHECKPOINT", "SERVER",
                        0, "LOG", deviceFp, ip, "答题事件流校验点 seq=" + effectiveSeq);
            }
            conn.commit();
            result.status = "APPLIED";
            result.serverSeq = effectiveSeq;
            result.serverAnswer = answer;
            return result;
        } catch (Exception e) {
            DBUtil.rollbackAndClose(conn);
            throw e;
        } finally {
            if (conn != null) DBUtil.close(conn, null, null);
        }
    }
}
