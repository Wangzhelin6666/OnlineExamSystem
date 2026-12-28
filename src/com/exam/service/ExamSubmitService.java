package com.exam.service;

import com.exam.dao.ExamDao;
import com.exam.dao.PaperDao;
import com.exam.dao.QuestionDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.Exam;
import com.exam.entity.PaperQuestion;
import com.exam.entity.Question;
import com.exam.entity.StudentAnswer;
import com.exam.entity.StudentScore;
import com.exam.entity.User;
import com.exam.util.DBUtil;
import com.exam.util.LogUtil;

import javax.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.sql.Connection;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 交卷与判分统一服务：供学生正常交卷、超时/违规自动交卷、教师强制交卷复用，
 * 保证三种入口的判分规则与事务一致性完全相同。
 */
public final class ExamSubmitService {

    private final ExamDao examDao = new ExamDao();
    private final PaperDao paperDao = new PaperDao();
    private final QuestionDao questionDao = new QuestionDao();
    private final ScoreDao scoreDao = new ScoreDao();

    public static class SubmitException extends RuntimeException {
        public final int code;
        public SubmitException(String msg, int code) { super(msg); this.code = code; }
    }

    /** 交卷判分；force=true 时跳过考试时间与重复交卷限制（教师强制交卷） */
    public Map<String, Object> submit(int examId, int studentId, Map<Integer, String> answers,
                                      boolean autoSubmitted, boolean force,
                                      HttpServletRequest req, User operator) {
        Exam exam = examDao.findById(examId);
        if (exam == null) throw new SubmitException("考试不存在", 404);
        if (!force && ExamDao.computeStatus(exam) != 1) {
            throw new SubmitException("考试不在开放时间内，交卷失败", 403);
        }
        if (!force && com.exam.util.AdmissionService.isExamFrozen(examId)) {
            throw new SubmitException("考点已启动答卷冻结应急措施，暂不允许交卷", 423);
        }
        StudentScore oldScore = scoreDao.findScore(examId, studentId);
        boolean allowRetry = exam.getAllowRetry() != null && exam.getAllowRetry() == 1;
        if (!force && oldScore != null && oldScore.getSubmitStatus() != null
                && oldScore.getSubmitStatus() == 1 && !allowRetry) {
            throw new SubmitException("该考试已提交，不允许重复交卷", 403);
        }
        if (!force && oldScore != null) {
            Date startAnswer = com.exam.util.ExamTimeService.normalizeStart(
                    exam, studentId, oldScore.getStartAnswerTime());
            Date deadline = com.exam.util.ExamTimeService.deadline(exam, studentId, startAnswer, 5_000L);
            if (new Date().after(deadline)) {
                throw new SubmitException("答题时间已结束，系统已拒绝本次交卷", 403);
            }
        }

        List<PaperQuestion> pqList = paperDao.findQuestionsByPaperId(exam.getPaperId());
        Connection conn = null;
        BigDecimal objectiveTotal = BigDecimal.ZERO;
        int pendingSubjective = 0;
        try {
            conn = DBUtil.getConn();
            conn.setAutoCommit(false);
            if (oldScore != null && oldScore.getSubmitStatus() != null && oldScore.getSubmitStatus() == 1) {
                scoreDao.deleteAnswers(conn, examId, studentId);
            }
            for (PaperQuestion pq : pqList) {
                Question q = questionDao.findById(pq.getQuestionId());
                if (q == null) continue;
                int type = q.getQuestionType() == null ? 1 : q.getQuestionType();
                String stuAnswer = answers.get(q.getId());
                if (stuAnswer == null) stuAnswer = "";
                stuAnswer = stuAnswer.trim();

                StudentAnswer ans = new StudentAnswer();
                ans.setExamId(examId);
                ans.setStudentId(studentId);
                ans.setQuestionId(q.getId());
                ans.setStudentAnswer(stuAnswer);
                // 交卷为最终权威版本，使用毫秒级序号确保覆盖任何在途的旧自动保存事件
                ans.setAnswerSeq(System.currentTimeMillis());

                if (type == 4 || type == 6) {
                    // 简答题与编程题由教师批阅
                    ans.setIsRight(null);
                    ans.setScoreGot(null);
                    pendingSubjective++;
                } else {
                    boolean right = grade(type, stuAnswer, q.getAnswer());
                    ans.setIsRight(right ? 1 : 0);
                    ans.setScoreGot(right ? pq.getScore() : BigDecimal.ZERO);
                    if (right) objectiveTotal = objectiveTotal.add(pq.getScore());
                }
                scoreDao.saveAnswer(conn, ans);
            }

            StudentScore score = new StudentScore();
            score.setExamId(examId);
            score.setStudentId(studentId);
            score.setTotalScore(objectiveTotal);
            score.setSubmitStatus(1);
            scoreDao.saveOrUpdateScore(conn, score);

            try (java.sql.PreparedStatement ps = conn.prepareStatement(
                    "UPDATE student_exam_score SET auto_submitted=?, start_answer_time=COALESCE(start_answer_time,NOW()) "
                    + "WHERE exam_id=? AND student_id=?")) {
                ps.setInt(1, autoSubmitted ? 1 : 0);
                ps.setInt(2, examId);
                ps.setInt(3, studentId);
                ps.executeUpdate();
            }
            conn.commit();
            if (req != null && operator != null) {
                LogUtil.record(req, operator, autoSubmitted ? "自动交卷" : (force ? "强制交卷" : "提交试卷"),
                        "考试：" + exam.getExamName() + "，客观题得分：" + objectiveTotal);
                String fp = com.exam.util.AdmissionService.deviceFingerprint(req, req.getParameter("deviceId"));
                com.exam.util.AdmissionService.audit(examId, studentId, "SUBMIT", "SERVER", 0, "LOG",
                        fp, LogUtil.clientIp(req), "交卷完成，客观题得分 " + objectiveTotal
                                + "，待批阅主观题 " + pendingSubjective + " 道");
            }
            // 考后非实时链路异步化：判分通知、成绩同步不阻塞交卷主事务
            com.exam.util.AsyncTaskEngine.getInstance().enqueue("GRADE_NOTIFY", examId, studentId,
                    "{\"totalScore\":" + objectiveTotal + ",\"auto\":" + autoSubmitted + "}",
                    "GRADE:" + examId + ":" + studentId + ":" + System.currentTimeMillis());

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("examId", examId);
            result.put("studentId", studentId);
            result.put("totalScore", objectiveTotal);
            result.put("pendingSubjective", pendingSubjective);
            result.put("autoSubmitted", autoSubmitted);
            result.put("message", pendingSubjective > 0
                    ? "交卷成功，客观题已自动判分，主观题等待教师批阅"
                    : "交卷成功，成绩已自动结算");
            return result;
        } catch (Exception e) {
            DBUtil.rollbackAndClose(conn);
            e.printStackTrace();
            throw new SubmitException("交卷失败，请稍后重试", 500);
        } finally {
            if (conn != null) DBUtil.close(conn, null, null);
        }
    }

    /** 客观题 + 填空题自动判分 */
    public static boolean grade(int type, String studentAnswer, String referenceAnswer) {
        if (referenceAnswer == null || referenceAnswer.trim().isEmpty()) return false;
        String stu = normalize(studentAnswer);
        String ref = normalize(referenceAnswer);
        if (stu.isEmpty()) return false;
        if (type == 1 || type == 2 || type == 3) {
            return stu.equals(ref);
        }
        if (type == 5) {
            // 填空题支持多个可接受答案，用 / | 或中文分号分隔
            String[] alternatives = referenceAnswer.split("[/|；;]");
            for (String alt : alternatives) {
                if (!normalize(alt).isEmpty() && stu.equals(normalize(alt))) return true;
            }
            return false;
        }
        return false;
    }

    /** 标准化：忽略大小写、空白与标点，选择题按字符集合比较（兼容多选顺序不同） */
    public static String normalize(String s) {
        if (s == null) return "";
        String cleaned = s.replaceAll("[\\s，,、。.:：;；!！?？\"'“”‘’()（）\\[\\]{}\\[\\]]+", "").toUpperCase();
        char[] chars = cleaned.toCharArray();
        Arrays.sort(chars);
        return new String(chars);
    }
}
