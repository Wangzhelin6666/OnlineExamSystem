package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.Exam;
import com.exam.entity.User;
import com.exam.util.AdmissionService;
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
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.exam.util.DBUtil;

/**
 * 考试监控：屏幕共享与不定时截图抓拍。
 * 合规边界：
 * - 浏览器安全模型不允许静默采集屏幕，必须考生主动授权 getDisplayMedia()；
 * - 教师/管理员仅能下发请求或指令，画面采集与上报由考生端在授权后完成；
 * - 所有指令、授权结果、抓拍留痕写入审计表，风险只作人工复核输入，不直接判作弊。
 */
@WebServlet({"/api/student/monitorCapture", "/api/teacher/monitorCapture", "/api/admin/monitorCapture"})
public class MonitorCaptureServlet extends BaseServlet {
    private static final Pattern MIN_SEC = Pattern.compile("minSec[\"']?\\s*[:=]\\s*(\\d+)");
    private static final Pattern MAX_SEC = Pattern.compile("maxSec[\"']?\\s*[:=]\\s*(\\d+)");
    private final ScoreDao scoreDao = new ScoreDao();
    private final ExamDao examDao = new ExamDao();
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
                else if ("frame".equals(action)) studentFrame(req, resp, user);
                else if ("shareStatus".equals(action)) studentShareStatus(req, resp, user);
                else if ("ack".equals(action)) studentAck(req, resp, user);
                else fail(resp, "未知操作：" + action + "，支持 signal/frame/shareStatus/ack", 400);
            } else {
                boolean admin = req.getServletPath().startsWith("/api/admin/");
                if ("overview".equals(action)) staffOverview(req, resp, user, admin);
                else if ("signal".equals(action)) staffSignal(req, resp, user, admin);
                else fail(resp, "未知操作：" + action + "，支持 overview/signal", 400);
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
        cfg.put("frameSec", 3);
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
                else if ("monitor_share_frame_sec".equals(k)) cfg.put("frameSec", parseIntSafe(v, 3));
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
        // 广播指令 student_id=0 持续可见，由考生端本地记录已处理 id 去重
        String sql = "SELECT * FROM exam_monitor_signal WHERE exam_id=? AND (student_id=0 OR student_id=?) "
                + "ORDER BY id DESC LIMIT 1";
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, examId); ps.setInt(2, student.getId());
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

    private void studentFrame(HttpServletRequest req, HttpServletResponse resp, User student) throws IOException {
        int examId = intParam(req, "examId", 0);
        if (examId <= 0) { fail(resp, "缺少考试编号", 400); return; }
        Map<String, Object> cfg = config();
        if (!Boolean.TRUE.equals(cfg.get("enabled"))) { fail(resp, "屏幕抓拍功能已由考务关闭", 403); return; }
        String source = param(req, "source", "SCREEN");
        String trigger = param(req, "triggerType", "RANDOM");
        if (!"SCREEN".equals(source) && !"CAMERA".equals(source)) source = "SCREEN";
        if (!trigger.matches("RANDOM|TEACHER|SHARE|MANUAL")) trigger = "RANDOM";
        String imageData = param(req, "imageData", "");
        int comma = imageData.indexOf(',');
        if (imageData.startsWith("data:") && comma > 0) imageData = imageData.substring(comma + 1);
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(imageData);
        } catch (Exception e) {
            throw new IllegalArgumentException("图片数据格式不正确");
        }
        int maxBytes = parseIntSafe(String.valueOf(cfg.get("maxKb")), 900) * 1024;
        if (bytes.length < 32 || bytes.length > maxBytes) {
            throw new IllegalArgumentException("图片体积超出限制（最大 " + cfg.get("maxKb") + " KB）");
        }
        if (bytes[0] != (byte) 0xFF || bytes[1] != (byte) 0xD8 || bytes[2] != (byte) 0xFF) {
            throw new IllegalArgumentException("仅支持 JPEG 格式抓拍画面");
        }
        String day = new SimpleDateFormat("yyyyMMdd").format(new Date());
        String filename = "c_" + System.currentTimeMillis() + "_" + random.nextInt(100000) + ".jpg";
        String rel = "captures/e" + examId + "/s" + student.getId() + "/" + day + "/" + filename;
        File dir = new File(req.getServletContext().getRealPath("/") + "uploads/" + rel.substring(0, rel.lastIndexOf('/')));
        if (!dir.exists() && !dir.mkdirs()) { fail(resp, "无法创建抓拍存储目录", 500); return; }
        try {
            Files.write(new File(dir, filename).toPath(), bytes);
        } catch (Exception e) {
            fail(resp, "抓拍图片写入失败", 500); return;
        }
        int signalId = intParam(req, "signalId", 0);
        long clientTs = 0;
        try { clientTs = Long.parseLong(param(req, "clientTs", "0")); } catch (Exception ignored) {}
        String deviceId = param(req, "deviceId", "");
        String fp = AdmissionService.deviceFingerprint(req, deviceId);
        String ip = LogUtil.clientIp(req);
        int captureId = -1;
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO exam_monitor_capture(exam_id,student_id,source,trigger_type,signal_id,"
                     + "image_path,image_size,device_id,device_fp,ip,client_ts,created_at) "
                     + "VALUES(?,?,?,?,?,?,?,?,?,?,?,NOW())", PreparedStatement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, examId);
            ps.setInt(2, student.getId());
            ps.setString(3, source);
            ps.setString(4, trigger);
            if (signalId > 0) ps.setInt(5, signalId); else ps.setNull(5, java.sql.Types.INTEGER);
            ps.setString(6, "uploads/" + rel);
            ps.setInt(7, bytes.length);
            ps.setString(8, deviceId);
            ps.setString(9, fp);
            ps.setString(10, ip);
            if (clientTs > 0) ps.setLong(11, clientTs); else ps.setNull(11, java.sql.Types.BIGINT);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            if (keys.next()) captureId = keys.getInt(1);
        } catch (Exception e) {
            fail(resp, "抓拍留痕入库失败", 500); return;
        }
        upsertState(examId, student.getId(), "SHARING", null, null, null, captureId, true);
        AdmissionService.audit(examId, student.getId(), "SCREEN_CAPTURE", "CLIENT", 0,
                "MANUAL_REVIEW", fp, ip, "抓拍编号：" + captureId + "，来源：" + source + "，触发：" + trigger + "（需人工复核）");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("captureId", captureId);
        result.put("size", bytes.length);
        result.put("createdAt", new Date());
        ok(resp, "抓拍已留存", result);
    }

    private void studentShareStatus(HttpServletRequest req, HttpServletResponse resp, User student) throws IOException {
        int examId = intParam(req, "examId", 0);
        String status = param(req, "status", "");
        if (examId <= 0 || !status.matches("IDLE|REQUESTED|SHARING|DECLINED|STOPPED")) {
            fail(resp, "参数错误", 400); return;
        }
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
                "DECLINED".equals(status) ? 1 : 0, "MANUAL_REVIEW", fp, LogUtil.clientIp(req),
                "考生屏幕共享状态：" + status + "（授权结果留痕，不直接认定违规）");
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

    // ---------------- 教师 / 管理员 ----------------

    private void checkStaffPermission(HttpServletRequest req, User staff, int examId, boolean admin) {
        if (examId <= 0) throw new IllegalArgumentException("缺少考试编号");
        if (admin) return;
        Exam exam = examDao.findById(examId);
        if (exam == null) throw new SecurityException("考试不存在");
        if (!scoreDao.isExamOwnedByTeacher(examId, staff.getId())) throw new SecurityException("无权监控该考试");
    }

    private void staffOverview(HttpServletRequest req, HttpServletResponse resp, User staff, boolean admin) throws IOException {
        int examId = intParam(req, "examId", 0);
        checkStaffPermission(req, staff, examId, admin);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("config", config());
        data.put("policy", policy());
        String base = CTX_IMAGE_PREFIX;
        try (Connection conn = DBUtil.getConn()) {
            Map<String, Object> states = new LinkedHashMap<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT st.*,u.username,u.real_name FROM exam_monitor_share_state st "
                    + "JOIN user u ON u.id=st.student_id WHERE st.exam_id=? ORDER BY st.updated_at DESC")) {
                ps.setInt(1, examId);
                ResultSet rs = ps.executeQuery();
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("studentId", rs.getInt("student_id"));
                    m.put("username", rs.getString("username"));
                    m.put("realName", rs.getString("real_name"));
                    m.put("status", rs.getString("status"));
                    m.put("randomEnabled", rs.getInt("random_enabled"));
                    m.put("randomMinSec", rs.getInt("random_min_sec"));
                    m.put("randomMaxSec", rs.getInt("random_max_sec"));
                    m.put("lastCaptureId", rs.getObject("last_capture_id"));
                    m.put("lastCaptureAt", rs.getTimestamp("last_capture_at"));
                    m.put("captureCount", rs.getInt("capture_count"));
                    m.put("updatedAt", rs.getTimestamp("updated_at"));
                    states.put(String.valueOf(rs.getInt("student_id")), m);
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

    private static final String CTX_IMAGE_PREFIX = "/api/common/captureImage";

    private void staffSignal(HttpServletRequest req, HttpServletResponse resp, User staff, boolean admin) throws IOException {
        int examId = intParam(req, "examId", 0);
        int studentId = intParam(req, "studentId", 0);
        String cmd = param(req, "cmd", "");
        checkStaffPermission(req, staff, examId, admin);
        if (!cmd.matches("REQUEST_SHARE|CAPTURE_NOW|START_RANDOM|STOP_RANDOM|STOP_SHARE")) {
            fail(resp, "不支持的监控指令：" + cmd, 400); return;
        }
        Map<String, Object> cfg = config();
        int minSec = intParam(req, "minSec", parseIntSafe(String.valueOf(cfg.get("minSec")), 45));
        int maxSec = intParam(req, "maxSec", parseIntSafe(String.valueOf(cfg.get("maxSec")), 150));
        if (minSec < 10) minSec = 10;
        if (minSec > 600) minSec = 600;
        if (maxSec < minSec) maxSec = minSec + 30;
        if (maxSec > 900) maxSec = 900;
        String paramsJson = "{\"minSec\":" + minSec + ",\"maxSec\":" + maxSec + "}";
        int id = -1;
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO exam_monitor_signal(exam_id,student_id,cmd,params_json,status,created_by,created_at) "
                     + "VALUES(?,?,?,?,?,?,NOW())", PreparedStatement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, examId);
            ps.setInt(2, studentId);
            ps.setString(3, cmd);
            ps.setString(4, paramsJson);
            ps.setInt(5, 0);
            ps.setInt(6, staff.getId());
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            if (keys.next()) id = keys.getInt(1);
        } catch (Exception e) {
            fail(resp, "下发监考指令失败", 500); return;
        }
        // 教师/管理员直接设置本场随机抓拍状态，保证监控页即时反馈
        if ("START_RANDOM".equals(cmd)) {
            if (studentId > 0) upsertState(examId, studentId, null, 1, minSec, maxSec, null, false);
        } else if ("STOP_RANDOM".equals(cmd)) {
            if (studentId > 0) upsertState(examId, studentId, null, 0, null, null, null, false);
        }
        AdmissionService.audit(examId, studentId, "MONITOR_SIGNAL", "SERVER", 0, "MANUAL_REVIEW",
                null, LogUtil.clientIp(req), "下发监考指令：" + cmd + (studentId == 0 ? "（全体考生）" : "") + "，参数：" + paramsJson);
        Map<String, Object> pObj = new LinkedHashMap<>();
        pObj.put("minSec", minSec);
        pObj.put("maxSec", maxSec);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("signalId", id);
        result.put("cmd", cmd);
        result.put("params", pObj);
        result.put("paramsJson", paramsJson);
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
