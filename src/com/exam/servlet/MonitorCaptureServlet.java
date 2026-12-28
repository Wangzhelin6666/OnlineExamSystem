package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.dao.ScoreDao;
import com.exam.dao.UserDao;
import com.exam.entity.Exam;
import com.exam.entity.User;
import com.exam.util.AdmissionService;
import com.exam.util.LiveFrameStore;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.exam.util.DBUtil;

/**
 * 考试监控：实时屏幕共享与老师端抓拍（v3.2）。
 * 合规边界：
 * - 浏览器安全模型不允许静默采集屏幕，必须考生主动授权 getDisplayMedia()；
 * - 授权后画面为实时共享（WebRTC 实时流优先，内存最新帧自动降级），
 *   共享过程不写抓拍表、不落磁盘、不产生留痕；
 * - 抓拍仅由老师/管理员在实时画面中自行触发，写入 exam_monitor_capture 供人工复核；
 * - 所有指令、授权结果、抓拍留痕写入审计表，风险只作人工复核输入，不直接判作弊。
 */
@WebServlet({"/api/student/monitorCapture", "/api/teacher/monitorCapture", "/api/admin/monitorCapture"})
public class MonitorCaptureServlet extends BaseServlet {
    private static final Pattern MIN_SEC = Pattern.compile("minSec[\"']?\\s*[:=]\\s*(\\d+)");
    private static final Pattern MAX_SEC = Pattern.compile("maxSec[\"']?\\s*[:=]\\s*(\\d+)");
    private static final String CTX_IMAGE_PREFIX = "/api/common/captureImage";
    private final ScoreDao scoreDao = new ScoreDao();
    private final ExamDao examDao = new ExamDao();
    private final UserDao userDao = new UserDao();
    private final Random random = new Random();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        dispatch(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        dispatch(req, resp);
    }

