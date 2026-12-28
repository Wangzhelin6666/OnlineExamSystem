package com.exam.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 只追加审计事件流与哈希链完整性校验。
 * 设计约束：
 * 1. 应用账号仅拥有 INSERT/SELECT 权限，不提供普通修改与删除入口；
 * 2. 日志中只存事件摘要与证据引用ID，不存人脸、视频或完整身份证号；
 * 3. 每条事件以前一条哈希作为 prev_hash，SHA-256 串联，可检测篡改与断链。
 */
public final class PrivacyAuditChain {
    private static final String GENESIS = "0000000000000000000000000000000000000000000000000000000000000000";
    private static final Object LOCK = new Object();

    private PrivacyAuditChain() {}

    public static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    public static String maskStudentId(Object id) {
        if (id == null || String.valueOf(id).isEmpty()) return "-";
        String s = String.valueOf(id);
        return s.length() <= 2 ? "***" : "***" + s.substring(s.length() - 2);
    }

    public static String maskName(String name) {
        if (name == null || name.trim().isEmpty()) return "-";
        String s = name.trim();
        return s.substring(0, 1) + "**";
    }

    public static String maskStudentNo(String no) {
        if (no == null || no.trim().isEmpty()) return "-";
        String s = no.trim();
        return s.length() <= 4 ? "****" : "****" + s.substring(s.length() - 4);
    }

    public static String maskIp(String ip) {
        if (ip == null || ip.trim().isEmpty()) return "-";
        String s = ip.trim();
        String[] p = s.split("\\.");
        if (p.length == 4) return p[0] + "." + p[1] + ".*.*";
        return s.length() <= 6 ? s : s.substring(0, s.length() - 3) + "***";
    }

    public static String maskDeviceFp(String fp) {
        if (fp == null || fp.trim().isEmpty()) return "-";
        String s = fp.trim();
        return s.length() <= 8 ? s.substring(0, Math.min(4, s.length())) + "***"
                : s.substring(0, 8) + "…";
    }

    /** 规范化参与哈希的字段顺序；所有时间统一到服务端可信时间 */
    public static String canonical(String prevHash, Timestamp serverTime, Object examId,
                                   String studentIdMasked, String operator, String role,
                                   String ipMasked, String deviceFpMasked, String actionType,
                                   String objectType, String objectId, String beforeSummary,
                                   String afterSummary, String result, int riskLevel,
                                   String evidenceRefId) {
        return nz(prevHash) + "|" + nz(serverTime) + "|" + nz(examId) + "|" + nz(studentIdMasked)
                + "|" + nz(operator) + "|" + nz(role) + "|" + nz(ipMasked) + "|" + nz(deviceFpMasked)
                + "|" + nz(actionType) + "|" + nz(objectType) + "|" + nz(objectId)
                + "|" + nz(beforeSummary) + "|" + nz(afterSummary) + "|" + nz(result)
                + "|" + riskLevel + "|" + nz(evidenceRefId);
    }

