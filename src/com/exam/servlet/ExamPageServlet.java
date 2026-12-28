package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.dao.PaperDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.Exam;
import com.exam.entity.PaperQuestion;
import com.exam.entity.StudentAnswer;
import com.exam.entity.StudentScore;
import com.exam.entity.User;
import com.exam.service.ExamSubmitService;
import com.exam.util.AdmissionService;
import com.exam.util.ExamCache;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 进入考试答题页：
 * /examPage?examId=X 跳转静态答题页；
 * /api/student/exam?examId=X 返回考试信息、题目（不含答案）、错峰准入、断点续考元数据。
 * 热点试卷数据优先命中多级缓存，开考高峰减少数据库读取。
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
        String resultUrl = req.getContextPath() + "/student/result.html?examId=" + examId;
        if (status == 0) { fail(resp, "考试尚未开始，请耐心等待", 403); return; }
        if (status == 2) {
            StudentScore endedScore = scoreDao.findScore(examId, student.getId());
            boolean endedSubmitted = endedScore != null && endedScore.getSubmitStatus() != null
                    && endedScore.getSubmitStatus() == 1;
            if (!endedSubmitted && !AdmissionService.isExamFrozen(examId)
                    && !scoreDao.findAnswers(examId, student.getId()).isEmpty()) {
                // 考试结束但仍有已保存答案未交卷：服务端兜底自动交卷，避免学生被卡死
                autoSubmitSaved(exam, student, req);
                redirectOrAutoSubmitted(resp, req, resultUrl,
                        "考试已结束，系统已按已保存答案自动交卷，请查看成绩");
                return;
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("redirectUrl", resultUrl);
            fail(resp, endedSubmitted ? "考试已结束，请查看成绩" : "考试已结束，无法进入", 403, data);
            return;
        }

        // 考前资格核验与错峰准入（支持总部—区域—考点分批开考）
        AdmissionService.AdmissionResult admission = AdmissionService.check(exam, student);
        if (!admission.allowed) {
            fail(resp, admission.message, admission.code);
            return;
        }

        StudentScore score = scoreDao.findScore(examId, student.getId());
        boolean submitted = score != null && score.getSubmitStatus() != null && score.getSubmitStatus() == 1;
        if (submitted && (exam.getAllowRetry() == null || exam.getAllowRetry() == 0)) {
            fail(resp, "您已提交该试卷，不允许重复作答", 403);
            return;
        }

        // 允许重考：按本次实际进入时刻重新起算，并清除上一次作答与成绩，避免沿用旧起算时间误判超时
        if (submitted) {
            Date retryStart = com.exam.util.ExamTimeService.minStart(exam, student.getId());
            Date now = new Date();
            if (now.after(retryStart)) retryStart = now;
            try (java.sql.Connection conn = com.exam.util.DBUtil.getConn()) {
                try (java.sql.PreparedStatement ps = conn.prepareStatement(
                        "DELETE FROM student_exam_answer WHERE exam_id=? AND student_id=?")) {
                    ps.setInt(1, examId);
                    ps.setInt(2, student.getId());
                    ps.executeUpdate();
                }
                try (java.sql.PreparedStatement ps = conn.prepareStatement(
                        "UPDATE student_exam_score SET start_answer_time=?, submit_time=NULL, "
                        + "submit_status=0, total_score=0, auto_submitted=0 WHERE exam_id=? AND student_id=?")) {
                    ps.setTimestamp(1, new java.sql.Timestamp(retryStart.getTime()));
                    ps.setInt(2, examId);
                    ps.setInt(3, student.getId());
                    ps.executeUpdate();
                }
            } catch (Exception e) {
                System.err.println("[ExamPageServlet] 重考重置失败: " + e.getMessage());
            }
        }

        scoreDao.ensureStartAnswerTime(examId, student.getId());
        score = scoreDao.findScore(examId, student.getId());
        Date startAnswer = com.exam.util.ExamTimeService.normalizeStart(
                exam, student.getId(), score == null ? null : score.getStartAnswerTime());
        int timeLimit = com.exam.util.ExamTimeService.timeLimitMinutes(exam);
        Date deadline = com.exam.util.ExamTimeService.deadline(exam, student.getId(), startAnswer);
        long remainingSeconds = Math.max(0, (deadline.getTime() - System.currentTimeMillis()) / 1000);
        if (remainingSeconds <= 0) {
            if (!submitted && !AdmissionService.isExamFrozen(examId)) {
                autoSubmitSaved(exam, student, req);
                redirectOrAutoSubmitted(resp, req, resultUrl,
                        "答题时间已到，系统已按已保存答案自动交卷，请查看成绩");
                return;
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("redirectUrl", resultUrl);
            fail(resp, "答题时间已到，无法进入", 403, data);
            return;
        }

        String deviceId = param(req, "deviceId", "");
        String deviceFp = AdmissionService.deviceFingerprint(req, deviceId);
        String ip = LogUtil.clientIp(req);
        boolean firstDevice = score == null || score.getFirstDeviceFp() == null
                || score.getFirstDeviceFp().isEmpty();
        if (!firstDevice && !score.getFirstDeviceFp().equals(deviceFp)) {
            AdmissionService.audit(examId, student.getId(), "DEVICE_SWITCH", "SERVER",
                    2, "MANUAL_REVIEW", deviceFp, ip, "检测到作答设备变化，需人工复核（不直接判作弊）");
        } else if (firstDevice) {
            try (java.sql.Connection conn = com.exam.util.DBUtil.getConn();
                 java.sql.PreparedStatement ps = conn.prepareStatement(
                         "UPDATE student_exam_score SET first_device_fp=?,device_id=? WHERE exam_id=? AND student_id=?")) {
                ps.setString(1, deviceFp);
                ps.setString(2, deviceId);
                ps.setInt(3, examId);
                ps.setInt(4, student.getId());
                ps.executeUpdate();
            } catch (Exception ignored) {}
        }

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
        examInfo.put("shuffleOptions", exam.getShuffleOptions() == null ? 0 : exam.getShuffleOptions());
        examInfo.put("watermark", exam.getWatermark() == null ? 1 : exam.getWatermark());
        examInfo.put("staggerSeconds", exam.getStaggerSeconds() == null ? 0 : exam.getStaggerSeconds());
        examInfo.put("riskMode", exam.getRiskMode() == null ? 1 : exam.getRiskMode());
        examInfo.put("showAnswer", exam.getShowAnswer() == null ? 1 : exam.getShowAnswer());
        examInfo.put("examDesc", exam.getExamDesc());
        examInfo.put("heartbeatIntervalSec", 15);
        examInfo.put("frozen", AdmissionService.isExamFrozen(examId));

        // 题目列表严禁返回参考答案；热点试卷命中多级缓存
        @SuppressWarnings("unchecked")
        List<PaperQuestion> pqList = ExamCache.getInstance().get("paper:questions:" + exam.getPaperId());
        if (pqList == null) {
            pqList = paperDao.findQuestionsByPaperId(exam.getPaperId());
            ExamCache.getInstance().put("paper:questions:" + exam.getPaperId(), pqList, 300_000L);
        }
        List<Map<String, Object>> questions = new ArrayList<>();
        for (PaperQuestion pq : pqList) {
            if (pq.getQuestion() == null) continue;
            Map<String, Object> q = new LinkedHashMap<>();
            int qid = pq.getQuestion().getId();
            q.put("id", qid);
            q.put("sort", pq.getSort());
            q.put("score", pq.getScore());
            q.put("title", pq.getQuestion().getTitle());
            q.put("questionType", pq.getQuestion().getQuestionType());
            q.put("difficulty", pq.getQuestion().getDifficulty());
            q.put("chapter", pq.getQuestion().getChapter());

            String[] letters = {"A", "B", "C", "D"};
            String[] texts = {pq.getQuestion().getOptionA(), pq.getQuestion().getOptionB(),
                    pq.getQuestion().getOptionC(), pq.getQuestion().getOptionD()};
            int type = pq.getQuestion().getQuestionType() == null ? 1 : pq.getQuestion().getQuestionType();
            boolean shuffleOpt = exam.getShuffleOptions() != null && exam.getShuffleOptions() == 1
                    && (type == 1 || type == 2);
            Map<String, String> optionMap = new LinkedHashMap<>();
            if (shuffleOpt) {
                List<Integer> order = new ArrayList<>();
                for (int i = 0; i < 4; i++) order.add(i);
                Collections.shuffle(order, new Random(examId * 7919L + student.getId() * 104729L + qid * 31L));
                for (int i = 0; i < 4; i++) {
                    q.put("option" + letters[i], texts[order.get(i)]);
                    optionMap.put(letters[i], letters[order.get(i)]);
                }
            } else {
                for (int i = 0; i < 4; i++) {
                    q.put("option" + letters[i], texts[i]);
                    optionMap.put(letters[i], letters[i]);
                }
            }
            q.put("optionMap", optionMap);
            questions.add(q);
        }
        if (exam.getShuffleQuestions() != null && exam.getShuffleQuestions() == 1) {
            java.util.Collections.shuffle(questions,
                    new java.util.Random(examId * 31L + student.getId() * 131L));
        }

        Map<String, Object> saved = new LinkedHashMap<>();
        Map<String, Object> answerMeta = new LinkedHashMap<>();
        long maxSeq = 0;
        for (StudentAnswer a : scoreDao.findAnswers(examId, student.getId())) {
            if (a.getStudentAnswer() != null) saved.put(String.valueOf(a.getQuestionId()), a.getStudentAnswer());
            Map<String, Object> meta = new LinkedHashMap<>();
            long seq = a.getAnswerSeq() == null ? 0 : a.getAnswerSeq();
            if (seq > maxSeq) maxSeq = seq;
            meta.put("seq", seq);
            meta.put("deviceId", a.getDeviceId());
            answerMeta.put(String.valueOf(a.getQuestionId()), meta);
        }

        Map<String, Object> resume = new LinkedHashMap<>();
        resume.put("serverSeq", maxSeq);
        resume.put("firstDeviceFp", score == null ? null : score.getFirstDeviceFp());
        resume.put("deviceFp", deviceFp);
        resume.put("risk", AdmissionService.risk(examId, student.getId()));
        resume.put("candidate", admission.candidate);
        resume.put("admitAt", new Date(admission.admitAt));
        resume.put("siteName", admission.candidate == null ? "" : admission.candidate.get("siteName"));
        resume.put("batchNo", admission.candidate == null ? 1 : admission.candidate.get("batchNo"));

        AdmissionService.audit(examId, student.getId(), "ADMIT", "SERVER", 0, "LOG",
                deviceFp, ip, "准入通过，考点批次 " + resume.get("batchNo")
                        + "，服务端已保存事件序号 " + maxSeq + "，设备指纹 " + deviceFp);

        // 本次进入考试时的监考指令基线：只消费进入之后新下发的指令，不重放历史强制交卷
        int signalBaseline = 0;
        try (java.sql.Connection conn = com.exam.util.DBUtil.getConn();
             java.sql.PreparedStatement ps = conn.prepareStatement(
                     "SELECT MAX(id) FROM exam_monitor_signal WHERE exam_id=? AND (student_id=0 OR student_id=?)")) {
            ps.setInt(1, examId); ps.setInt(2, student.getId());
            java.sql.ResultSet rs = ps.executeQuery();
            if (rs.next()) signalBaseline = rs.getInt(1);
        } catch (Exception ignored) {}

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("exam", examInfo);
        data.put("questions", questions);
        data.put("savedAnswers", saved);
        data.put("answerMeta", answerMeta);
        data.put("resume", resume);
        data.put("signalBaseline", signalBaseline);
        ok(resp, data);
    }

    /** 按服务端已保存答案兜底自动交卷，避免超时/结束后未交卷考生被卡死 */
    private void autoSubmitSaved(Exam exam, User student, HttpServletRequest req) throws IOException {
        Map<Integer, String> answers = new LinkedHashMap<>();
        for (StudentAnswer a : scoreDao.findAnswers(exam.getId(), student.getId())) {
            answers.put(a.getQuestionId(), a.getStudentAnswer() == null ? "" : a.getStudentAnswer());
        }
        new ExamSubmitService().submit(exam.getId(), student.getId(), answers,
                true, true, req, student);
    }

    /** /examPage 页面跳转直接重定向到成绩页；API 返回带自动交卷标记的结构化响应 */
    private void redirectOrAutoSubmitted(HttpServletResponse resp, HttpServletRequest req,
                                         String resultUrl, String message) throws IOException {
        if ("/examPage".equals(req.getServletPath())) {
            resp.sendRedirect(resultUrl + "&autoSubmitted=1");
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("autoSubmitted", true);
        data.put("redirectUrl", resultUrl);
        fail(resp, message, 409, data);
    }
}
