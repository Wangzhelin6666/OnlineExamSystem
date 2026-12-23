package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.Exam;
import com.exam.entity.StudentAnswer;
import com.exam.entity.StudentScore;
import com.exam.entity.User;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Date;

/** 答题过程中定时自动保存单题答案（未交卷前不判分） */
@WebServlet("/api/student/saveAnswer")
public class SaveAnswerServlet extends BaseServlet {
    private final ExamDao examDao = new ExamDao();
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User student = currentUser(req);
        int examId = intParam(req, "examId", 0);
        int questionId = intParam(req, "questionId", 0);
        String answer = param(req, "answer");
        if (answer == null) answer = "";

        Exam exam = examDao.findById(examId);
        if (exam == null) { fail(resp, "考试不存在", 404); return; }
        if (ExamDao.computeStatus(exam) != 1) { fail(resp, "考试不在开放时间内，保存失败", 403); return; }

        StudentScore score = scoreDao.findScore(examId, student.getId());
        boolean submitted = score != null && score.getSubmitStatus() != null && score.getSubmitStatus() == 1;
        if (submitted && (exam.getAllowRetry() == null || exam.getAllowRetry() == 0)) {
            fail(resp, "试卷已提交，不能修改答案", 403); return;
        }
        if (score != null && score.getStartAnswerTime() != null) {
            int timeLimit = exam.getPaper() == null || exam.getPaper().getTimeLimit() == null
                    ? 30 : exam.getPaper().getTimeLimit();
            Date deadline = new Date(score.getStartAnswerTime().getTime() + timeLimit * 60_000L);
            if (deadline.after(exam.getEndTime())) deadline = exam.getEndTime();
            if (new Date().after(deadline)) {
                fail(resp, "答题时间已到，请等待自动交卷", 403); return;
            }
        }

        StudentAnswer a = new StudentAnswer();
        a.setExamId(examId);
        a.setStudentId(student.getId());
        a.setQuestionId(questionId);
        a.setStudentAnswer(answer);
        a.setIsRight(null);
        a.setScoreGot(null);
        if (scoreDao.saveAnswer(a)) ok(resp, "已保存", null);
        else fail(resp, "保存失败");
    }
}
