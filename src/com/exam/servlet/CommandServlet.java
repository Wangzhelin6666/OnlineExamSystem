package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.entity.Exam;
import com.exam.entity.User;
import com.exam.util.DBUtil;
import com.exam.util.JsonUtil;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 可视化指挥巡考中心：总部—区域—考点多级考务架构、实时在线与异常率、带宽监控、
 * 离线应急包下发、标准化应急处置（延时/备用考场/答卷冻结/解除冻结）。
 */
@WebServlet({"/api/admin/command", "/api/admin/sites", "/api/admin/siteBundle", "/api/admin/emergency"})
public class CommandServlet extends BaseServlet {
    private final ExamDao examDao = new ExamDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getServletPath();
        if ("/api/admin/siteBundle".equals(path)) { siteBundle(req, resp); return; }
        if ("/api/admin/sites".equals(path)) { sites(req, resp); return; }
        command(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        String path = req.getServletPath();
        if ("/api/admin/emergency".equals(path)) { emergency(req, resp); return; }
        if ("/api/admin/sites".equals(path)) { saveSite(req, resp); return; }
        doGet(req, resp);
    }

    private void command(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int examId = intParam(req, "examId", 0);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("regions", queryMaps(
                "SELECT r.*, (SELECT COUNT(*) FROM exam_site s WHERE s.region_id=r.id) AS site_count "
                + "FROM exam_region r ORDER BY r.level, r.id"));
        List<Map<String, Object>> sites = queryMaps(
                "SELECT s.*, r.name AS region_name, r.province AS region_province FROM exam_site s "
                + "LEFT JOIN exam_region r ON s.region_id=r.id ORDER BY s.id");
        int examFilter = examId > 0 ? examId : -1;
        for (Map<String, Object> s : sites) {
            int sid = ((Number) s.get("id")).intValue();
            int online = 0, submitted = 0, anomalies = 0, candidates = 0;
            try (Connection conn = DBUtil.getConn();
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT COUNT(DISTINCT c.student_id) FROM exam_candidate c "
                         + "WHERE c.site_id=? AND (?=-1 OR c.exam_id=?)")) {
                ps.setInt(1, sid); ps.setInt(2, examFilter); ps.setInt(3, examFilter);
                ResultSet rs = ps.executeQuery();
                if (rs.next()) candidates = rs.getInt(1);
            } catch (Exception ignored) {}
            try (Connection conn = DBUtil.getConn();
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT COUNT(*) FROM exam_audit_event a JOIN exam_candidate c "
                         + "ON a.exam_id=c.exam_id AND a.student_id=c.student_id "
                         + "WHERE c.site_id=? AND a.event_type='HEARTBEAT' "
                         + "AND a.create_time > DATE_SUB(NOW(), INTERVAL 2 MINUTE) "
                         + "AND (?=-1 OR a.exam_id=?)")) {
                ps.setInt(1, sid); ps.setInt(2, examFilter); ps.setInt(3, examFilter);
                ResultSet rs = ps.executeQuery();
                if (rs.next()) online = rs.getInt(1);
            } catch (Exception ignored) {}
            try (Connection conn = DBUtil.getConn();
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT COUNT(*) FROM student_exam_score sc JOIN exam_candidate c "
                         + "ON sc.exam_id=c.exam_id AND sc.student_id=c.student_id "
                         + "WHERE c.site_id=? AND sc.submit_status=1 AND (?=-1 OR sc.exam_id=?)")) {
                ps.setInt(1, sid); ps.setInt(2, examFilter); ps.setInt(3, examFilter);
                ResultSet rs = ps.executeQuery();
                if (rs.next()) submitted = rs.getInt(1);
            } catch (Exception ignored) {}
            try (Connection conn = DBUtil.getConn();
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT COUNT(*) FROM exam_audit_event a JOIN exam_candidate c "
                         + "ON a.exam_id=c.exam_id AND a.student_id=c.student_id "
                         + "WHERE c.site_id=? AND a.risk_level>=2 "
                         + "AND (?=-1 OR a.exam_id=?)")) {
                ps.setInt(1, sid); ps.setInt(2, examFilter); ps.setInt(3, examFilter);
                ResultSet rs = ps.executeQuery();
                if (rs.next()) anomalies = rs.getInt(1);
            } catch (Exception ignored) {}
            int capacity = ((Number) s.get("capacity")).intValue();
            int bandwidth = ((Number) s.get("bandwidth_mbps")).intValue();
            s.put("candidates", candidates);
            s.put("online", online);
            s.put("submitted", submitted);
            s.put("anomalies", anomalies);
            s.put("anomalyRate", candidates == 0 ? 0
                    : Math.round(anomalies * 1000.0 / candidates) / 10.0);
            // 粗略带宽估算：每终端 0.3 Mbps（含监考视频通道）
            s.put("usedBandwidthMbps", Math.round(online * 0.3 * 10) / 10.0);
            s.put("bandwidthUsageRate", bandwidth <= 0 ? 0
                    : Math.round(online * 0.3 * 1000.0 / bandwidth) / 10.0);
            s.put("utilization", capacity <= 0 ? 0 : Math.round(candidates * 1000.0 / capacity) / 10.0);
        }
        data.put("sites", sites);
        data.put("exams", examDao.findAll());
        data.put("emergencies", queryMaps(
                "SELECT e.*, u.real_name AS operator_name, s.site_name FROM exam_emergency_event e "
                + "LEFT JOIN user u ON e.operator_id=u.id LEFT JOIN exam_site s ON e.site_id=s.id "
                + "ORDER BY e.id DESC LIMIT 30"));
        data.put("summary", new LinkedHashMap<String, Object>() {{
            put("siteCount", sites.size());
            put("totalOnline", sites.stream().mapToInt(s -> ((Number) s.get("online")).intValue()).sum());
            put("totalCandidates", sites.stream().mapToInt(s -> ((Number) s.get("candidates")).intValue()).sum());
            put("totalSubmitted", sites.stream().mapToInt(s -> ((Number) s.get("submitted")).intValue()).sum());
            put("activeEmergencies", queryMaps("SELECT COUNT(*) c FROM exam_emergency_event WHERE status=1")
                    .get(0).get("c"));
        }});
        ok(resp, data);
    }

    private void sites(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ok(resp, queryMaps("SELECT s.*, r.name AS region_name FROM exam_site s "
                + "LEFT JOIN exam_region r ON s.region_id=r.id ORDER BY s.id"));
    }

    private void saveSite(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User op = currentUser(req);
        if (com.exam.util.RuntimeConfig.isOn("exam_freeze")) {
            fail(resp, "考试期间已冻结考点结构调整", 423); return;
        }
        int id = intParam(req, "id", 0);
        String code = param(req, "siteCode", "");
        String name = param(req, "siteName", "");
        if (code.isEmpty() || name.isEmpty()) { fail(resp, "考点编码与名称不能为空"); return; }
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO exam_site(region_id,site_code,site_name,province,city,address,capacity,bandwidth_mbps,offline_enabled,status) "
                     + "VALUES(?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE "
                     + "region_id=VALUES(region_id),site_name=VALUES(site_name),province=VALUES(province),"
                     + "city=VALUES(city),address=VALUES(address),capacity=VALUES(capacity),"
                     + "bandwidth_mbps=VALUES(bandwidth_mbps),offline_enabled=VALUES(offline_enabled),status=VALUES(status)")) {
            ps.setObject(1, integerParam(req, "regionId"));
            ps.setString(2, code);
            ps.setString(3, name);
            ps.setString(4, param(req, "province", ""));
            ps.setString(5, param(req, "city", ""));
            ps.setString(6, param(req, "address", ""));
            ps.setInt(7, Math.max(1, intParam(req, "capacity", 500)));
            ps.setInt(8, Math.max(1, intParam(req, "bandwidthMbps", 100)));
            ps.setInt(9, intParam(req, "offlineEnabled", 1));
            ps.setInt(10, intParam(req, "status", 1));
            ps.executeUpdate();
            LogUtil.record(req, op, "考点维护", (id > 0 ? "更新" : "新增") + "考点：" + name + "（" + code + "）");
            ok(resp, "考点保存成功", null);
        } catch (Exception e) {
            fail(resp, "保存失败：" + e.getMessage(), 400);
        }
    }

    /** 考点断网应急包：仅下发考生名单与不含参考答案的试题，用于本地缓存应急考试 */
    private void siteBundle(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int siteId = intParam(req, "siteId", 0);
        int examId = intParam(req, "examId", 0);
        if (siteId <= 0 || examId <= 0) { fail(resp, "缺少考点或考试编号", 400); return; }
        Exam exam = examDao.findById(examId);
        if (exam == null) { fail(resp, "考试不存在", 404); return; }
        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("bundleVersion", "v3-offline-1");
        bundle.put("generatedAt", new java.util.Date());
        bundle.put("examId", examId);
        bundle.put("examName", exam.getExamName());
        bundle.put("startTime", exam.getStartTime());
        bundle.put("endTime", exam.getEndTime());
        bundle.put("timeLimit", exam.getPaper() == null ? 30 : exam.getPaper().getTimeLimit());
        bundle.put("siteId", siteId);
        bundle.put("candidates", queryMaps(
                "SELECT c.student_id,u.username,u.real_name,c.batch_no,c.admit_offset_sec,c.verify_status "
                + "FROM exam_candidate c JOIN user u ON c.student_id=u.id "
                + "WHERE c.exam_id=? AND c.site_id=? AND c.eligible=1 ORDER BY c.student_id", examId, siteId));
        bundle.put("questions", queryMaps(
                "SELECT q.id,q.title,q.question_type,q.option_a,q.option_b,q.option_c,q.option_d,"
                + "q.difficulty,q.chapter,pq.sort,pq.score FROM paper_question pq JOIN question q ON pq.question_id=q.id "
                + "WHERE pq.paper_id=? ORDER BY pq.sort", exam.getPaperId()));
        bundle.put("answerPolicy", "离线包不含参考答案；恢复联网后按事件流 seq 增量上报并人工核验");
        LogUtil.record(req, currentUser(req), "导出离线应急包",
                "考试：" + exam.getExamName() + "，考点：" + siteId + "，考生 "
                        + ((List<?>) bundle.get("candidates")).size() + " 人");
        ok(resp, bundle);
    }

    private void emergency(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User op = currentUser(req);
        int examId = intParam(req, "examId", 0);
        int siteId = intParam(req, "siteId", 0);
        String eventType = param(req, "eventType", "NET_DOWN");
        String action = param(req, "action", "启用备用考场");
        String reason = param(req, "reason", "");
        if (examId <= 0 && siteId <= 0) { fail(resp, "请选择考试或考点", 400); return; }
        String extra = "";
        try {
            if (action.contains("延时") && examId > 0) {
                int minutes = Math.max(1, Math.min(180, intParam(req, "delayMinutes", 15)));
                try (Connection conn = DBUtil.getConn();
                     PreparedStatement ps = conn.prepareStatement(
                             "UPDATE exam SET end_time=DATE_ADD(end_time, INTERVAL ? MINUTE) WHERE id=?")) {
                    ps.setInt(1, minutes); ps.setInt(2, examId); ps.executeUpdate();
                }
                extra = "，考试结束时间已顺延 " + minutes + " 分钟";
            } else if (action.contains("备用考场") && examId > 0 && siteId > 0) {
                int targetSiteId = intParam(req, "targetSiteId", 0);
                if (targetSiteId > 0) {
                    try (Connection conn = DBUtil.getConn();
                         PreparedStatement ps = conn.prepareStatement(
                                 "UPDATE exam_candidate SET site_id=? WHERE exam_id=? AND site_id=?")) {
                        ps.setInt(1, targetSiteId); ps.setInt(2, examId); ps.setInt(3, siteId);
                        int n = ps.executeUpdate();
                        extra = "，已迁移 " + n + " 名考生至备用考点 " + targetSiteId;
                    }
                }
            } else if (action.contains("解除冻结")) {
                try (Connection conn = DBUtil.getConn();
                     PreparedStatement ps = conn.prepareStatement(
                             "UPDATE exam_emergency_event SET status=0 WHERE status=1 AND action_text LIKE '%答卷冻结%'")) {
                    ps.executeUpdate();
                }
                extra = "，答卷冻结已解除";
            }
            try (Connection conn = DBUtil.getConn();
                 PreparedStatement ps = conn.prepareStatement(
                         "INSERT INTO exam_emergency_event(exam_id,site_id,event_type,action_text,reason,operator_id) "
                         + "VALUES(?,?,?,?,?,?)")) {
                ps.setObject(1, examId == 0 ? null : examId);
                ps.setObject(2, siteId == 0 ? null : siteId);
                ps.setString(3, eventType);
                ps.setString(4, action);
                ps.setString(5, reason);
                ps.setInt(6, op.getId());
                ps.executeUpdate();
            }
            LogUtil.record(req, op, "应急处置", eventType + " / " + action
                    + "，考试" + examId + "考点" + siteId + extra);
            ok(resp, "应急调度已记录并执行" + extra, null);
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, "应急处置失败：" + e.getMessage(), 500);
        }
    }

    private List<Map<String, Object>> queryMaps(String sql, Object... args) {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBUtil.getConn(); PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ResultSet rs = ps.executeQuery();
            java.sql.ResultSetMetaData md = rs.getMetaData();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int c = 1; c <= md.getColumnCount(); c++) {
                    row.put(md.getColumnLabel(c), rs.getObject(c));
                }
                list.add(row);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return list;
    }
}
