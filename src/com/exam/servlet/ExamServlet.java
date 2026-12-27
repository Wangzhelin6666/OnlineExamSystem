package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.Exam;
import com.exam.entity.StudentScore;
import com.exam.entity.User;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 考试管理：教师发布/修改/删除考试，学生查看考试列表 */
@WebServlet({"/api/teacher/exams", "/api/admin/exams", "/api/student/exams", "/examList"})
public class ExamServlet extends BaseServlet {
    private final ExamDao examDao = new ExamDao();
    private final ScoreDao scoreDao = new ScoreDao();

    /** 解析前端 datetime-local 或常见时间格式 */
    public static Date parseTime(String value) throws ParseException {
        if (value == null || value.trim().isEmpty()) throw new ParseException("时间为空", 0);
        String s = value.trim().replace('T', ' ');
        if (s.length() == 16) s = s + ":00";
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").parse(s);
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getServletPath();
        if ("/examList".equals(path)) {
            resp.sendRedirect(req.getContextPath() + "/student/examList.html");
            return;
        }
        User user = currentUser(req);
        boolean isTeacher = "/api/teacher/exams".equals(path);
        boolean isAdmin = "/api/admin/exams".equals(path);
        List<Exam> exams = isTeacher ? examDao.findByTeacher(user.getId()) : examDao.findAll();
        List<Map<String, Object>> list = new ArrayList<>();
        for (Exam e : exams) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.getId());
            m.put("paperId", e.getPaperId());
            m.put("examName", e.getExamName());
            m.put("startTime", e.getStartTime());
            m.put("endTime", e.getEndTime());
            m.put("allowRetry", e.getAllowRetry());
            m.put("antiCheat", e.getAntiCheat());
            m.put("maxViolations", e.getMaxViolations());
            m.put("shuffleQuestions", e.getShuffleQuestions());
            m.put("showAnswer", e.getShowAnswer());
            m.put("examDesc", e.getExamDesc());
            m.put("subjectId", e.getSubjectId());
            m.put("teacherId", e.getTeacherId());
            m.put("status", ExamDao.computeStatus(e));
            m.put("paperName", e.getPaper() == null ? "" : e.getPaper().getPaperName());
            m.put("timeLimit", e.getPaper() == null ? 30 : e.getPaper().getTimeLimit());
            m.put("totalScore", e.getPaper() == null ? 0 : e.getPaper().getTotalScore());
            if (isTeacher || isAdmin) {
                Map<String, Object> stats = scoreDao.examStats(e.getId());
                m.put("submitted", stats.get("submitted"));
                m.put("attendees", stats.get("count"));
            } else {
                StudentScore s = scoreDao.findScore(e.getId(), user.getId());
                boolean submitted = s != null && s.getSubmitStatus() != null && s.getSubmitStatus() == 1;
                int st = ExamDao.computeStatus(e);
                boolean allowRetry = e.getAllowRetry() != null && e.getAllowRetry() == 1;
                boolean canEnter = st == 1 && (!submitted || allowRetry);
                if (st == 1 && !submitted && s != null) {
                    Date startAnswer = com.exam.util.ExamTimeService.normalizeStart(
                            e, user.getId(), s.getStartAnswerTime());
                    Date dl = com.exam.util.ExamTimeService.deadline(e, user.getId(), startAnswer);
                    long rem = Math.max(0, (dl.getTime() - System.currentTimeMillis()) / 1000);
                    m.put("deadline", dl);
                    m.put("remainingSeconds", rem);
                    if (rem <= 0) canEnter = false;
                }
                m.put("submitStatus", submitted ? 1 : 0);
                m.put("myScore", s == null ? null : s.getTotalScore());
                m.put("pendingCount", submitted ? countPending(e.getId(), user.getId()) : 0);
                m.put("hasSavedAnswers", !scoreDao.findAnswers(e.getId(), user.getId()).isEmpty());
                m.put("canEnter", canEnter);
            }
            list.add(m);
        }
        ok(resp, list);
    }

    private int countPending(int examId, int studentId) {
        for (com.exam.entity.StudentAnswer a : scoreDao.findAnswers(examId, studentId)) {
            if (a.getScoreGot() == null) return 1;
        }
        return 0;
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User teacher = currentUser(req);
        String action = param(req, "action", "add");
        int id = intParam(req, "id", 0);
        String rawAction = req.getParameter("action");
        if (rawAction == null || rawAction.trim().isEmpty() || "list".equals(action)) { doGet(req, resp); return; }

        if (com.exam.util.RuntimeConfig.isOn("exam_freeze")) {
            fail(resp, "考试期间已冻结高风险变更，暂不允许发布/修改/删除考试", 423); return;
        }
        if ("delete".equals(action)) {
            if (examDao.delete(id, teacher.getId())) {
                com.exam.util.ExamCache.getInstance().invalidate("exam:meta:" + id);
                com.exam.util.ExamCache.getInstance().invalidate("paper:questions:" + id);
                LogUtil.record(req, teacher, "删除考试", "考试编号：" + id);
                ok(resp, "删除成功", null);
            } else {
                fail(resp, "删除失败：考试已有学生作答记录或不是本人发布");
            }
            return;
        }

        Exam e = new Exam();
        e.setId(id);
        e.setExamName(param(req, "examName"));
        e.setPaperId(intParam(req, "paperId", 0));
        e.setAllowRetry(intParam(req, "allowRetry", 0));
        e.setAntiCheat(intParam(req, "antiCheat", 1));
        e.setMaxViolations(Math.max(1, Math.min(20, intParam(req, "maxViolations", 3))));
        e.setShuffleQuestions(intParam(req, "shuffleQuestions", 0));
        e.setShowAnswer(intParam(req, "showAnswer", 1));
        e.setExamDesc(param(req, "examDesc"));
        e.setSubjectId(integerParam(req, "subjectId"));
        e.setTeacherId(teacher.getId());
        try {
            e.setStartTime(parseTime(param(req, "startTime")));
            e.setEndTime(parseTime(param(req, "endTime")));
        } catch (ParseException ex) {
            fail(resp, "时间格式错误，请使用 yyyy-MM-dd HH:mm:ss");
            return;
        }
        if (e.getExamName() == null || e.getExamName().isEmpty()) { fail(resp, "考试名称不能为空"); return; }
        if (e.getPaperId() <= 0) { fail(resp, "请选择试卷"); return; }
        if (!e.getEndTime().after(e.getStartTime())) { fail(resp, "结束时间必须晚于开始时间"); return; }
        com.exam.entity.Paper paper = new com.exam.dao.PaperDao().findById(e.getPaperId());
        if (paper == null || !teacher.getId().equals(paper.getTeacherId())) {
            fail(resp, "请选择本人创建的试卷", 403); return;
        }
        if ("update".equals(action) && id > 0) {
            Exam old = examDao.findById(id);
            if (old == null || !teacher.getId().equals(old.getTeacherId())) {
                fail(resp, "考试不存在或不是本人发布", 403); return;
            }
            if (old.getPaperId() != e.getPaperId()
                    && scoreDao.examStats(id).get("submitted") != null
                    && Integer.parseInt(scoreDao.examStats(id).get("submitted").toString()) > 0) {
                fail(resp, "已有学生交卷，不能更换试卷"); return;
            }
        }
        boolean success = "update".equals(action) ? examDao.update(e) : examDao.add(e);
        if (success) {
            if (id > 0) {
                com.exam.util.ExamCache.getInstance().invalidate("exam:meta:" + id);
                com.exam.util.ExamCache.getInstance().invalidate("paper:questions:" + e.getPaperId());
            }
            LogUtil.record(req, teacher, "考试管理", action + "考试：" + e.getExamName());
            ok(resp, "保存成功", null);
        } else {
            fail(resp, "保存失败，请确认考试为本人发布");
        }
    }
}
