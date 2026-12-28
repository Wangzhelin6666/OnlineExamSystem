package com.exam.servlet;

import com.exam.entity.User;
import com.exam.util.DBUtil;
import com.exam.util.LogUtil;
import com.exam.util.PrivacyAuditChain;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 隐私与审计中心统一入口：
 * 数据处理清单 / 策略变更审批 / 考前告知确认 / 证据访问审批 / 只追加审计事件流 /
 * 到期清理与争议冻结 / 考生异常标记申诉。
 * 定位：最小采集、明确目的、分级授权、人工复核、到期清理、全程可追溯。
 */
@WebServlet({"/api/admin/privacyCenter", "/api/teacher/privacyCenter", "/api/student/privacyCenter"})
public class PrivacyCenterServlet extends BaseServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getServletPath();
        String view = param(req, "view", "all");
        User op = currentUser(req);
        if (op == null) { fail(resp, "未登录", 401); return; }
        Map<String, Object> data = new LinkedHashMap<>();
        if ("/api/admin/privacyCenter".equals(path)) {
            ensureSeeded();
            if ("overview".equals(view)) data.put("overview", overview());
            else if ("inventory".equals(view)) data.put("inventory", queryMaps("SELECT * FROM exam_data_inventory ORDER BY id"));
            else if ("chain".equals(view)) data.put("chain", chainRows(intParam(req, "limit", 80)));
            else if ("consents".equals(view)) data.put("consents", consentRows());
            else if ("evidence".equals(view)) data.put("evidenceRequests", evidenceRows());
            else if ("appeals".equals(view)) data.put("appeals", appealRows());
            else {
                data.put("overview", overview());
                data.put("inventory", queryMaps("SELECT * FROM exam_data_inventory ORDER BY id"));
                data.put("policyChanges", queryMaps("SELECT * FROM exam_policy_change ORDER BY id DESC LIMIT 30"));
                data.put("consents", consentRows());
                data.put("evidenceRequests", evidenceRows());
                data.put("chain", chainRows(80));
                data.put("retentionTasks", queryMaps("SELECT * FROM exam_retention_task ORDER BY id"));
                data.put("appeals", appealRows());
                data.put("evidenceAccessLogs", evidenceAccessLogs());
                data.put("governance", governance());
            }
            ok(resp, data);
            return;
        }
        if ("/api/teacher/privacyCenter".equals(path)) {
            data.put("evidenceRequests", evidenceRows());
            data.put("inventory", queryMaps("SELECT data_key,data_category,enable_condition,purpose,retention_base_days,status,version "
                    + "FROM exam_data_inventory ORDER BY id"));
            ok(resp, data);
            return;
        }
        if ("/api/student/privacyCenter".equals(path)) {
            int examId = intParam(req, "examId", 0);
            int studentId = op.getId();
            data.put("consentVersion", "CONSENT-v3.3");
            data.put("consentTexts", queryMaps("SELECT data_key,data_category,consent_version,consent_text,alternative_channel "
                    + "FROM exam_data_inventory WHERE consent_version='CONSENT-v3.3' ORDER BY id"));
            data.put("myConsent", consentRows()
                    .stream().filter(m -> examId > 0
                            && m.get("exam_id") != null && Integer.valueOf(String.valueOf(m.get("exam_id"))) == examId
                            && m.get("student_id_masked") != null
                            && m.get("student_id_masked").equals(PrivacyAuditChain.maskStudentId(studentId)))
                    .limit(1).collect(java.util.stream.Collectors.toList()));
            data.put("myMarks", studentMarks(examId, studentId));
            data.put("myAppeals", appealRows().stream()
                    .filter(m -> examId <= 0 || (m.get("exam_id") != null
                            && Integer.valueOf(String.valueOf(m.get("exam_id"))) == examId
                            && m.get("student_id_masked") != null
                            && m.get("student_id_masked").equals(PrivacyAuditChain.maskStudentId(studentId))))
                    .collect(java.util.stream.Collectors.toList()));
            ok(resp, data);
            return;
        }
        fail(resp, "未知查询接口", 404);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        String path = req.getServletPath();
        User op = currentUser(req);
        if (op == null) { fail(resp, "未登录", 401); return; }
        String action = param(req, "action", "");
        String role = roleName(op.getRole());
        String ip = LogUtil.clientIp(req);

        try {
            if ("/api/admin/privacyCenter".equals(path)) {
                switch (action) {
                    case "applyEvidence": evidenceApply(req, resp, op, role, ip); return;
                    case "requestPolicyChange": changeRequest(req, resp, op, role, ip); return;
                    case "approvePolicyChange": changeApprove(req, resp, op, role, ip); return;
                    case "approveEvidence": evidenceApprove(req, resp, op, role, ip); return;
                    case "accessEvidence": evidenceAccess(req, resp, op, role, ip); return;
                    case "downloadEvidence": evidenceDownload(req, resp, op, role, ip); return;
                    case "resolveAppeal": appealResolve(req, resp, op, role, ip); return;
                    case "freezeRetention": retentionFreeze(req, resp, op, role, ip, true); return;
                    case "unfreezeRetention": retentionFreeze(req, resp, op, role, ip, false); return;
                    case "executeRetention": retentionExecute(req, resp, op, role, ip); return;
                    case "verifyChain":
                        ok(resp, "哈希链完整性校验完成", PrivacyAuditChain.verify());
                        return;
                    default: fail(resp, "未知操作：" + action, 400); return;
                }
            }
            if ("/api/teacher/privacyCenter".equals(path)) {
                if ("applyEvidence".equals(action)) { evidenceApply(req, resp, op, role, ip); return; }
                fail(resp, "未知操作：" + action, 400); return;
            }
            if ("/api/student/privacyCenter".equals(path)) {
                switch (action) {
                    case "confirmConsent": studentConsent(req, resp, op, role, ip, true); return;
                    case "withdrawConsent": studentConsent(req, resp, op, role, ip, false); return;
                    case "submitAppeal": studentAppeal(req, resp, op, role, ip); return;
                    default: fail(resp, "未知操作：" + action, 400); return;
                }
            }
            fail(resp, "未知接口", 404);
        } catch (IllegalStateException ex) {
            fail(resp, ex.getMessage(), 400);
        } catch (Exception ex) {
            ex.printStackTrace();
            fail(resp, "操作失败：" + ex.getMessage(), 500);
        }
    }

    private String roleName(Integer role) {
        if (role == null) return "未知";
        switch (role) {
            case 1: return "管理员";
            case 2: return "教师";
            case 3: return "学生";
            default: return "未知";
        }
    }

    /** 首次进入时从真实业务表回填代表性全链路事件，保证审计事件流与系统实际运行一致 */
    private void ensureSeeded() {
        if (count("SELECT COUNT(*) FROM privacy_audit_chain") > 1) return;
        for (Map<String, Object> c : queryMaps(
                "SELECT c.exam_id,c.student_id,c.verify_status,c.batch_no,u.real_name,ip FROM exam_candidate c "
                + "JOIN user u ON c.student_id=u.id ORDER BY c.id LIMIT 6")) {
            PrivacyAuditChain.append(intOf(c.get("exam_id")), c.get("student_id"), "考务系统", "服务端",
                    nz(c.get("ip")), null, "ADMIT_VERIFY", "IDENTITY",
                    "EXAM:" + c.get("exam_id") + "/STU:" + c.get("student_id"),
                    null, "入场核验状态=" + c.get("verify_status") + "，批次=" + c.get("batch_no"),
                    "SUCCESS", 0, null);
        }
        for (Map<String, Object> a : queryMaps(
                "SELECT exam_id,student_id,event_type,source,risk_level,action,ip,device_fp,detail "
                + "FROM exam_audit_event ORDER BY id DESC LIMIT 12")) {
            PrivacyAuditChain.append(intOf(a.get("exam_id")), a.get("student_id"), "服务端", "服务端",
                    nz(a.get("ip")), nz(a.get("device_fp")), nz(a.get("event_type")), "EXAM_EVENT",
                    "EXAM:" + a.get("exam_id") + "/STU:" + a.get("student_id"),
                    null, nz(a.get("detail")) + "（来源=" + a.get("source") + "，处置=" + a.get("action") + "）",
                    "SUCCESS", intOf(a.get("risk_level")), null);
        }
        for (Map<String, Object> cap : queryMaps(
                "SELECT exam_id,student_id,source,trigger_type,image_path,ip,created_at "
                + "FROM exam_monitor_capture ORDER BY id DESC LIMIT 5")) {
            PrivacyAuditChain.append(intOf(cap.get("exam_id")), cap.get("student_id"), "主监考", "教师",
                    nz(cap.get("ip")), null, "TEACHER_CAPTURE", "EVIDENCE",
                    "CAP:" + nz(cap.get("image_path")), null,
                    "老师端人工抓拍（" + cap.get("source") + "/" + cap.get("trigger_type") + "），仅存引用与定位信息",
                    "SUCCESS", 1, "CAPTURE:" + cap.get("image_path"));
        }
        for (Map<String, Object> s : queryMaps(
                "SELECT username,operation,content,ip FROM sys_log ORDER BY id DESC LIMIT 6")) {
            String opName = nz(s.get("operation"));
            String act = opName.contains("合规") || opName.contains("策略") ? "POLICY_CONFIG"
                    : (opName.contains("归档") ? "ARCHIVE" : (opName.contains("升级") ? "SYSTEM_UPGRADE" : "ADMIN_ACTION"));
            PrivacyAuditChain.append(null, null, nz(s.get("username")), "管理员",
                    nz(s.get("ip")), null, act, "ADMIN_ACTION", "SYS_LOG",
                    null, nz(s.get("content")), "SUCCESS", 0, null);
        }
    }

    private Map<String, Object> overview() {
        Map<String, Object> m = new LinkedHashMap<>();
        long active = count("SELECT COUNT(*) FROM exam_data_inventory WHERE status='ACTIVE'");
        long pendingPolicy = count("SELECT COUNT(*) FROM exam_policy_change WHERE status='PENDING'");
        long pendingEvidence = count("SELECT COUNT(*) FROM exam_evidence_request WHERE status='PENDING'");
        long pendingAppeals = count("SELECT COUNT(*) FROM exam_appeal WHERE status IN ('PENDING','REVIEWING')");
        long pendingMarks = count("SELECT COUNT(*) FROM exam_audit_event WHERE risk_level>=2");
        long expiring = count("SELECT COUNT(*) FROM exam_retention_task WHERE status='PENDING' AND plan_date<=DATE_ADD(CURDATE(), INTERVAL 30 DAY)");
        long consents = count("SELECT COUNT(*) FROM exam_consent_record WHERE checked=1 AND withdraw_time IS NULL");
        m.put("policyVersion", "v3.3 / CONSENT-v3.3");
        m.put("activeDataTypes", active);
        m.put("pendingPolicyChanges", pendingPolicy);
        m.put("pendingEvidenceRequests", pendingEvidence);
        m.put("pendingAppeals", pendingAppeals);
        m.put("pendingReviewMarks", pendingMarks);
        m.put("expiringSoon", expiring);
        m.put("confirmedConsents", consents);
        m.put("chain", PrivacyAuditChain.verify());
        return m;
    }

    private Map<String, Object> governance() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("appendOnly", "应用账号对 privacy_audit_chain 仅开放 INSERT/SELECT，页面无修改、删除入口");
        m.put("separateStore", "课程设计同库独立权限；超大型生产拆分为独立审计库 + WORM 不可变存储 + 异地备份 + 定期哈希校验");
        m.put("hashChain", "SHA-256 哈希链串联前后事件，可一键重算校验篡改或断链");
        m.put("noRawBiometrics", "日志仅存证据引用 ID 与定位信息，不存大段人脸、视频或完整身份证号");
        m.put("maskRule", "学号掩码（只留后4位）、姓名只显示姓、IP末段隐藏、页面不展示原始视频");
        m.put("decisionBoundary", "规则/模型仅标记「疑似异常」，最终违规认定与成绩处置由监考或复核教师人工裁定，支持考生申诉");
        m.put("noFaceRecognition", "考前身份核验优先账号、学籍、人工或规则核验；不默认做人脸识别；如使用须单独说明必要性、单独告知并提供替代方案");
        return m;
    }

    /** 策略变更申请：不能直接改，必须填原因、走审批 */
    private void changeRequest(HttpServletRequest req, HttpServletResponse resp, User op, String role, String ip)
            throws Exception {
        String key = param(req, "dataKey", "");
        String type = param(req, "changeType", "");
        String after = param(req, "afterValue", "");
        String reason = param(req, "reason", "");
        if (key.isEmpty() || type.isEmpty() || after.isEmpty() || reason.length() < 4) {
            fail(resp, "请填写数据类别、变更内容和不少于4个字的原因", 400); return;
        }
        List<Map<String, Object>> rows = queryMaps("SELECT * FROM exam_data_inventory WHERE data_key=?", key);
        if (rows.isEmpty()) { fail(resp, "数据类别不存在", 404); return; }
        Map<String, Object> cur = rows.get(0);
        String before = beforeValue(cur, type);
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO exam_policy_change (data_key,change_type,before_summary,after_summary,reason,"
                     + "applicant_id,applicant_name,status) VALUES (?,?,?,?,?,?,?,'PENDING')")) {
            ps.setString(1, key); ps.setString(2, type); ps.setString(3, before);
            ps.setString(4, after); ps.setString(5, reason);
            ps.setInt(6, op.getId()); ps.setString(7, op.getRealName());
            ps.executeUpdate();
        }
        PrivacyAuditChain.append(null, null, op.getRealName(), role, ip, null,
                "POLICY_CHANGE_REQUEST", "POLICY", key, before, after + "（原因：" + reason + "）",
                "PENDING", 1, null);
        LogUtil.record(req, op, "隐私策略变更申请", key + " " + type + "：" + before + " → " + after + "，原因：" + reason);
        ok(resp, "变更申请已提交，待审批后生效", null);
    }

    /** 策略变更审批：批准后写入清单，拒绝则留痕不生效 */
    private void changeApprove(HttpServletRequest req, HttpServletResponse resp, User op, String role, String ip)
            throws Exception {
        int id = intParam(req, "id", 0);
        String decision = param(req, "decision", "APPROVED");
        String comment = param(req, "approveComment", "");
        List<Map<String, Object>> rows = queryMaps("SELECT * FROM exam_policy_change WHERE id=? AND status='PENDING'", id);
        if (rows.isEmpty()) { fail(resp, "待审批申请不存在或已处理", 404); return; }
        Map<String, Object> r = rows.get(0);
        String key = String.valueOf(r.get("data_key"));
        String type = String.valueOf(r.get("change_type"));
        String after = String.valueOf(r.get("after_summary"));
        String before = String.valueOf(r.get("before_summary") == null ? "" : r.get("before_summary"));
        if ("APPROVED".equals(decision)) applyChange(key, type, after, op.getRealName());
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE exam_policy_change SET status=?,approver_id=?,approver_name=?,approve_comment=?,approve_time=NOW() WHERE id=?")) {
            ps.setString(1, decision); ps.setInt(2, op.getId()); ps.setString(3, op.getRealName());
            ps.setString(4, comment); ps.setInt(5, id); ps.executeUpdate();
        }
        PrivacyAuditChain.append(null, null, op.getRealName(), role, ip, null,
                "POLICY_CHANGE_" + decision, "POLICY", key, before, after + "（审批意见：" + comment + "）",
                decision, 0, "POLICY_CHANGE:" + id);
        LogUtil.record(req, op, "隐私策略变更审批", key + " " + decision + "：" + comment);
        ok(resp, "审批完成：" + decision, null);
    }

    private String beforeValue(Map<String, Object> cur, String type) {
        switch (type) {
            case "RETENTION": return nz(cur.get("retention_base_days")) + " 天";
            case "STATUS": return nz(cur.get("status"));
            case "SCOPE": return nz(cur.get("collect_fields"));
            case "ENABLE": return "policy_enabled=" + nz(cur.get("policy_enabled")) + " / " + nz(cur.get("enable_condition"));
            case "MASKING": return nz(cur.get("masking_rule"));
            case "CONSENT": return nz(cur.get("consent_version")) + "：" + nz(cur.get("consent_text"));
            default: return nz(cur.get("purpose"));
        }
    }

    private void applyChange(String key, String type, String after, String operator) throws Exception {
        String sql;
        Object val = after;
        switch (type) {
            case "RETENTION":
                sql = "UPDATE exam_data_inventory SET retention_base_days=?,change_reason=?,updated_by=? WHERE data_key=?";
                val = Math.max(0, Math.min(3650, parseInt(after, 0)));
                break;
            case "STATUS":
                sql = "UPDATE exam_data_inventory SET status=?,change_reason=?,updated_by=? WHERE data_key=?";
                break;
            case "SCOPE":
                sql = "UPDATE exam_data_inventory SET collect_fields=?,change_reason=?,updated_by=? WHERE data_key=?";
                break;
            case "ENABLE":
                sql = "UPDATE exam_data_inventory SET policy_enabled=?,change_reason=?,updated_by=? WHERE data_key=?";
                val = "1".equals(after) || "启用".equals(after) ? 1 : 0;
                break;
            case "MASKING":
                sql = "UPDATE exam_data_inventory SET masking_rule=?,change_reason=?,updated_by=? WHERE data_key=?";
                break;
            case "CONSENT":
                sql = "UPDATE exam_data_inventory SET consent_text=?,change_reason=?,updated_by=? WHERE data_key=?";
                break;
            default:
                sql = "UPDATE exam_data_inventory SET purpose=?,change_reason=?,updated_by=? WHERE data_key=?";
        }
        try (Connection conn = DBUtil.getConn(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, val);
            ps.setString(2, "经审批变更：" + type + " → " + after);
            ps.setString(3, operator);
            ps.setString(4, key);
            ps.executeUpdate();
        }
    }

    /** 教师/管理员提交证据访问申请 */
    private void evidenceApply(HttpServletRequest req, HttpServletResponse resp, User op, String role, String ip)
            throws Exception {
        int examId = intParam(req, "examId", 0);
        int studentId = intParam(req, "studentId", 0);
        String evidenceType = param(req, "evidenceType", "SCREEN_CAPTURE");
        String evidenceRefId = param(req, "evidenceRefId", "");
        String reason = param(req, "reason", "");
        if (examId <= 0 || studentId <= 0 || reason.length() < 4) {
            fail(resp, "请填写考试、考生与不少于4个字的申请理由", 400); return;
        }
        int id;
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO exam_evidence_request (exam_id,student_id,evidence_type,evidence_ref_id,"
                     + "applicant_id,applicant_name,reason,valid_minutes,watermark,allow_download,status) "
                     + "VALUES (?,?,?,?,?,?,?,?,1,0,'PENDING')", PreparedStatement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, examId); ps.setInt(2, studentId); ps.setString(3, evidenceType);
            ps.setString(4, evidenceRefId); ps.setInt(5, op.getId()); ps.setString(6, op.getRealName());
            ps.setString(7, reason); ps.setInt(8, Math.max(5, Math.min(120, intParam(req, "validMinutes", 30))));
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) { rs.next(); id = rs.getInt(1); }
        }
        PrivacyAuditChain.append(examId, studentId, op.getRealName(), role, ip, null,
                "EVIDENCE_REQUEST", "EVIDENCE", "REQ:" + id, null, reason + "（" + evidenceType + "）",
                "PENDING", 1, evidenceRefId);
        ok(resp, "证据访问申请已提交，等待审批", id);
    }

    /** 管理员审批证据访问 */
    private void evidenceApprove(HttpServletRequest req, HttpServletResponse resp, User op, String role, String ip)
            throws Exception {
        int id = intParam(req, "id", 0);
        String decision = param(req, "decision", "APPROVED");
        String comment = param(req, "approveComment", "");
        int validMinutes = Math.max(5, Math.min(120, intParam(req, "validMinutes", 30)));
        int allowDownload = "1".equals(param(req, "allowDownload", "0")) ? 1 : 0;
        List<Map<String, Object>> rows = queryMaps("SELECT * FROM exam_evidence_request WHERE id=? AND status='PENDING'", id);
        if (rows.isEmpty()) { fail(resp, "待审批申请不存在或已处理", 404); return; }
        Map<String, Object> r = rows.get(0);
        int examId = Integer.parseInt(String.valueOf(r.get("exam_id")));
        int studentId = Integer.parseInt(String.valueOf(r.get("student_id")));
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE exam_evidence_request SET status=?,approver_id=?,approver_name=?,approve_comment=?,"
                     + "valid_minutes=?,allow_download=?,approve_time=NOW() WHERE id=?")) {
            ps.setString(1, decision); ps.setInt(2, op.getId()); ps.setString(3, op.getRealName());
            ps.setString(4, comment); ps.setInt(5, validMinutes); ps.setInt(6, allowDownload);
            ps.setInt(7, id); ps.executeUpdate();
        }
        PrivacyAuditChain.append(examId, studentId, op.getRealName(), role, ip, null,
                "EVIDENCE_" + decision, "EVIDENCE", "REQ:" + id, "PENDING",
                decision + "，限时" + validMinutes + "分钟、水印" + (allowDownload == 1 ? "、允许下载" : "、禁止下载")
                        + "（" + comment + "）",
                decision, 1, nz(r.get("evidence_ref_id")));
        ok(resp, "证据访问审批完成：" + decision, null);
    }

    /** 限时访问 + 水印 + 留痕；仅返回证据引用与查看规则，不直接播放原始画面 */
    private void evidenceAccess(HttpServletRequest req, HttpServletResponse resp, User op, String role, String ip)
            throws Exception {
        int id = intParam(req, "id", 0);
        int duration = Math.max(1, Math.min(3600, intParam(req, "durationSec", 1)));
        List<Map<String, Object>> rows = queryMaps("SELECT * FROM exam_evidence_request WHERE id=?", id);
        if (rows.isEmpty()) { fail(resp, "申请不存在", 404); return; }
        Map<String, Object> r = rows.get(0);
        if (!"APPROVED".equals(r.get("status"))) { fail(resp, "未获审批，禁止访问证据", 403); return; }
        long approveMillis = toMillis(r.get("approve_time"));
        int validMinutes = Integer.parseInt(String.valueOf(r.get("valid_minutes")));
        if (approveMillis > 0 && System.currentTimeMillis() - approveMillis > validMinutes * 60000L) {
            update("UPDATE exam_evidence_request SET status='EXPIRED' WHERE id=?", id);
            fail(resp, "限时访问已过期，请重新申请", 423); return;
        }
        update("UPDATE exam_evidence_request SET access_time=COALESCE(access_time,NOW()),"
                + "view_duration_sec=view_duration_sec+? WHERE id=?", duration, id);
        int examId = Integer.parseInt(String.valueOf(r.get("exam_id")));
        int studentId = Integer.parseInt(String.valueOf(r.get("student_id")));
        PrivacyAuditChain.append(examId, studentId, op.getRealName(), role, ip, null,
                "EVIDENCE_ACCESS", "EVIDENCE", "REQ:" + id, null,
                "限时访问 " + duration + " 秒，水印=" + r.get("watermark") + "，下载=" + (Integer.parseInt(String.valueOf(r.get("allow_download"))) == 1 ? "允许" : "禁止"),
                "SUCCESS", 2, nz(r.get("evidence_ref_id")));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("evidenceRefId", nz(r.get("evidence_ref_id")));
        out.put("evidenceType", r.get("evidence_type"));
        out.put("watermark", "操作人 " + op.getRealName() + " · 申请#" + id + " · 服务端时间 " + new Timestamp(System.currentTimeMillis()));
        out.put("remainingMinutes", approveMillis == 0 ? validMinutes
                : Math.max(0, validMinutes - (int) ((System.currentTimeMillis() - approveMillis) / 60000)));
        out.put("allowDownload", Integer.parseInt(String.valueOf(r.get("allow_download"))) == 1);
        ok(resp, "已记录本次证据访问（带水印、限时）", out);
    }

    private void evidenceDownload(HttpServletRequest req, HttpServletResponse resp, User op, String role, String ip)
            throws Exception {
        int id = intParam(req, "id", 0);
        List<Map<String, Object>> rows = queryMaps("SELECT * FROM exam_evidence_request WHERE id=?", id);
        if (rows.isEmpty()) { fail(resp, "申请不存在", 404); return; }
        Map<String, Object> r = rows.get(0);
        if (!"APPROVED".equals(r.get("status"))
                || Integer.parseInt(String.valueOf(r.get("allow_download"))) != 1) {
            PrivacyAuditChain.append(intParam(req, "examId", 0), intParam(req, "studentId", 0),
                    op.getRealName(), role, ip, null, "EVIDENCE_DOWNLOAD_DENIED", "EVIDENCE", "REQ:" + id,
                    null, "审批未通过或未授权下载", "DENIED", 3, nz(r.get("evidence_ref_id")));
            fail(resp, "默认禁止下载证据；仅审批明确允许时可导出", 403); return;
        }
        update("UPDATE exam_evidence_request SET download_count=download_count+1 WHERE id=?", id);
        PrivacyAuditChain.append(Integer.parseInt(String.valueOf(r.get("exam_id"))),
                Integer.parseInt(String.valueOf(r.get("student_id"))),
                op.getRealName(), role, ip, null, "EVIDENCE_DOWNLOAD", "EVIDENCE", "REQ:" + id,
                null, "导出证据引用（带水印留痕）", "SUCCESS", 3, nz(r.get("evidence_ref_id")));
        ok(resp, "导出行为已留痕", "EVIDENCE-REF:" + nz(r.get("evidence_ref_id")));
    }

    /** 考生考前告知确认 / 撤回同意 */
    private void studentConsent(HttpServletRequest req, HttpServletResponse resp, User op, String role, String ip,
                                boolean confirm) throws Exception {
        int examId = intParam(req, "examId", 0);
        String version = param(req, "consentVersion", "CONSENT-v3.3");
        String reason = param(req, "reason", "");
        if (examId <= 0) { fail(resp, "缺少考试编号", 400); return; }
        List<Map<String, Object>> rows = queryMaps("SELECT * FROM exam_consent_record WHERE exam_id=? AND student_id=? AND consent_version=?",
                examId, op.getId(), version);
        String alternative = "人工证件核验 / 人工巡考 + 考试轨迹核验（非必要采集可随时撤回，考试必需项撤回后无法入场或作答）";
        String before = rows.isEmpty() ? "未确认" : ("checked=" + rows.get(0).get("checked")
                + "，撤回=" + (rows.get(0).get("withdraw_time") == null ? "否" : "是"));
        if (rows.isEmpty()) {
            String hash = PrivacyAuditChain.sha256(examId + "|" + op.getId() + "|" + version + "|" + (confirm ? 1 : 0));
            update("INSERT INTO exam_consent_record (exam_id,student_id,consent_version,checked,confirm_time,"
                    + "withdraw_time,withdraw_reason,alternative_channel,ip_masked,device_fp_masked,hash_value) "
                    + "VALUES (?,?,?,?,?,?,?,?,?,?,?)", examId, op.getId(), version, confirm ? 1 : 0,
                    confirm ? new Timestamp(System.currentTimeMillis()) : null,
                    confirm ? null : new Timestamp(System.currentTimeMillis()), reason, alternative,
                    PrivacyAuditChain.maskIp(ip), "-", hash);
        } else if (confirm) {
            update("UPDATE exam_consent_record SET checked=1,confirm_time=NOW(),withdraw_time=NULL,withdraw_reason=NULL WHERE id=?",
                    rows.get(0).get("id"));
        } else {
            update("UPDATE exam_consent_record SET withdraw_time=NOW(),withdraw_reason=?,alternative_channel=? WHERE id=?",
                    reason, alternative, rows.get(0).get("id"));
        }
        String after = confirm ? "已勾选确认（版本 " + version + "，确认时间服务端记录）"
                : "已撤回同意（版本 " + version + "；替代通道：" + alternative + "）";
        PrivacyAuditChain.append(examId, op.getId(), op.getRealName(), role, ip, null,
                confirm ? "CONSENT_CONFIRM" : "CONSENT_WITHDRAW", "CONSENT", "EXAM:" + examId,
                before, after, "SUCCESS", confirm ? 0 : 1, null);
        ok(resp, confirm ? "考前告知已确认并留痕" : "撤回已记录，已说明影响与替代核验方式", null);
    }

    /** 考生提交异常标记申诉 */
    private void studentAppeal(HttpServletRequest req, HttpServletResponse resp, User op, String role, String ip)
            throws Exception {
        int examId = intParam(req, "examId", 0);
        String markType = param(req, "markType", "");
        String markTime = param(req, "markTime", "");
        String markDesc = param(req, "markDesc", "");
        String reason = param(req, "appealReason", "");
        if (examId <= 0 || reason.length() < 5) {
            fail(resp, "请填写考试与不少于5个字的申诉理由", 400); return;
        }
        int id;
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO exam_appeal (exam_id,student_id,mark_type,mark_time,mark_desc,appeal_reason,status) "
                     + "VALUES (?,?,?,?,?,?,'PENDING')", PreparedStatement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, examId); ps.setInt(2, op.getId()); ps.setString(3, markType);
            ps.setString(4, markTime.isEmpty() ? null : markTime);
            ps.setString(5, markDesc); ps.setString(6, reason);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) { rs.next(); id = rs.getInt(1); }
        }
        PrivacyAuditChain.append(examId, op.getId(), op.getRealName(), role, ip, null,
                "APPEAL_SUBMIT", "APPEAL", "APPEAL:" + id, markType + " / " + markDesc,
                reason, "PENDING", 1, "APPEAL:" + id);
        ok(resp, "申诉已提交，将由复核教师人工处理", id);
    }

    /** 人工复核申诉：规则只标记，不定罪 */
    private void appealResolve(HttpServletRequest req, HttpServletResponse resp, User op, String role, String ip)
            throws Exception {
        int id = intParam(req, "id", 0);
        String decision = param(req, "decision", "ACCEPTED");
        String result = param(req, "reviewResult", "");
        if (result.length() < 4) { fail(resp, "请填写不少于4个字的人工复核意见", 400); return; }
        List<Map<String, Object>> rows = queryMaps("SELECT * FROM exam_appeal WHERE id=? AND status IN ('PENDING','REVIEWING')", id);
        if (rows.isEmpty()) { fail(resp, "申诉不存在或已处理", 404); return; }
        Map<String, Object> r = rows.get(0);
        update("UPDATE exam_appeal SET status=?,reviewer_id=?,reviewer_name=?,review_result=?,handle_time=NOW() WHERE id=?",
                decision, op.getId(), op.getRealName(), result, id);
        int examId = Integer.parseInt(String.valueOf(r.get("exam_id")));
        int studentId = Integer.parseInt(String.valueOf(r.get("student_id")));
        PrivacyAuditChain.append(examId, studentId, op.getRealName(), role, ip, null,
                "APPEAL_REVIEW", "APPEAL", "APPEAL:" + id, nz(r.get("mark_type")),
                decision + "：" + result, "SUCCESS", 0, "APPEAL:" + id);
        if ("ACCEPTED".equals(decision)) {
            // 撤销预警对应的争议冻结，重新计算到期时间
            String key = "TEACHER_CAPTURE";
            update("UPDATE exam_retention_task SET status='PENDING',freeze_reason=NULL,"
                    + "plan_date=DATE_ADD(CURDATE(), INTERVAL (SELECT retention_base_days FROM exam_data_inventory WHERE data_key=? ) DAY),"
                    + "cleanup_note='申诉已撤销预警，解冻并重新计时' WHERE exam_id=? AND status='FROZEN' AND data_key=?",
                    key, examId, key);
        }
        ok(resp, "人工复核意见已归档", null);
    }

    /** 争议冻结与解冻（到期清理的例外规则） */
    private void retentionFreeze(HttpServletRequest req, HttpServletResponse resp, User op, String role, String ip,
                                 boolean freeze) throws Exception {
        int id = intParam(req, "id", 0);
        String reason = param(req, "reason", "");
        if (freeze && reason.length() < 4) { fail(resp, "请填写争议或调查冻结原因", 400); return; }
        List<Map<String, Object>> rows = queryMaps("SELECT * FROM exam_retention_task WHERE id=?", id);
        if (rows.isEmpty()) { fail(resp, "清理任务不存在", 404); return; }
        Map<String, Object> r = rows.get(0);
        String before = nz(r.get("status"));
        if (freeze) {
            update("UPDATE exam_retention_task SET status='FROZEN',freeze_reason=? WHERE id=?", reason, id);
        } else {
            int base = Integer.parseInt(String.valueOf(queryMaps(
                    "SELECT retention_base_days FROM exam_data_inventory WHERE data_key=?",
                    r.get("data_key")).get(0).get("retention_base_days")));
            update("UPDATE exam_retention_task SET status='PENDING',freeze_reason=NULL,"
                    + "plan_date=DATE_ADD(CURDATE(), INTERVAL ? DAY),cleanup_note='争议结束，重新计时' WHERE id=?",
                    base, id);
        }
        PrivacyAuditChain.append(r.get("exam_id") == null ? null : Integer.parseInt(String.valueOf(r.get("exam_id"))),
                null, op.getRealName(), role, ip, null,
                freeze ? "RETENTION_FREEZE" : "RETENTION_UNFREEZE", "RETENTION", "TASK:" + id,
                before, freeze ? "FROZEN：" + reason : "PENDING：争议结束并重新计时",
                "SUCCESS", freeze ? 2 : 0, null);
        ok(resp, freeze ? "已按争议规则冻结清理" : "已解冻并重新计时", null);
    }

    /** 到期清理：检查冻结与到期日，执行真实过期抓拍清理并留痕 */
    private void retentionExecute(HttpServletRequest req, HttpServletResponse resp, User op, String role, String ip)
            throws Exception {
        int id = intParam(req, "id", 0);
        List<Map<String, Object>> rows = queryMaps("SELECT * FROM exam_retention_task WHERE id=?", id);
        if (rows.isEmpty()) { fail(resp, "清理任务不存在", 404); return; }
        Map<String, Object> r = rows.get(0);
        if ("FROZEN".equals(r.get("status"))) {
            fail(resp, "存在申诉或调查，依法冻结中，禁止清理", 423); return;
        }
        if ("CLEARED".equals(r.get("status")) || "ANONYMIZED".equals(r.get("status"))) {
            fail(resp, "该任务已执行清理，无需重复操作", 400); return;
        }
        String planDate = r.get("plan_date") == null ? null : String.valueOf(r.get("plan_date")).substring(0, 10);
        String today = new java.sql.Date(System.currentTimeMillis()).toString();
        if (planDate != null && planDate.compareTo(today) > 0) {
            fail(resp, "未到基础保存期限，不可提前清理", 423); return;
        }
        String key = String.valueOf(r.get("data_key"));
        int examId = r.get("exam_id") == null ? 0 : Integer.parseInt(String.valueOf(r.get("exam_id")));
        int base = Integer.parseInt(String.valueOf(queryMaps(
                "SELECT retention_base_days FROM exam_data_inventory WHERE data_key=?", key)
                .get(0).get("retention_base_days")));
        int deleted = 0;
        if ("TEACHER_CAPTURE".equals(key) || "CAMERA_FALLBACK".equals(key)) {
            String sql = examId > 0
                    ? "DELETE FROM exam_monitor_capture WHERE exam_id=? AND created_at < DATE_SUB(NOW(), INTERVAL ? DAY)"
                    : "DELETE FROM exam_monitor_capture WHERE created_at < DATE_SUB(NOW(), INTERVAL ? DAY)";
            if (examId > 0) deleted = update(sql, examId, base);
            else deleted = update(sql, base);
        }
        String note = "到期自动删除/匿名化；本次清理过期抓拍 " + deleted + " 条，清理动作写入只追加审计链";
        update("UPDATE exam_retention_task SET status='CLEARED',cleanup_note=?,executed_by=?,executed_time=NOW() WHERE id=?",
                note, op.getRealName(), id);
        PrivacyAuditChain.append(examId > 0 ? examId : null, null, op.getRealName(), role, ip, null,
                "RETENTION_CLEANUP", "RETENTION", "TASK:" + id, nz(r.get("status")),
                note, "SUCCESS", 0, null);
        ok(resp, "到期清理已完成并留痕", note);
    }

    // ---------- 只读查询封装（展示层统一脱敏） ----------

    private List<Map<String, Object>> chainRows(int limit) {
        return queryMaps("SELECT * FROM privacy_audit_chain ORDER BY id DESC LIMIT " + Math.max(1, Math.min(300, limit)));
    }

    private List<Map<String, Object>> evidenceAccessLogs() {
        return queryMaps("SELECT id,server_time,exam_id,student_id_masked,operator,role,ip_masked,"
                + "action_type,object_id,after_summary,result,risk_level,evidence_ref_id,hash_value "
                + "FROM privacy_audit_chain WHERE action_type LIKE 'EVIDENCE%' OR action_type LIKE 'POLICY%' "
                + "OR action_type LIKE 'RETENTION%' OR action_type='ARCHIVE' OR action_type='SYSTEM_UPGRADE' "
                + "ORDER BY id DESC LIMIT 60");
    }

    private List<Map<String, Object>> consentRows() {
        List<Map<String, Object>> rows = queryMaps(
                "SELECT r.*,e.exam_name,u.real_name,u.username FROM exam_consent_record r "
                + "LEFT JOIN exam e ON r.exam_id=e.id LEFT JOIN user u ON r.student_id=u.id "
                + "ORDER BY r.id DESC LIMIT 60");
        for (Map<String, Object> r : rows) {
            r.put("student_id_masked", PrivacyAuditChain.maskStudentId(r.get("student_id")));
            r.put("real_name_masked", PrivacyAuditChain.maskName(nz(r.get("real_name"))));
            r.put("ip_masked", PrivacyAuditChain.maskIp(nz(r.get("ip_masked"))));
            r.remove("real_name");
            r.remove("username");
        }
        return rows;
    }

    private List<Map<String, Object>> evidenceRows() {
        List<Map<String, Object>> rows = queryMaps(
                "SELECT r.*,e.exam_name,u.real_name,u.username FROM exam_evidence_request r "
                + "LEFT JOIN exam e ON r.exam_id=e.id LEFT JOIN user u ON r.student_id=u.id "
                + "ORDER BY r.id DESC LIMIT 60");
        for (Map<String, Object> r : rows) {
            r.put("student_id_masked", PrivacyAuditChain.maskStudentId(r.get("student_id")));
            r.put("real_name_masked", PrivacyAuditChain.maskName(nz(r.get("real_name"))));
            r.remove("real_name");
            r.remove("username");
        }
        return rows;
    }

    private List<Map<String, Object>> appealRows() {
        List<Map<String, Object>> rows = queryMaps(
                "SELECT a.*,e.exam_name,u.real_name,u.username FROM exam_appeal a "
                + "LEFT JOIN exam e ON a.exam_id=e.id LEFT JOIN user u ON a.student_id=u.id "
                + "ORDER BY a.id DESC LIMIT 60");
        for (Map<String, Object> r : rows) {
            r.put("student_id_masked", PrivacyAuditChain.maskStudentId(r.get("student_id")));
            r.put("real_name_masked", PrivacyAuditChain.maskName(nz(r.get("real_name"))));
            r.remove("real_name");
            r.remove("username");
        }
        return rows;
    }

    private List<Map<String, Object>> studentMarks(int examId, int studentId) {
        return queryMaps("SELECT id AS mark_id,'疑似切屏/异常事件' AS mark_type,create_time AS mark_time,"
                + "detail AS mark_desc,risk_level,action FROM exam_audit_event "
                + "WHERE exam_id=? AND student_id=? AND risk_level>=2 ORDER BY id DESC LIMIT 30",
                examId, studentId);
    }

    private long count(String sql, Object... args) {
        List<Map<String, Object>> rows = queryMaps(sql, args);
        return rows.isEmpty() ? 0 : Long.parseLong(String.valueOf(rows.get(0).values().iterator().next()));
    }

    private int update(String sql, Object... args) throws Exception {
        try (Connection conn = DBUtil.getConn(); PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            return ps.executeUpdate();
        }
    }

    private int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private int intOf(Object v) {
        return parseInt(nz(v), 0);
    }

    private long toMillis(Object v) {
        if (v == null) return 0L;
        if (v instanceof Timestamp) return ((Timestamp) v).getTime();
        if (v instanceof java.time.LocalDateTime) {
            return ((java.time.LocalDateTime) v).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
        }
        try {
            return java.time.LocalDateTime.parse(String.valueOf(v).replace(' ', 'T'))
                    .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
        } catch (Exception e) { return 0L; }
    }

    private String nz(Object v) { return v == null ? "" : String.valueOf(v); }

    private List<Map<String, Object>> queryMaps(String sql, Object... args) {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBUtil.getConn(); PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ResultSet rs = ps.executeQuery();
            java.sql.ResultSetMetaData md = rs.getMetaData();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int c = 1; c <= md.getColumnCount(); c++) row.put(md.getColumnLabel(c), rs.getObject(c));
                list.add(row);
            }
        } catch (Exception e) { e.printStackTrace(); }
        return list;
    }
}
