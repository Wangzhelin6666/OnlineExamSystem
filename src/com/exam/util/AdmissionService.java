package com.exam.util;

import com.exam.entity.Exam;
import com.exam.entity.User;

import javax.servlet.http.HttpServletRequest;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 考前准入与服务端可信留痕服务：
 * - 资格校验、错峰准入、设备指纹交叉验证；
 * - 服务端记录心跳、违规、设备切换、答题事件确认，不依赖前端 JS 的单方面记录；
 * - 风险分级只做预警与人工复核输入，不直接由算法判定作弊。
 */
public final class AdmissionService {
    private AdmissionService() {}

    public static final class AdmissionResult {
        public boolean allowed;
        public int code = 200;
        public String message;
        public Map<String, Object> candidate;
        public long admitAt;
        public long waitSeconds;
    }

    public static Map<String, Object> candidate(int examId, int studentId) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "SELECT c.*, s.site_name, s.city FROM exam_candidate c "
                    + "LEFT JOIN exam_site s ON c.site_id=s.id WHERE c.exam_id=? AND c.student_id=?");
            pst.setInt(1, examId);
            pst.setInt(2, studentId);
            rs = pst.executeQuery();
            if (!rs.next()) return null;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", rs.getInt("id"));
            m.put("examId", rs.getInt("exam_id"));
            m.put("studentId", rs.getInt("student_id"));
            m.put("siteId", rs.getObject("site_id"));
            m.put("siteName", rs.getString("site_name"));
            m.put("city", rs.getString("city"));
            m.put("batchNo", rs.getInt("batch_no"));
            m.put("admitOffsetSec", rs.getInt("admit_offset_sec"));
            m.put("eligible", rs.getInt("eligible"));
            m.put("verifyStatus", rs.getInt("verify_status"));
            m.put("verifyMethod", rs.getString("verify_method"));
            m.put("verifyTime", rs.getTimestamp("verify_time"));
            m.put("checkinTime", rs.getTimestamp("checkin_time"));
            return m;
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        } finally {
            DBUtil.close(conn, pst, rs);
        }
    }

    /** 确保考生资格记录存在（首次进入自动登记，兼容历史考试） */
    public static Map<String, Object> ensureCandidate(Exam exam, User student) {
        Map<String, Object> c = candidate(exam.getId(), student.getId());
        if (c != null) return c;
        int stagger = exam.getStaggerSeconds() == null ? 0 : exam.getStaggerSeconds();
        int batch = (student.getId() % 4) + 1;
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "INSERT IGNORE INTO exam_candidate(exam_id,student_id,site_id,batch_no,admit_offset_sec,eligible,verify_status,verify_method) "
                    + "VALUES(?,?,?,?,?,1,1,'AUTO_REALNAME')");
            pst.setInt(1, exam.getId());
            pst.setInt(2, student.getId());
            pst.setObject(3, exam.getSiteId());
            pst.setInt(4, batch);
            pst.setInt(5, batch * stagger);
            pst.executeUpdate();
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return candidate(exam.getId(), student.getId());
    }

    public static AdmissionResult check(Exam exam, User student) {
        AdmissionResult r = new AdmissionResult();
        Map<String, Object> c = ensureCandidate(exam, student);
        r.candidate = c;
        long admitAt = exam.getStartTime().getTime();
        if (c != null && c.get("admitOffsetSec") != null) {
            admitAt += ((Number) c.get("admitOffsetSec")).longValue() * 1000L;
        }
        r.admitAt = admitAt;
        if (c == null || Integer.valueOf(0).equals(c.get("eligible"))) {
            r.allowed = false; r.code = 403;
            r.message = "您未列入本场考试资格名单，请联系考务管理员";
            return r;
        }
        if (c.get("verifyStatus") != null && Integer.valueOf(0).equals(c.get("verifyStatus"))) {
            r.allowed = false; r.code = 403;
            r.message = "考前身份/环境核验尚未完成，请先在考点完成核验";
            return r;
        }
        long now = System.currentTimeMillis();
        if (now < admitAt) {
            r.allowed = false; r.code = 403;
            r.waitSeconds = (admitAt - now + 999) / 1000;
            r.message = "错峰入场：本批次将于 " + r.waitSeconds + " 秒后开放，请稍候";
            return r;
        }
        r.allowed = true;
        r.message = "准入通过";
        return r;
    }

    /** 服务端设备指纹：User-Agent + 语言 + 客户端设备ID + IP 前缀哈希 */
    public static String deviceFingerprint(HttpServletRequest req, String deviceId) {
        String ua = req == null ? "" : String.valueOf(req.getHeader("User-Agent"));
        String lang = req == null ? "" : String.valueOf(req.getHeader("Accept-Language"));
        String ip = req == null ? "" : LogUtil.clientIp(req);
        if (ip != null && ip.contains(".")) ip = ip.substring(0, ip.lastIndexOf('.'));
        return sha256(ua + "|" + lang + "|" + deviceId + "|" + ip).substring(0, 16);
    }

    public static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(input.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }

    /** 服务端可信留痕：落库审计事件，并记录风险等级与处置动作 */
    public static void audit(int examId, int studentId, String type, String source,
                             int riskLevel, String action, String deviceFp, String ip, String detail) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "INSERT INTO exam_audit_event(exam_id,student_id,event_type,source,risk_level,action,device_fp,ip,detail) "
                    + "VALUES(?,?,?,?,?,?,?,?,?)");
            pst.setInt(1, examId);
            pst.setInt(2, studentId);
            pst.setString(3, type);
            pst.setString(4, source);
            pst.setInt(5, riskLevel);
            pst.setString(6, action);
            pst.setString(7, deviceFp);
            pst.setString(8, ip);
            pst.setString(9, detail == null ? "" : (detail.length() > 450 ? detail.substring(0, 450) : detail));
            pst.executeUpdate();
        } catch (Exception e) {
            System.err.println("[AdmissionService] 审计留痕失败: " + e.getMessage());
        } finally {
            DBUtil.close(conn, pst, null);
        }
    }

    /** 风险分级计算：仅输出预警等级与建议处置，最终作弊认定由人工复核 */
    public static Map<String, Object> risk(int examId, int studentId) {
        int score = 0, violations = 0, heartLoss = 0, switches = 0;
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "SELECT event_type,COUNT(*) c FROM exam_audit_event WHERE exam_id=? AND student_id=? "
                    + "AND create_time > DATE_SUB(NOW(), INTERVAL 3 HOUR) GROUP BY event_type");
            pst.setInt(1, examId);
            pst.setInt(2, studentId);
            rs = pst.executeQuery();
            while (rs.next()) {
                String t = rs.getString("event_type");
                int c = rs.getInt("c");
                if ("VIOLATION".equals(t)) violations += c;
                if ("HEARTBEAT_LOSS".equals(t)) heartLoss += c;
                if ("DEVICE_SWITCH".equals(t)) switches += c;
            }
            DBUtil.closeQuietly(rs); DBUtil.closeQuietly(pst);
            pst = conn.prepareStatement("SELECT COUNT(*) FROM exam_violation WHERE exam_id=? AND student_id=?");
            pst.setInt(1, examId); pst.setInt(2, studentId);
            rs = pst.executeQuery();
            if (rs.next()) violations += rs.getInt(1);
        } catch (Exception ignored) {
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        score = violations * 12 + heartLoss * 8 + switches * 15;
        int level = score >= 60 ? 3 : (score >= 30 ? 2 : (score > 0 ? 1 : 0));
        String action = level >= 3 ? "MANUAL_REVIEW" : (level >= 2 ? "REMIND" : "LOG");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("score", score);
        m.put("level", level);
        m.put("levelName", new String[]{"正常", "低风险", "中风险", "高风险"}[level]);
        m.put("action", action);
        m.put("violations", violations);
        m.put("heartbeatLoss", heartLoss);
        m.put("deviceSwitch", switches);
        m.put("humanDecisionRequired", true);
        try (Connection c2 = DBUtil.getConn();
             PreparedStatement ps = c2.prepareStatement(
                     "UPDATE student_exam_score SET risk_score=?,risk_level=? WHERE exam_id=? AND student_id=?")) {
            ps.setInt(1, score); ps.setInt(2, level); ps.setInt(3, examId); ps.setInt(4, studentId);
            ps.executeUpdate();
        } catch (Exception ignored) {}
        return m;
    }

    /** 检查考点是否存在「答卷冻结」应急处置 */
    public static boolean isExamFrozen(int examId) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "SELECT COUNT(*) FROM exam_emergency_event WHERE (exam_id=? OR exam_id IS NULL) "
                    + "AND status=1 AND action_text LIKE '%答卷冻结%'");
            pst.setInt(1, examId);
            rs = pst.executeQuery();
            return rs.next() && rs.getInt(1) > 0;
        } catch (Exception ignored) {
            return false;
        } finally {
            DBUtil.close(conn, pst, rs);
        }
    }
}