    private void dispatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User user = currentUser(req);
        if (user == null) { fail(resp, "未登录", 401); return; }
        String side = req.getServletPath().contains("/student/") ? "student" : "staff";
        String action = param(req, "action", side.equals("student") ? "signal" : "overview");
        try {
            if ("student".equals(side)) {
                if ("signal".equals(action)) studentSignal(req, resp, user);
                else if ("shareStatus".equals(action)) studentShareStatus(req, resp, user);
                else if ("ack".equals(action)) studentAck(req, resp, user);
                else if ("rtc".equals(action)) rtcPost(req, resp, user, true);
                else if ("rtcPull".equals(action)) rtcPull(req, resp, user, true);
                else if ("liveFrame".equals(action)) studentLiveFrame(req, resp, user);
                else fail(resp, "未知操作：" + action + "，支持 signal/shareStatus/ack/rtc/rtcPull/liveFrame", 400);
            } else {
                boolean admin = req.getServletPath().startsWith("/api/admin/");
                if ("overview".equals(action)) staffOverview(req, resp, user, admin);
                else if ("signal".equals(action)) staffSignal(req, resp, user, admin);
                else if ("rtc".equals(action)) rtcPost(req, resp, user, false);
                else if ("rtcPull".equals(action)) rtcPull(req, resp, user, false);
                else if ("liveFrame".equals(action)) staffLiveFrame(req, resp, user, admin);
                else if ("teacherCapture".equals(action)) teacherCapture(req, resp, user, admin);
                else fail(resp, "未知操作：" + action + "，支持 overview/signal/rtc/rtcPull/liveFrame/teacherCapture", 400);
            }
        } catch (IllegalArgumentException e) {
            fail(resp, e.getMessage(), 400);
        } catch (SecurityException e) {
            fail(resp, e.getMessage(), 403);
        }
    }

    private Map<String, Object> config() {
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("enabled", true);
        cfg.put("minSec", 45);
        cfg.put("maxSec", 150);
        cfg.put("maxKb", 900);
        cfg.put("frameSec", 1);
        cfg.put("liveMode", 1);
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT config_key,config_value FROM exam_runtime_config WHERE config_key LIKE 'monitor_%'")) {
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                String k = rs.getString("config_key");
                String v = rs.getString("config_value");
                if ("monitor_capture_enabled".equals(k)) cfg.put("enabled", "1".equals(v));
                else if ("monitor_capture_min_sec".equals(k)) cfg.put("minSec", parseIntSafe(v, 45));
                else if ("monitor_capture_max_sec".equals(k)) cfg.put("maxSec", parseIntSafe(v, 150));
                else if ("monitor_capture_max_kb".equals(k)) cfg.put("maxKb", parseIntSafe(v, 900));
                else if ("monitor_share_frame_sec".equals(k)) cfg.put("frameSec", Math.max(1, parseIntSafe(v, 1)));
                else if ("monitor_live_mode".equals(k)) cfg.put("liveMode", parseIntSafe(v, 1));
            }
        } catch (Exception ignored) {}
        return cfg;
    }

    private int parseIntSafe(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }

    private Map<String, Object> policy() {
        Map<String, Object> p = new LinkedHashMap<>();
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM exam_compliance_policy WHERE policy_key='SCREEN_CAPTURE'")) {
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                p.put("policyName", rs.getString("policy_name"));
                p.put("captureScope", rs.getString("capture_scope"));
                p.put("retentionDays", rs.getInt("retention_days"));
                p.put("maskLevel", rs.getString("mask_level"));
                p.put("consentText", rs.getString("consent_text"));
                p.put("enabled", rs.getInt("enabled") == 1);
            }
        } catch (Exception ignored) {}
        return p;
    }

    private Map<String, Object> state(int examId, int studentId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "IDLE");
        m.put("randomEnabled", 0);
        m.put("randomMinSec", 45);
        m.put("randomMaxSec", 150);
        m.put("lastCaptureId", null);
        m.put("lastCaptureAt", null);
        m.put("captureCount", 0);
        m.put("liveVersion", LiveFrameStore.version(examId, studentId));
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM exam_monitor_share_state WHERE exam_id=? AND student_id=?")) {
            ps.setInt(1, examId); ps.setInt(2, studentId);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                m.put("status", rs.getString("status"));
                m.put("randomEnabled", rs.getInt("random_enabled"));
                m.put("randomMinSec", rs.getInt("random_min_sec"));
                m.put("randomMaxSec", rs.getInt("random_max_sec"));
                m.put("lastCaptureId", rs.getObject("last_capture_id"));
                m.put("lastCaptureAt", rs.getTimestamp("last_capture_at"));
                m.put("captureCount", rs.getInt("capture_count"));
                m.put("updatedAt", rs.getTimestamp("updated_at"));
            }
        } catch (Exception ignored) {}
        return m;
    }

    private void upsertState(int examId, int studentId, String status, Integer randomEnabled,
                             Integer minSec, Integer maxSec, Integer captureId, boolean incCount) {
        try (Connection conn = DBUtil.getConn()) {
            try (PreparedStatement ins = conn.prepareStatement(
                    "INSERT IGNORE INTO exam_monitor_share_state(exam_id,student_id,status,updated_at) "
                    + "VALUES(?,?,'IDLE',NOW())")) {
                ins.setInt(1, examId);
                ins.setInt(2, studentId);
                ins.executeUpdate();
            }
            String sql = "UPDATE exam_monitor_share_state SET "
                    + "status=COALESCE(?,status), "
                    + "random_enabled=COALESCE(?,random_enabled), "
                    + "random_min_sec=COALESCE(?,random_min_sec), "
                    + "random_max_sec=COALESCE(?,random_max_sec), "
                    + "last_capture_id=COALESCE(?,last_capture_id), "
                    + "last_capture_at=IF(? IS NOT NULL,NOW(),last_capture_at), "
                    + "capture_count=capture_count+?, updated_at=NOW() "
                    + "WHERE exam_id=? AND student_id=?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, status);
                if (randomEnabled == null) ps.setNull(2, java.sql.Types.TINYINT); else ps.setInt(2, randomEnabled);
                if (minSec == null) ps.setNull(3, java.sql.Types.INTEGER); else ps.setInt(3, minSec);
                if (maxSec == null) ps.setNull(4, java.sql.Types.INTEGER); else ps.setInt(4, maxSec);
                if (captureId == null) ps.setNull(5, java.sql.Types.INTEGER); else ps.setInt(5, captureId);
                if (captureId == null) ps.setNull(6, java.sql.Types.INTEGER); else ps.setInt(6, captureId);
                ps.setInt(7, incCount ? 1 : 0);
                ps.setInt(8, examId);
                ps.setInt(9, studentId);
                ps.executeUpdate();
            }
        } catch (Exception e) {
            System.err.println("[MonitorCapture] 更新共享状态失败: " + e.getMessage());
        }
    }

    /** 校验并解码 JPEG 实时帧/抓拍帧 */
    private byte[] decodeJpeg(HttpServletRequest req, int maxKb) {
        String imageData = param(req, "imageData", "");
        int comma = imageData.indexOf(',');
        if (imageData.startsWith("data:") && comma > 0) imageData = imageData.substring(comma + 1);
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(imageData);
        } catch (Exception e) {
            throw new IllegalArgumentException("图片数据格式不正确");
        }
        int maxBytes = maxKb * 1024;
        if (bytes.length < 32 || bytes.length > maxBytes) {
            throw new IllegalArgumentException("图片体积超出限制（最大 " + maxKb + " KB）");
        }
        if (bytes[0] != (byte) 0xFF || bytes[1] != (byte) 0xD8 || bytes[2] != (byte) 0xFF) {
            throw new IllegalArgumentException("仅支持 JPEG 格式画面");
        }
        return bytes;
    }

    // ---------------- 学生端 ----------------

    private void studentSignal(HttpServletRequest req, HttpServletResponse resp, User student) throws IOException {
        int examId = intParam(req, "examId", 0);
        if (examId <= 0) { fail(resp, "缺少考试编号", 400); return; }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("examId", examId);
        data.put("config", config());
        data.put("policy", policy());
        data.put("state", state(examId, student.getId()));
        data.put("signal", null);
        // 只下发本次进入考试之后产生的新指令，避免历史强制交卷指令误锁新会话
        int afterId = intParam(req, "afterId", 0);
        String sql = "SELECT * FROM exam_monitor_signal WHERE exam_id=? AND (student_id=0 OR student_id=?) "
                + "AND id > ?" + (afterId > 0 ? "" : " AND cmd <> 'FORCE_SUBMIT'")
                + " ORDER BY id DESC LIMIT 1";
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, examId); ps.setInt(2, student.getId()); ps.setInt(3, afterId);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                Map<String, Object> sig = new LinkedHashMap<>();
                sig.put("id", rs.getInt("id"));
                sig.put("examId", rs.getInt("exam_id"));
                sig.put("studentId", rs.getInt("student_id"));
                sig.put("cmd", rs.getString("cmd"));
                String pj = rs.getString("params_json");
                sig.put("params", pj);
                int pMin = extractMin(pj, 45), pMax = extractMax(pj, 150);
                Map<String, Object> pObj = new LinkedHashMap<>();
                pObj.put("minSec", pMin);
                pObj.put("maxSec", pMax);
                sig.put("paramsObj", pObj);
                sig.put("status", rs.getInt("status"));
                sig.put("createdAt", rs.getTimestamp("created_at"));
                data.put("signal", sig);
            }
        } catch (Exception e) {
            fail(resp, "读取监考指令失败", 500); return;
        }
        ok(resp, data);
    }

    /**
     * 学生端实时帧推送：只更新服务端内存中的最新画面，供老师端实时预览。
     * 不写 exam_monitor_capture、不写图片文件、不写抓拍计数，抓拍完全由老师端自行截取。
     */
    private void studentLiveFrame(HttpServletRequest req, HttpServletResponse resp, User student) throws IOException {
        int examId = intParam(req, "examId", 0);
        if (examId <= 0) { fail(resp, "缺少考试编号", 400); return; }
        Map<String, Object> cfg = config();
        if (!Boolean.TRUE.equals(cfg.get("enabled"))) { fail(resp, "实时屏幕共享已由考务关闭", 403); return; }
        int maxKb = Math.min(parseIntSafe(String.valueOf(cfg.get("maxKb")), 900), 350);
        byte[] bytes = decodeJpeg(req, maxKb);
        LiveFrameStore.update(examId, student.getId(), bytes);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("version", LiveFrameStore.version(examId, student.getId()));
        result.put("size", bytes.length);
        result.put("ts", System.currentTimeMillis());
        ok(resp, result);
    }

    private void studentShareStatus(HttpServletRequest req, HttpServletResponse resp, User student) throws IOException {
        int examId = intParam(req, "examId", 0);
        String status = param(req, "status", "");
        if (examId <= 0 || !status.matches("IDLE|REQUESTED|SHARING|DECLINED|STOPPED")) {
            fail(resp, "参数错误", 400); return;
        }
        if ("STOPPED".equals(status) || "DECLINED".equals(status)) LiveFrameStore.clear(examId, student.getId());
        Integer rand = null;
        Integer minSec = null, maxSec = null;
        if ("SHARING".equals(status)) rand = intParam(req, "randomEnabled", 0);
        if ("STOPPED".equals(status)) rand = 0;
        Map<String, Object> cfg = config();
        minSec = intParam(req, "minSec", parseIntSafe(String.valueOf(cfg.get("minSec")), 45));
        maxSec = intParam(req, "maxSec", parseIntSafe(String.valueOf(cfg.get("maxSec")), 150));
        if (minSec < 10) minSec = 10;
        if (maxSec < minSec) maxSec = minSec + 30;
        upsertState(examId, student.getId(), status, rand, minSec, maxSec, null, false);
        int signalId = intParam(req, "signalId", 0);
        if (signalId > 0) {
            int st = "DECLINED".equals(status) ? 2 : 1;
            try (Connection conn = DBUtil.getConn();
                 PreparedStatement ps = conn.prepareStatement(
                         "UPDATE exam_monitor_signal SET status=?,handled_at=NOW(),result_msg=? "
                         + "WHERE id=? AND student_id=? AND student_id>0")) {
                ps.setInt(1, st);
                ps.setString(2, "考生端状态：" + status);
                ps.setInt(3, signalId);
                ps.setInt(4, student.getId());
                ps.executeUpdate();
            } catch (Exception ignored) {}
        }
        String fp = AdmissionService.deviceFingerprint(req, param(req, "deviceId", ""));
        AdmissionService.audit(examId, student.getId(), "SCREEN_SHARE", "CLIENT",
                0, "LOG", fp, LogUtil.clientIp(req),
                "考务实时屏幕共享授权状态：" + status + "（正常考务流程留痕，不计入违规或风险分）");
        ok(resp, state(examId, student.getId()));
    }

    private void studentAck(HttpServletRequest req, HttpServletResponse resp, User student) throws IOException {
        int examId = intParam(req, "examId", 0);
        int signalId = intParam(req, "signalId", 0);
        String result = param(req, "result", "EXECUTED");
        if (examId <= 0 || signalId <= 0) { fail(resp, "参数错误", 400); return; }
        int st = "DECLINED".equals(result) || "UNSUPPORTED".equals(result) ? 2 : 1;
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE exam_monitor_signal SET status=?,handled_at=NOW(),result_msg=? "
                     + "WHERE id=? AND exam_id=? AND student_id=? AND student_id>0")) {
            ps.setInt(1, st);
            ps.setString(2, result);
            ps.setInt(3, signalId);
            ps.setInt(4, examId);
            ps.setInt(5, student.getId());
            ps.executeUpdate();
        } catch (Exception e) { fail(resp, "指令回执失败", 500); return; }
        ok(resp, "已回执");
    }

    // ---------------- 实时共享信令（WebRTC） ----------------

    private void rtcPost(HttpServletRequest req, HttpServletResponse resp, User user, boolean isStudent) throws IOException {
        int examId = intParam(req, "examId", 0);
        int toUser = intParam(req, "toUser", 0);
        String type = param(req, "type", "").toUpperCase();
        String payload = param(req, "payload", "");
        if (examId <= 0 || toUser <= 0 || !type.matches("OFFER|ANSWER|ICE|BYE")) {
            fail(resp, "实时共享信令参数错误", 400); return;
        }
        if (payload.length() > 30000) { fail(resp, "信令内容过长", 400); return; }
        if (!isStudent) checkStaffPermission(req, user, examId, req.getServletPath().startsWith("/api/admin/"));
        User target = userDao.findById(toUser);
        if (target == null || target.getRole() == null) { fail(resp, "信令接收人不存在", 400); return; }
        int targetRole = target.getRole();
        if (isStudent && targetRole == 3) { fail(resp, "信令接收人无效", 400); return; }
        if (!isStudent && targetRole != 3) { fail(resp, "信令接收人不是考生", 400); return; }
        int id = -1;
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO exam_rtc_signal(exam_id,from_user,to_user,type,payload,created_at) "
                     + "VALUES(?,?,?,?,?,NOW())", PreparedStatement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, examId);
            ps.setInt(2, user.getId());
            ps.setInt(3, toUser);
            ps.setString(4, type);
            ps.setString(5, payload);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            if (keys.next()) id = keys.getInt(1);
        } catch (Exception e) {
            fail(resp, "写入实时共享信令失败", 500); return;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("signalId", id);
        result.put("type", type);
        ok(resp, result);
    }

    private void rtcPull(HttpServletRequest req, HttpServletResponse resp, User user, boolean isStudent) throws IOException {
        int examId = intParam(req, "examId", 0);
        int afterId = intParam(req, "afterId", 0);
        if (examId <= 0) { fail(resp, "缺少考试编号", 400); return; }
        if (!isStudent) checkStaffPermission(req, user, examId, req.getServletPath().startsWith("/api/admin/"));
        List<Map<String, Object>> messages = new ArrayList<>();
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM exam_rtc_signal WHERE exam_id=? AND to_user=? AND id>? "
                     + "ORDER BY id ASC LIMIT 30")) {
            ps.setInt(1, examId);
            ps.setInt(2, user.getId());
            ps.setInt(3, afterId);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", rs.getInt("id"));
                m.put("fromUser", rs.getInt("from_user"));
                m.put("toUser", rs.getInt("to_user"));
                m.put("type", rs.getString("type"));
                m.put("payload", rs.getString("payload"));
                m.put("createdAt", rs.getTimestamp("created_at"));
                messages.add(m);
            }
        } catch (Exception e) {
            fail(resp, "读取实时共享信令失败", 500); return;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("messages", messages);
        ok(resp, result);
    }

    // ---------------- 教师 / 管理员 ----------------

    private void checkStaffPermission(HttpServletRequest req, User staff, int examId, boolean admin) {
        if (examId <= 0) throw new IllegalArgumentException("缺少考试编号");
        if (admin) return;
        Exam exam = examDao.findById(examId);
        if (exam == null) throw new SecurityException("考试不存在");
        if (!scoreDao.isExamOwnedByTeacher(examId, staff.getId())) throw new SecurityException("无权监控该考试");
    }

    /** 读取学生端内存中的最新实时帧（纯预览，不查抓拍表） */
    private void staffLiveFrame(HttpServletRequest req, HttpServletResponse resp, User staff, boolean admin) throws IOException {
        int examId = intParam(req, "examId", 0);
        int studentId = intParam(req, "studentId", 0);
        checkStaffPermission(req, staff, examId, admin);
        if (studentId <= 0) { fail(resp, "缺少考生编号", 400); return; }
        LiveFrameStore.Frame frame = LiveFrameStore.get(examId, studentId);
        if (frame == null) { fail(resp, "暂无实时画面", 404); return; }
        resp.setContentType("image/jpeg");
        resp.setHeader("Cache-Control", "no-store, private");
        resp.setHeader("X-Live-Version", String.valueOf(frame.version));
        resp.setContentLength(frame.jpeg.length);
        resp.getOutputStream().write(frame.jpeg);
    }

    /**
     * 老师端从实时画面自行抓拍并留痕：只有老师/管理员点击抓拍（或老师端定时抓拍）才会调用，
     * 学生端无法触发本接口，抓拍记录清晰标注 TAGGER/老师端来源。
     */
    private void teacherCapture(HttpServletRequest req, HttpServletResponse resp, User staff, boolean admin) throws IOException {
        int examId = intParam(req, "examId", 0);
        int studentId = intParam(req, "studentId", 0);
        checkStaffPermission(req, staff, examId, admin);
        if (studentId <= 0) { fail(resp, "缺少考生编号", 400); return; }
        Map<String, Object> cfg = config();
        if (!Boolean.TRUE.equals(cfg.get("enabled"))) { fail(resp, "抓拍留痕功能已由考务关闭", 403); return; }
        String source = param(req, "source", "SCREEN");
        String trigger = param(req, "triggerType", "TEACHER");
        if (!"SCREEN".equals(source) && !"CAMERA".equals(source) && !"SNAPSHOT".equals(source)) source = "SCREEN";
        if (!"TEACHER".equals(trigger) && !"RANDOM".equals(trigger)) trigger = "TEACHER";
        int maxKb = parseIntSafe(String.valueOf(cfg.get("maxKb")), 900);
        byte[] bytes = decodeJpeg(req, maxKb);

        String day = new SimpleDateFormat("yyyyMMdd").format(new Date());
        String filename = "c_" + System.currentTimeMillis() + "_" + random.nextInt(100000) + ".jpg";
        String rel = "captures/e" + examId + "/s" + studentId + "/" + day + "/" + filename;
        File dir = new File(req.getServletContext().getRealPath("/") + "uploads/" + rel.substring(0, rel.lastIndexOf('/')));
        if (!dir.exists() && !dir.mkdirs()) { fail(resp, "无法创建抓拍存储目录", 500); return; }
        try {
            Files.write(new File(dir, filename).toPath(), bytes);
        } catch (Exception e) {
            fail(resp, "抓拍图片写入失败", 500); return;
        }
        String fp = AdmissionService.deviceFingerprint(req, "");
        String ip = LogUtil.clientIp(req);
        int captureId = -1;
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO exam_monitor_capture(exam_id,student_id,source,trigger_type,signal_id,"
                     + "image_path,image_size,device_id,device_fp,ip,client_ts,created_at) "
                     + "VALUES(?,?,?,?,NULL,?,?,?,?,?,?,NOW())", PreparedStatement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, examId);
            ps.setInt(2, studentId);
            ps.setString(3, source);
            ps.setString(4, trigger);
            ps.setString(5, "uploads/" + rel);
            ps.setInt(6, bytes.length);
            ps.setString(7, "STAFF");
            ps.setString(8, fp);
            ps.setString(9, ip);
            ps.setLong(10, System.currentTimeMillis());
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            if (keys.next()) captureId = keys.getInt(1);
        } catch (Exception e) {
            fail(resp, "抓拍留痕入库失败", 500); return;
        }
        upsertState(examId, studentId, null, null, null, null, captureId, true);
        AdmissionService.audit(examId, studentId, "SCREEN_CAPTURE", "STAFF", 0,
                "LOG", fp, ip, "老师端从实时共享画面主动抓拍，抓拍编号：" + captureId
                + "，来源：" + source + "，触发：" + trigger
                + "（正常考务留痕，仅用于人工复核，不计入违规）");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("captureId", captureId);
        result.put("studentId", studentId);
        result.put("imageUrl", req.getContextPath() + CTX_IMAGE_PREFIX + "?id=" + captureId);
        result.put("size", bytes.length);
        result.put("createdAt", new Date());
        ok(resp, "老师端抓拍已留存", result);
    }

    private void staffOverview(HttpServletRequest req, HttpServletResponse resp, User staff, boolean admin) throws IOException {
        int examId = intParam(req, "examId", 0);
        checkStaffPermission(req, staff, examId, admin);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("config", config());
        data.put("policy", policy());
        String base = req.getContextPath() + CTX_IMAGE_PREFIX;
        try (Connection conn = DBUtil.getConn()) {
            Map<String, Object> states = new LinkedHashMap<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT st.*,u.username,u.real_name FROM exam_monitor_share_state st "
                    + "JOIN user u ON u.id=st.student_id WHERE st.exam_id=? ORDER BY st.updated_at DESC")) {
                ps.setInt(1, examId);
                ResultSet rs = ps.executeQuery();
                while (rs.next()) {
                    int sid = rs.getInt("student_id");
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("studentId", sid);
                    m.put("username", rs.getString("username"));
                    m.put("realName", rs.getString("real_name"));
                    m.put("status", rs.getString("status"));
                    m.put("randomEnabled", rs.getInt("random_enabled"));
                    m.put("randomMinSec", rs.getInt("random_min_sec"));
                    m.put("randomMaxSec", rs.getInt("random_max_sec"));
                    m.put("lastCaptureId", rs.getObject("last_capture_id"));
                    m.put("lastCaptureAt", rs.getTimestamp("last_capture_at"));
                    m.put("captureCount", rs.getInt("capture_count"));
                    m.put("liveVersion", LiveFrameStore.version(examId, sid));
                    m.put("updatedAt", rs.getTimestamp("updated_at"));
                    states.put(String.valueOf(sid), m);
                }
            }
            data.put("states", states);

            java.util.List<Map<String, Object>> captures = new java.util.ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT c.id,c.exam_id,c.student_id,c.source,c.trigger_type,c.signal_id,c.image_size,"
                    + "c.device_fp,c.ip,c.client_ts,c.created_at,u.username,u.real_name "
                    + "FROM exam_monitor_capture c JOIN user u ON u.id=c.student_id "
                    + "WHERE c.exam_id=? ORDER BY c.id DESC LIMIT 80")) {
                ps.setInt(1, examId);
                ResultSet rs = ps.executeQuery();
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getInt("id"));
                    m.put("studentId", rs.getInt("student_id"));
                    m.put("username", rs.getString("username"));
                    m.put("realName", rs.getString("real_name"));
                    m.put("source", rs.getString("source"));
                    m.put("triggerType", rs.getString("trigger_type"));
                    m.put("signalId", rs.getObject("signal_id"));
                    m.put("imageSize", rs.getInt("image_size"));
                    m.put("ip", rs.getString("ip"));
                    m.put("createdAt", rs.getTimestamp("created_at"));
                    m.put("imageUrl", base + "?id=" + rs.getInt("id"));
                    captures.add(m);
                }
            }
            data.put("captures", captures);

            java.util.List<Map<String, Object>> signals = new java.util.ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT s.*,u.username,u.real_name FROM exam_monitor_signal s "
                    + "LEFT JOIN user u ON u.id=s.student_id WHERE s.exam_id=? ORDER BY s.id DESC LIMIT 30")) {
                ps.setInt(1, examId);
                ResultSet rs = ps.executeQuery();
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getInt("id"));
                    m.put("studentId", rs.getInt("student_id"));
                    m.put("username", rs.getString("username"));
                    m.put("realName", rs.getString("real_name"));
                    m.put("cmd", rs.getString("cmd"));
                    m.put("params", rs.getString("params_json"));
                    m.put("status", rs.getInt("status"));
                    m.put("resultMsg", rs.getString("result_msg"));
                    m.put("createdAt", rs.getTimestamp("created_at"));
                    m.put("handledAt", rs.getTimestamp("handled_at"));
                    signals.add(m);
                }
            }
            data.put("signals", signals);
        } catch (Exception e) {
            fail(resp, "读取监控画面数据失败", 500); return;
        }
        ok(resp, data);
    }

    private void staffSignal(HttpServletRequest req, HttpServletResponse resp, User staff, boolean admin) throws IOException {
        int examId = intParam(req, "examId", 0);
        int studentId = intParam(req, "studentId", 0);
        String cmd = param(req, "cmd", "");
        checkStaffPermission(req, staff, examId, admin);
        if (!cmd.matches("REQUEST_SHARE|STOP_SHARE")) {
            fail(resp, "不支持的监控指令：" + cmd
                    + "；抓拍请在实时画面中由老师端自行截取", 400);
            return;
        }
        int id = -1;
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO exam_monitor_signal(exam_id,student_id,cmd,params_json,status,created_by,created_at) "
                     + "VALUES(?,?,?,'{}',?,?,NOW())", PreparedStatement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, examId);
            ps.setInt(2, studentId);
            ps.setString(3, cmd);
            ps.setInt(4, 0);
            ps.setInt(5, staff.getId());
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            if (keys.next()) id = keys.getInt(1);
        } catch (Exception e) {
            fail(resp, "下发监考指令失败", 500); return;
        }
        AdmissionService.audit(examId, studentId, "MONITOR_SIGNAL", "SERVER", 0, "LOG",
                null, LogUtil.clientIp(req), "下发正常考务实时监控指令：" + cmd
                + (studentId == 0 ? "（全体考生）" : "") + "（不计入考生违规或风险分）");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("signalId", id);
        result.put("cmd", cmd);
        ok(resp, "指令已下发，等待考生端响应", result);
    }

    private int extractMin(String json, int def) {
        if (json == null) return def;
        Matcher m = MIN_SEC.matcher(json);
        return m.find() ? parseIntSafe(m.group(1), def) : def;
    }

    private int extractMax(String json, int def) {
        if (json == null) return def;
        Matcher m = MAX_SEC.matcher(json);
        return m.find() ? parseIntSafe(m.group(1), def) : def;
    }
}
