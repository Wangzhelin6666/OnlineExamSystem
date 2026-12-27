package com.exam.util;

import com.exam.entity.Exam;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.Date;
import java.util.Map;

/**
 * 统一考试时间窗口计算：
 * - 个人答题起算时间不得早于考试开始时间（含错峰准入偏移），
 *   避免历史/预写入的 start_answer_time 提前吞掉考生答题时间；
 * - 个人截止时间 = min(有效起算时间 + 试卷限时, 考试结束时间)；
 * - 对异常早于准入时间的记录提供自动校正并落库。
 */
public final class ExamTimeService {
    private ExamTimeService() {}

    /** 该考生最早可开始答题的时间：考试开始时间 + 错峰准入偏移 */
    public static Date minStart(Exam exam, int studentId) {
        long admit = exam.getStartTime() == null ? 0 : exam.getStartTime().getTime();
        Map<String, Object> c = AdmissionService.candidate(exam.getId(), studentId);
        if (c != null && c.get("admitOffsetSec") != null) {
            admit += ((Number) c.get("admitOffsetSec")).longValue() * 1000L;
        }
        return new Date(admit);
    }

    /**
     * 有效起算时间：不早于准入时间；若记录早于准入（预写入/历史异常），
     * 则以考生实际开始作答的时刻为准，避免长期开放考试被误判为已超时。
     */
    public static Date effectiveStart(Exam exam, int studentId, Date startAnswer) {
        Date floor = minStart(exam, studentId);
        if (startAnswer != null && !startAnswer.before(floor)) return startAnswer;
        Date now = new Date();
        return now.before(floor) ? floor : now;
    }

    public static int timeLimitMinutes(Exam exam) {
        return exam.getPaper() == null || exam.getPaper().getTimeLimit() == null
                ? 30 : exam.getPaper().getTimeLimit();
    }

    public static Date deadline(Exam exam, int studentId, Date startAnswer) {
        return deadline(exam, studentId, startAnswer, 0L);
    }

    public static Date deadline(Exam exam, int studentId, Date startAnswer, long graceMillis) {
        Date eff = effectiveStart(exam, studentId, startAnswer);
        Date d = new Date(eff.getTime() + timeLimitMinutes(exam) * 60_000L + graceMillis);
        if (exam.getEndTime() != null && d.after(exam.getEndTime())) d = exam.getEndTime();
        return d;
    }

    /** 若 start_answer_time 早于准入时间则校正落库，返回校正后的有效起算时间 */
    public static Date normalizeStart(Exam exam, int studentId, Date startAnswer) {
        Date eff = effectiveStart(exam, studentId, startAnswer);
        if (startAnswer != null && !startAnswer.before(eff)) return startAnswer;
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE student_exam_score SET start_answer_time=? "
                     + "WHERE exam_id=? AND student_id=? AND (start_answer_time IS NULL OR start_answer_time < ?)")) {
            ps.setTimestamp(1, new java.sql.Timestamp(eff.getTime()));
            ps.setInt(2, exam.getId());
            ps.setInt(3, studentId);
            ps.setTimestamp(4, new java.sql.Timestamp(eff.getTime()));
            ps.executeUpdate();
        } catch (Exception e) {
            System.err.println("[ExamTimeService] 校正起算时间失败: " + e.getMessage());
        }
        return eff;
    }
}
