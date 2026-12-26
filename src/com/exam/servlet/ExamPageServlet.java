package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.dao.PaperDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.Exam;
import com.exam.entity.PaperQuestion;
import com.exam.entity.StudentAnswer;
import com.exam.entity.StudentScore;
import com.exam.entity.User;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 进入考试答题页：
 * /examPage?examId=X 跳转静态答题页；
 * /api/student/exam?examId=X 返回考试信息、题目（不含答案）、剩余秒数与已保存答案。
 */
@WebServlet({"/examPage", "/api/student/exam"})
public class ExamPageServlet extends BaseServlet {
    private final ExamDao examDao = new ExamDao();
    private final PaperDao paperDao = new PaperDao();
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if ("/examPage".equals(req.getServletPath())) {
            resp.sendRedirect(req.getContextPath() + "/student/examPage.html?examId="
                    + param(req, "examId", "0"));
            return;
        }
        User student = currentUser(req);
        int examId = intParam(req, "examId", 0);
        Exam exam = examDao.findById(examId);
        if (exam == null) { fail(resp, "考试不存在", 404); return; }
        int status = ExamDao.computeStatus(exam);
        if (status == 0) { fail(resp, "考试尚未开始，请耐心等待", 403); return; }
        if (status == 2) { fail(resp, "考试已结束，无法进入", 403); return; }

        StudentScore score = scoreDao.findScore(examId, student.getId());
        boolean submitted = score != null && score.getSubmitStatus() != null && score.getSubmitStatus() == 1;
        if (submitted && (exam.getAllowRetry() == null || exam.getAllowRetry() == 0)) {
            fail(resp, "您已提交该试卷，不允许重复作答", 403);
            return;
        }

        // 服务端记录首次进入答题时间，作为倒计时与超时校验依据
        scoreDao.ensureStartAnswerTime(examId, student.getId());
        score = scoreDao.findScore(examId, student.getId());
        Date startAnswer = score != null && score.getStartAnswerTime() != null
                ? score.getStartAnswerTime() : new Date();
        int timeLimit = exam.getPaper() == null || exam.getPaper().getTimeLimit() == null
                ? 30 : exam.getPaper().getTimeLimit();
        Date deadline = new Date(startAnswer.getTime() + timeLimit * 60_000L);
        if (deadline.after(exam.getEndTime())) deadline = exam.getEndTime();
        long remainingSeconds = Math.max(0, (deadline.getTime() - System.currentTimeMillis()) / 1000);
        if (remainingSeconds <= 0) { fail(resp, "答题时间已到，无法进入", 403); return; }

        Map<String, Object> examInfo = new LinkedHashMap<>();
        examInfo.put("id", exam.getId());
        examInfo.put("examName", exam.getExamName());
        examInfo.put("paperId", exam.getPaperId());
        examInfo.put("paperName", exam.getPaper() == null ? "" : exam.getPaper().getPaperName());
        examInfo.put("totalScore", exam.getPaper() == null ? 0 : exam.getPaper().getTotalScore());
        examInfo.put("timeLimit", timeLimit);
        examInfo.put("startTime", exam.getStartTime());
        examInfo.put("endTime", exam.getEndTime());
        examInfo.put("deadline", deadline);
        examInfo.put("allowRetry", exam.getAllowRetry());
        examInfo.put("remainingSeconds", remainingSeconds);
        examInfo.put("serverTime", new Date());
        examInfo.put("antiCheat", exam.getAntiCheat() == null ? 1 : exam.getAntiCheat());
        examInfo.put("maxViolations", exam.getMaxViolations() == null ? 3 : exam.getMaxViolations());
        examInfo.put("shuffleQuestions", exam.getShuffleQuestions() == null ? 0 : exam.getShuffleQuestions());
        examInfo.put("showAnswer", exam.getShowAnswer() == null ? 1 : exam.getShowAnswer());
        examInfo.put("examDesc", exam.getExamDesc());

        // 题目列表严禁返回参考答案
        List<Map<String, Object>> questions = new ArrayList<>();
        List<PaperQuestion> pqList = paperDao.findQuestionsByPaperId(exam.getPaperId());
        for (PaperQuestion pq : pqList) {
            if (pq.getQuestion() == null) continue;
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("id", pq.getQuestion().getId());
            q.put("sort", pq.getSort());
            q.put("score", pq.getScore());
            q.put("title", pq.getQuestion().getTitle());
            q.put("questionType", pq.getQuestion().getQuestionType());
            q.put("optionA", pq.getQuestion().getOptionA());
            q.put("optionB", pq.getQuestion().getOptionB());
            q.put("optionC", pq.getQuestion().getOptionC());
            q.put("optionD", pq.getQuestion().getOptionD());
            q.put("difficulty", pq.getQuestion().getDifficulty());
            q.put("chapter", pq.getQuestion().getChapter());
            questions.add(q);
        }
        if (exam.getShuffleQuestions() != null && exam.getShuffleQuestions() == 1) {
            java.util.Collections.shuffle(questions,
                    new java.util.Random(examId * 31L + student.getId() * 131L));
        }

        Map<String, Object> saved = new LinkedHashMap<>();
        for (StudentAnswer a : scoreDao.findAnswers(examId, student.getId())) {
            if (a.getStudentAnswer() != null) {
                saved.put(String.valueOf(a.getQuestionId()), a.getStudentAnswer());
            }
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("exam", examInfo);
        data.put("questions", questions);
        data.put("savedAnswers", saved);
        ok(resp, data);
    }
}
