package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.dao.PaperDao;
import com.exam.dao.QuestionDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.*;
import com.exam.util.DBUtil;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 交卷与客观题自动判分（事务保证答题记录与成绩一致，服务端校验考试时间） */
@WebServlet("/submitExam")
public class SubmitExamServlet extends BaseServlet {
    private final ExamDao examDao = new ExamDao();
    private final PaperDao paperDao = new PaperDao();
    private final QuestionDao questionDao = new QuestionDao();
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User student = currentUser(req);
        int examId = intParam(req, "examId", 0);
        Exam exam = examDao.findById(examId);
        if (exam == null) { fail(resp, "考试不存在", 404); return; }
        if (ExamDao.computeStatus(exam) != 1) { fail(resp, "考试不在开放时间内，交卷失败", 403); return; }

        StudentScore oldScore = scoreDao.findScore(examId, student.getId());
        boolean allowRetry = exam.getAllowRetry() != null && exam.getAllowRetry() == 1;
        if (oldScore != null && oldScore.getSubmitStatus() != null && oldScore.getSubmitStatus() == 1 && !allowRetry) {
            fail(resp, "该考试已提交，不允许重复交卷", 403); return;
        }

        // 服务端计时校验：首次进入时间 + 试卷时长，与考试结束时间取较早者（允许 5 秒网络误差）
        if (oldScore != null && oldScore.getStartAnswerTime() != null) {
            int timeLimit = exam.getPaper() == null || exam.getPaper().getTimeLimit() == null
                    ? 30 : exam.getPaper().getTimeLimit();
            Date deadline = new Date(oldScore.getStartAnswerTime().getTime() + timeLimit * 60_000L + 5_000L);
            if (deadline.after(exam.getEndTime())) deadline = exam.getEndTime();
            if (new Date().after(deadline)) {
                fail(resp, "答题时间已结束，系统已拒绝本次交卷", 403); return;
            }
        }

        List<PaperQuestion> pqList = paperDao.findQuestionsByPaperId(exam.getPaperId());
        Connection conn = null;
        BigDecimal objectiveTotal = BigDecimal.ZERO;
        int pendingSubjective = 0;
        try {
            conn = DBUtil.getConn();
            conn.setAutoCommit(false);
            if (allowRetry && oldScore != null && oldScore.getSubmitStatus() != null && oldScore.getSubmitStatus() == 1) {
                scoreDao.deleteAnswers(conn, examId, student.getId());
            }
            for (PaperQuestion pq : pqList) {
                Question q = questionDao.findById(pq.getQuestionId());
                if (q == null) continue;
                String stuAnswer = req.getParameter("q_" + q.getId());
                if (stuAnswer == null) stuAnswer = "";
                stuAnswer = stuAnswer.trim();

                StudentAnswer ans = new StudentAnswer();
                ans.setExamId(examId);
                ans.setStudentId(student.getId());
                ans.setQuestionId(q.getId());
                ans.setStudentAnswer(stuAnswer);

                if (q.getQuestionType() != null && q.getQuestionType() == 4) {
                    ans.setIsRight(null);
                    ans.setScoreGot(null);
                    pendingSubjective++;
                } else {
                    boolean right = normalize(stuAnswer).equals(normalize(q.getAnswer() == null ? "" : q.getAnswer()));
                    ans.setIsRight(right ? 1 : 0);
                    ans.setScoreGot(right ? pq.getScore() : BigDecimal.ZERO);
                    if (right) objectiveTotal = objectiveTotal.add(pq.getScore());
                }
                scoreDao.saveAnswer(conn, ans);
            }

            StudentScore score = new StudentScore();
            score.setExamId(examId);
            score.setStudentId(student.getId());
            score.setTotalScore(objectiveTotal);
            score.setSubmitStatus(1);
            scoreDao.saveOrUpdateScore(conn, score);
            conn.commit();
            LogUtil.record(req, student, "提交试卷",
                    "考试：" + exam.getExamName() + "，客观题得分：" + objectiveTotal);

            if ("html".equals(param(req, "format"))) {
                req.setAttribute("examId", examId);
                req.setAttribute("totalScore", objectiveTotal);
                resp.sendRedirect(req.getContextPath() + "/student/result.html?examId=" + examId);
                return;
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("examId", examId);
            result.put("totalScore", objectiveTotal);
            result.put("pendingSubjective", pendingSubjective);
            result.put("message", pendingSubjective > 0
                    ? "交卷成功，客观题已自动判分，简答题等待教师批阅"
                    : "交卷成功，成绩已自动结算");
            ok(resp, result);
        } catch (Exception e) {
            DBUtil.rollbackAndClose(conn);
            conn = null;
            e.printStackTrace();
            fail(resp, "交卷失败，请稍后重试", 500);
        } finally {
            if (conn != null) DBUtil.close(conn, null, null);
        }
    }

    /** 客观题答案标准化：忽略大小写、空白与选项顺序 */
    private String normalize(String s) {
        if (s == null) return "";
        String cleaned = s.replaceAll("[\\s，,、]+", "").toUpperCase();
        char[] chars = cleaned.toCharArray();
        Arrays.sort(chars);
        return new String(chars);
    }
}
