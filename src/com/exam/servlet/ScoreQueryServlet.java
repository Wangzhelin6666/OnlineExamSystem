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
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 成绩查询、统计、作答详情与 CSV 导出 */
@WebServlet({"/api/teacher/scores", "/api/student/scores"})
public class ScoreQueryServlet extends BaseServlet {
    private final ExamDao examDao = new ExamDao();
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if ("/api/teacher/scores".equals(req.getServletPath())) {
            teacher(req, resp);
        } else {
            student(req, resp);
        }
    }

    private void teacher(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String action = param(req, "action", "list");
        User teacher = currentUser(req);
        int examId = intParam(req, "examId", 0);
        if (examId <= 0) {
            List<Exam> exams = examDao.findByTeacher(teacher.getId());
            if (!exams.isEmpty()) examId = exams.get(0).getId();
        }
        Exam exam = examDao.findById(examId);
        if (exam == null) { fail(resp, "暂无考试数据", 404); return; }
        if (teacher == null || !scoreDao.isExamOwnedByTeacher(examId, teacher.getId())) {
            fail(resp, "无权查看该考试成绩", 403); return;
        }

        if ("export".equals(action)) {
            exportCsv(resp, exam, scoreDao.findScoresByExam(examId));
            return;
        }
        if ("detail".equals(action)) {
            int studentId = intParam(req, "studentId", 0);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("examId", examId);
            m.put("examName", exam.getExamName());
            m.put("studentId", studentId);
            m.put("answers", answerList(examId, studentId, true));
            ok(resp, m);
            return;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("exam", examInfo(exam));
        m.put("stats", scoreDao.examStats(examId));
        m.put("list", scoreDao.findScoresByExam(examId));
        ok(resp, m);
    }

    private void student(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User student = currentUser(req);
        String action = param(req, "action", "list");
        int examId = intParam(req, "examId", 0);
        if ("detail".equals(action)) {
            Exam exam = examDao.findById(examId);
            if (exam == null) { fail(resp, "考试不存在", 404); return; }
            StudentScore score = scoreDao.findScore(examId, student.getId());
            if (score == null || (score.getSubmitStatus() == null || score.getSubmitStatus() != 1)) {
                fail(resp, "尚未交卷，暂不能查看成绩详情", 403); return;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("exam", examInfo(exam));
            m.put("score", score.getTotalScore());
            m.put("submitTime", score.getSubmitTime());
            boolean showAnswer = exam.getShowAnswer() == null || exam.getShowAnswer() == 1;
            m.put("answers", answerList(examId, student.getId(), false, showAnswer));
            ok(resp, m);
            return;
        }
        ok(resp, scoreDao.findStudentScores(student.getId()));
    }

    private Map<String, Object> examInfo(Exam exam) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", exam.getId());
        m.put("examName", exam.getExamName());
        m.put("paperName", exam.getPaper() == null ? "" : exam.getPaper().getPaperName());
        m.put("totalScore", exam.getPaper() == null ? BigDecimal.ZERO : exam.getPaper().getTotalScore());
        m.put("startTime", exam.getStartTime());
        m.put("endTime", exam.getEndTime());
        return m;
    }

    private List<Map<String, Object>> answerList(int examId, int studentId, boolean teacherView) {
        return answerList(examId, studentId, teacherView, true);
    }

    private List<Map<String, Object>> answerList(int examId, int studentId, boolean teacherView, boolean showAnswer) {
        List<Map<String, Object>> list = new java.util.ArrayList<>();
        for (StudentAnswer a : scoreDao.findAnswers(examId, studentId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("answerId", a.getId());
            m.put("questionId", a.getQuestionId());
            m.put("studentAnswer", a.getStudentAnswer());
            m.put("isRight", a.getIsRight());
            m.put("scoreGot", a.getScoreGot());
            m.put("submitTime", a.getSubmitTime());
            m.put("fullScore", a.getPaperScore() != null ? a.getPaperScore()
                    : (a.getQuestion() == null ? null : a.getQuestion().getScore()));
            if (a.getQuestion() != null) {
                m.put("title", a.getQuestion().getTitle());
                m.put("questionType", a.getQuestion().getQuestionType());
                m.put("optionA", a.getQuestion().getOptionA());
                m.put("optionB", a.getQuestion().getOptionB());
                m.put("optionC", a.getQuestion().getOptionC());
                m.put("optionD", a.getQuestion().getOptionD());
                // 学生端：主观题未批阅前不显示参考答案；客观题交卷后显示
                boolean showReference = teacherView || showAnswer
                        && ((a.getQuestion().getQuestionType() != null
                                && a.getQuestion().getQuestionType() != 4
                                && a.getQuestion().getQuestionType() != 6)
                        || a.getScoreGot() != null);
                m.put("referenceAnswer", showReference ? a.getQuestion().getAnswer() : null);
            }
            list.add(m);
        }
        return list;
    }

    private void exportCsv(HttpServletResponse resp, Exam exam, List<Map<String, Object>> rows) throws IOException {
        resp.setContentType("text/csv;charset=UTF-8");
        resp.setHeader("Content-Disposition", "attachment; filename=\"scores.csv\"; filename*=UTF-8''"
                + java.net.URLEncoder.encode(exam.getExamName() + "-成绩.csv", "UTF-8"));
        PrintWriter out = resp.getWriter();
        out.write('\uFEFF'); // BOM，保证 Excel 正确识别中文
        out.println("考试名称,学号,姓名,班级,总分,提交状态,交卷时间,待批阅题数");
        for (Map<String, Object> r : rows) {
            out.println(csv(exam.getExamName()) + "," + csv(String.valueOf(r.get("username"))) + ","
                    + csv(String.valueOf(r.get("realName"))) + ","
                    + csv(r.get("className") == null ? "" : String.valueOf(r.get("className"))) + ","
                    + csv(r.get("totalScore") == null ? "0" : String.valueOf(r.get("totalScore"))) + ","
                    + ((r.get("submitStatus") != null && "1".equals(String.valueOf(r.get("submitStatus")))) ? "已提交" : "未提交")
                    + "," + csv(r.get("submitTime") == null ? "" : String.valueOf(r.get("submitTime"))) + ","
                    + csv(r.get("pendingCount") == null ? "0" : String.valueOf(r.get("pendingCount"))));
        }
        out.flush();
    }

    private String csv(String s) {
        if (s == null) return "";
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
}