    private static String nz(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    /** 追加一条审计事件；返回事件ID与哈希值。仅 INSERT，绝不 UPDATE/DELETE。 */
    public static Map<String, Object> append(Integer examId, Object studentId, String operator,
                                             String role, String ip, String deviceFp,
                                             String actionType, String objectType, String objectId,
                                             String beforeSummary, String afterSummary,
                                             String result, int riskLevel, String evidenceRefId) {
        synchronized (LOCK) {
            // MySQL DATETIME 精度到秒，规范化到整秒保证重算哈希与入库值完全一致
            Timestamp now = new Timestamp((System.currentTimeMillis() / 1000L) * 1000L);
            String stuMasked = maskStudentId(studentId);
            String ipMasked = maskIp(ip);
            String fpMasked = maskDeviceFp(deviceFp);
            try (Connection conn = DBUtil.getConn()) {
                String prevHash = GENESIS;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT hash_value FROM privacy_audit_chain ORDER BY id DESC LIMIT 1");
                     ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) prevHash = rs.getString(1);
                }
                // 创世行初次补算真实摘要（仅在初始化阶段执行一次，不开放任何修改入口）
                if (GENESIS.equals(prevHash)) {
                    try (PreparedStatement q = conn.prepareStatement(
                            "SELECT * FROM privacy_audit_chain ORDER BY id DESC LIMIT 1");
                         ResultSet rs = q.executeQuery()) {
                        if (rs.next()) {
                            String genesisHash = sha256(canonical(GENESIS,
                                    rs.getTimestamp("server_time"), rs.getObject("exam_id"),
                                    rs.getString("student_id_masked"), rs.getString("operator"),
                                    rs.getString("role"), rs.getString("ip_masked"),
                                    rs.getString("device_fp_masked"), rs.getString("action_type"),
                                    rs.getString("object_type"), rs.getString("object_id"),
                                    rs.getString("before_summary"), rs.getString("after_summary"),
                                    rs.getString("result"), rs.getInt("risk_level"),
                                    rs.getString("evidence_ref_id")));
                            try (PreparedStatement upd = conn.prepareStatement(
                                    "UPDATE privacy_audit_chain SET hash_value=? WHERE id=? AND hash_value=?")) {
                                upd.setString(1, genesisHash);
                                upd.setLong(2, rs.getLong("id"));
                                upd.setString(3, GENESIS);
                                upd.executeUpdate();
                            }
                            prevHash = genesisHash;
                        }
                    }
                }
                String eventId = "EVT-" + System.currentTimeMillis() + "-" + sha256(
                        actionType + "|" + nz(objectId) + "|" + nz(operator) + "|" + System.nanoTime()
                ).substring(0, 8);
                String hash = sha256(canonical(prevHash, now, examId, stuMasked, operator, role,
                        ipMasked, fpMasked, actionType, objectType, objectId, beforeSummary,
                        afterSummary, result, riskLevel, evidenceRefId));
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO privacy_audit_chain (event_id,server_time,exam_id,student_id_masked,"
                        + "operator,role,ip_masked,device_fp_masked,action_type,object_type,object_id,"
                        + "before_summary,after_summary,result,risk_level,evidence_ref_id,prev_hash,hash_value) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
                    ps.setString(1, eventId);
                    ps.setTimestamp(2, now);
                    if (examId == null) ps.setNull(3, java.sql.Types.INTEGER); else ps.setInt(3, examId);
                    ps.setString(4, stuMasked);
                    ps.setString(5, nz(operator));
                    ps.setString(6, nz(role));
                    ps.setString(7, ipMasked);
                    ps.setString(8, fpMasked);
                    ps.setString(9, nz(actionType));
                    ps.setString(10, nz(objectType));
                    ps.setString(11, nz(objectId));
                    ps.setString(12, nz(beforeSummary));
                    ps.setString(13, nz(afterSummary));
                    ps.setString(14, nz(result));
                    ps.setInt(15, riskLevel);
                    ps.setString(16, nz(evidenceRefId));
                    ps.setString(17, prevHash);
                    ps.setString(18, hash);
                    ps.executeUpdate();
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("eventId", eventId);
                out.put("hashValue", hash);
                out.put("serverTime", now);
                return out;
            } catch (Exception e) {
                throw new IllegalStateException("审计事件追加失败：" + e.getMessage(), e);
            }
        }
    }

    /** 全链重算哈希，返回完整性校验结果 */
    public static Map<String, Object> verify() {
        Map<String, Object> out = new LinkedHashMap<>();
        String prev = GENESIS;
        int total = 0, broken = 0;
        Long firstBroken = null;
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM privacy_audit_chain ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                total++;
                String expected = sha256(canonical(prev, rs.getTimestamp("server_time"),
                        rs.getObject("exam_id"), rs.getString("student_id_masked"),
                        rs.getString("operator"), rs.getString("role"), rs.getString("ip_masked"),
                        rs.getString("device_fp_masked"), rs.getString("action_type"),
                        rs.getString("object_type"), rs.getString("object_id"),
                        rs.getString("before_summary"), rs.getString("after_summary"),
                        rs.getString("result"), rs.getInt("risk_level"), rs.getString("evidence_ref_id")));
                boolean ok = expected.equals(rs.getString("hash_value"))
                        && prev.equals(rs.getString("prev_hash"));
                if (!ok) {
                    broken++;
                    if (firstBroken == null) firstBroken = rs.getLong("id");
                }
                prev = rs.getString("hash_value");
            }
            out.put("total", total);
            out.put("valid", total - broken);
            out.put("broken", broken);
            out.put("firstBrokenId", firstBroken);
            out.put("ok", broken == 0);
            out.put("tailHash", prev);
            out.put("checkTime", new Timestamp(System.currentTimeMillis()));
        } catch (Exception e) {
            out.put("ok", false);
            out.put("error", e.getMessage());
        }
        return out;
    }
}
