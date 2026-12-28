package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.Exam;
import com.exam.entity.StudentScore;
import com.exam.entity.User;
import com.exam.service.AnswerEventService;
import com.exam.util.AdmissionService;
import com.exam.util.DBUtil;
import com.exam.util.JsonParser;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 超大规模答题保障链路：
 * - /api/student/answerEvents：批量幂等上报浏览器本地事件流，按 seq 防乱序覆盖；
 * - /api/student/heartbeat：服务端心跳与设备指纹交叉验证，生成可信留痕与风险分级；
 * - /api/student/submitStatus：异步削峰交卷判分状态查询。
 */
@WebServlet({"/api/student/answerEvents", "/api/student/heartbeat", "/api/student/submitStatus"})
public class AnswerEventServlet extends BaseServlet {
    private final ExamDao examDao = new ExamDao();
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (!"/api/student/submitStatus".equals(req.getServletPath())) {
            fail(resp, "请使用 POST 提交事件", 405); return;
        }
        User student = currentUser(req);
        int examId = intParam(req, "examId", 0);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("examId", examId);
        data.put("status", "DONE");
        data.put("taskId", null);
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = com.exam.util.DBUtil.getConn();
            pst = conn.prepareStatement(
                    "SELECT id,status,retry_count,finish_time FROM exam_async_task "
                    + "WHERE task_type='GRADE_NOTIFY' AND exam_id=? AND student_id=? ORDER BY id DESC LIMIT 1");
            pst.setInt(1, examId); pst.setInt(2, student.getId());
            rs = pst.executeQuery();
            if (rs.next()) {
                data.put("taskId", rs.getLong("id"));
                data.put("status", new String[]{"PENDING", "PROCESSING", "DONE", "FAILED"}[rs.getInt("status")]);
                data.put("retryCount", rs.getInt("retry_count"));
                data.put("finishTime", rs.getTimestamp("finish_time"));
            }
        } catch (Exception ignored) {
        } finally {
            com.exam.util.DBUtil.close(conn, pst, rs);
        }
        ok(resp, data);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        String path = req.getServletPath();
        if ("/api/student/heartbeat".equals(path)) { heartbeat(req, resp); return; }
        if ("/api/student/answerEvents".equals(path)) { answerEvents(req, resp); return; }
        fail(resp, "未知接口", 404);
    }

    private void answerEvents(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User student = currentUser(req);
        int examId = intParam(req, "examId", 0);
        String deviceId = param(req, "deviceId", "");
        String deviceFp = AdmissionService.deviceFingerprint(req, deviceId);
        String ip = LogUtil.clientIp(req);
        if (examId <= 0) { fail(resp, "缺少考试编号", 400); return; }
        Exam exam = examDao.findById(examId);
        if (exam == null) { fail(resp, "考试不存在", 404); return; }
        if (ExamDao.computeStatus(exam) != 1) { fail(resp, "考试不在开放时间内", 403); return; }
        if (AdmissionService.isExamFrozen(examId)) { fail(resp, "答卷已冻结", 423); return; }
        StudentScore score = scoreDao.findScore(examId, student.getId());
        if (score != null && score.getSubmitStatus() != null && score.getSubmitStatus() == 1
                && (exam.getAllowRetry() == null || exam.getAllowRetry() == 0)) {
            fail(resp, "试卷已提交，不能修改答案", 403); return;
        }
        Date startAnswer = score == null ? null
                : com.exam.util.ExamTimeService.normalizeStart(exam, student.getId(), score.getStartAnswerTime());
        if (new Date().after(com.exam.util.ExamTimeService.deadline(exam, student.getId(), startAnswer))) {
            fail(resp, "答题时间已到", 403); return;
        }
        String raw = param(req, "events", "[]");
        List<Map<String, Object>> events;
        try {
            events = JsonParser.parseObjectList(raw);
        } catch (Exception e) {
            fail(resp, "事件格式非法", 400); return;
        }
        if (events.size() > 200) { fail(resp, "单次最多上报 200 条事件", 400); return; }

        int applied = 0, duplicates = 0, stale = 0;
        long maxSeq = 0;
        Map<String, Object> conflicts = new LinkedHashMap<>();
        for (Map<String, Object> ev : events) {
            int qid = toInt(ev.get("questionId"));
            long seq = toLong(ev.get("seq"));
            String answer = ev.get("answer") == null ? "" : String.valueOf(ev.get("answer"));
            String eventId = ev.get("clientEventId") == null ? "" : String.valueOf(ev.get("clientEventId"));
            long clientTs = toLong(ev.get("clientTs"));
            if (qid <= 0 || eventId.isEmpty()) continue;
            try {
                AnswerEventService.EventResult r = AnswerEventService.apply(
                        examId, student.getId(), qid, answer, seq, eventId, clientTs,
                        deviceId, deviceFp, ip);
                if ("APPLIED".equals(r.status)) applied++;
                else if ("DUPLICATE".equals(r.status)) duplicates++;
                else {
                    stale++;
                    Map<String, Object> c = new LinkedHashMap<>();
                    c.put("serverSeq", r.serverSeq);
                    c.put("serverAnswer", r.serverAnswer);
                    conflicts.put(String.valueOf(qid), c);
                }
                if (r.serverSeq > maxSeq) maxSeq = r.serverSeq;
            } catch (Exception e) {
                e.printStackTrace();
                fail(resp, "事件流写入失败，客户端将保留本地事件并重试", 500); return;
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applied", applied);
        data.put("duplicates", duplicates);
        data.put("stale", stale);
        data.put("serverSeq", maxSeq);
        data.put("conflicts", conflicts);
        data.put("serverTime", new Date());
        ok(resp, data);
    }

    private void heartbeat(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User student = currentUser(req);
        int examId = intParam(req, "examId", 0);
        String deviceId = param(req, "deviceId", "");
        String deviceFp = AdmissionService.deviceFingerprint(req, deviceId);
        String ip = LogUtil.clientIp(req);
        Exam exam = examDao.findById(examId);
        if (exam == null) { fail(resp, "考试不存在", 404); return; }
        StudentScore score = scoreDao.findScore(examId, student.getId());
        if (score == null || score.getSubmitStatus() == null || score.getSubmitStatus() != 1) {
            Long lastHeartbeat = null;
            Connection conn = null;
            PreparedStatement pst = null;
            ResultSet rs = null;
            try {
                conn = com.exam.util.DBUtil.getConn();
                pst = conn.prepareStatement(
                        "SELECT MAX(create_time) FROM exam_audit_event "
                        + "WHERE exam_id=? AND student_id=? AND event_type='HEARTBEAT'");
                pst.setInt(1, examId); pst.setInt(2, student.getId());
                rs = pst.executeQuery();
                if (rs.next()) {
                    java.sql.Timestamp ts = rs.getTimestamp(1);
                    lastHeartbeat = ts == null ? null : ts.getTime();
                }
                DBUtil.closeQuietly(rs); DBUtil.closeQuietly(pst);
                if (lastHeartbeat != null && System.currentTimeMillis() - lastHeartbeat > 45_000L
                        && !isSharingOrRequested(examId, student.getId())) {
                    AdmissionService.audit(examId, student.getId(), "HEARTBEAT_LOSS", "SERVER",
                            2, "MANUAL_REVIEW", deviceFp, ip,
                            "心跳中断 " + ((System.currentTimeMillis() - lastHeartbeat) / 1000) + " 秒，需人工复核");
                }
                if (score != null && score.getFirstDeviceFp() != null
                        && !score.getFirstDeviceFp().isEmpty()
                        && !score.getFirstDeviceFp().equals(deviceFp)) {
                    AdmissionService.audit(examId, student.getId(), "DEVICE_SWITCH", "SERVER",
                            2, "MANUAL_REVIEW", deviceFp, ip, "设备指纹与首登不一致，需人工复核");
                }
                // 每 20 秒落一条心跳审计，避免高频写入压垮数据库
                if (lastHeartbeat == null || System.currentTimeMillis() - lastHeartbeat >= 20_000L) {
                    AdmissionService.audit(examId, student.getId(), "HEARTBEAT", "SERVER",
                            0, "LOG", deviceFp, ip, "心跳正常，服务端置信 IP " + ip);
                }
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                com.exam.util.DBUtil.close(conn, pst, rs);
            }
        }
        Map<String, Object> risk = AdmissionService.risk(examId, student.getId());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("serverTime", new Date());
        data.put("risk", risk);
        data.put("frozen", AdmissionService.isExamFrozen(examId));
        boolean submitted = score != null && score.getSubmitStatus() != null && score.getSubmitStatus() == 1;
        data.put("submitted", submitted);
        data.put("forceSubmitted", submitted && isForceSubmitted(examId, student.getId(), score.getStartAnswerTime()));
        data.put("deviceFp", deviceFp);
        ok(resp, data);
    }

    /** 考生正在正常考务共享授权/采集中，浏览器系统弹窗会暂停页面计时，不计心跳缺口 */
    private boolean isSharingOrRequested(int examId, int studentId) {
        try (Connection conn = DBUtil.getConn();
             PreparedStatement pst = conn.prepareStatement(
                     "SELECT 1 FROM exam_monitor_share_state WHERE exam_id=? AND student_id=? "
                     + "AND status IN ('SHARING','REQUESTED') LIMIT 1")) {
            pst.setInt(1, examId); pst.setInt(2, studentId);
            return pst.executeQuery().next();
        } catch (Exception ignored) {
            return false;
        }
    }

    /** 本次作答是否已提交且存在本次会话内的强制交卷留痕（重考后不沿用历史记录） */
    private boolean isForceSubmitted(int examId, int studentId, java.util.Date startAnswerTime) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            String sql = "SELECT 1 FROM exam_audit_event WHERE exam_id=? AND event_type='FORCE_SUBMIT' "
                    + "AND (student_id=? OR student_id=0)";
            if (startAnswerTime != null) sql += " AND create_time >= ?";
            sql += " LIMIT 1";
            pst = conn.prepareStatement(sql);
            pst.setInt(1, examId);
            pst.setInt(2, studentId);
            if (startAnswerTime != null) pst.setTimestamp(3, new java.sql.Timestamp(startAnswerTime.getTime()));
            rs = pst.executeQuery();
            return rs.next();
        } catch (Exception ignored) {
            return false;
        } finally {
            DBUtil.close(conn, pst, rs);
        }
    }

    private int toInt(Object o) {
        if (o == null) return 0;
        try { return (int) toLong(o); } catch (Exception e) { return 0; }
    }

    private long toLong(Object o) {
        if (o == null) return 0;
        try { return Long.parseLong(String.valueOf(o)); } catch (Exception e) { return 0; }
    }
}
