package com.exam.servlet;

import com.exam.dao.ExamDao;
import com.exam.entity.Exam;
import com.exam.entity.User;
import com.exam.util.DBUtil;
import com.exam.util.LogUtil;
import com.exam.util.PrivacyAuditChain;
import com.exam.util.RuntimeConfig;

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
 * 可视化指挥巡考中心：总部—考区—考点多级考务架构（由管理员自行配置）、
 * 实时在线与异常率、带宽监控、离线应急包下发、
 * 标准化应急处置（延时/备用考场/答卷冻结/解除冻结）。
 *
 * v3.4：移除预置演示组织架构，新增 /api/admin/org 由管理员按真实考务维护组织，
 * 指挥中心与应急处置均按当前已配置组织动态统计与校验。
 */
@WebServlet({"/api/admin/command", "/api/admin/sites", "/api/admin/siteBundle",
        "/api/admin/emergency", "/api/admin/org"})
public class CommandServlet extends BaseServlet {
    private final ExamDao examDao = new ExamDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getServletPath();
        if ("/api/admin/siteBundle".equals(path)) { siteBundle(req, resp); return; }
        if ("/api/admin/sites".equals(path)) { sites(req, resp); return; }
        if ("/api/admin/org".equals(path)) { orgOverview(req, resp); return; }
        command(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        String path = req.getServletPath();
        if ("/api/admin/emergency".equals(path)) { emergency(req, resp); return; }
        if ("/api/admin/sites".equals(path)) { saveSite(req, resp); return; }
        if ("/api/admin/org".equals(path)) { orgAction(req, resp); return; }
        doGet(req, resp);
    }

    // ==================== 管理员自行配置组织架构 ====================

    private void orgOverview(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        List<Map<String, Object>> regions = queryMaps(
                "SELECT r.*, (SELECT COUNT(*) FROM exam_site s WHERE s.region_id=r.id) AS site_count "
                        + "FROM exam_region r ORDER BY r.level, r.id");
        List<Map<String, Object>> sites = queryMaps(
                "SELECT s.*, r.name AS region_name, r.code AS region_code FROM exam_site s "
                        + "LEFT JOIN exam_region r ON s.region_id=r.id ORDER BY s.id");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("regions", regions);
        data.put("sites", sites);
        data.put("tree", buildTree(regions, sites));
        int headquarters = 0, regionCount = 0, enabledSites = 0;
        for (Map<String, Object> r : regions) {
            int level = ((Number) r.get("level")).intValue();
            int status = ((Number) r.get("status")).intValue();
            if (status == 1 && level == 1) headquarters++;
            if (status == 1 && level == 2) regionCount++;
        }
        for (Map<String, Object> s : sites) {
            if (((Number) s.get("status")).intValue() == 1) enabledSites++;
        }
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("headquarters", headquarters);
        counts.put("regions", regionCount);
        counts.put("sites", sites.size());
        counts.put("enabledSites", enabledSites);
        counts.put("totalRegions", regions.size());
        long unassigned = count("SELECT COUNT(*) FROM exam_candidate WHERE site_id IS NULL");
        counts.put("unassignedCandidates", unassigned);
        data.put("counts", counts);
        ok(resp, data);
    }

    /** 按 parent_id 构造总部 → 考区 → 考点树，并列出无上级的孤儿节点 */
    private Map<String, Object> buildTree(List<Map<String, Object>> regions,
                                          List<Map<String, Object>> sites) {
        Map<Integer, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> r : regions) {
            Map<String, Object> node = new LinkedHashMap<>(r);
            node.put("children", new ArrayList<Map<String, Object>>());
            node.put("siteNodes", new ArrayList<Map<String, Object>>());
            byId.put(((Number) r.get("id")).intValue(), node);
        }
        List<Map<String, Object>> roots = new ArrayList<>();
        List<Map<String, Object>> orphans = new ArrayList<>();
        for (Map<String, Object> r : regions) {
            Object pid = r.get("parent_id");
            int level = ((Number) r.get("level")).intValue();
            Map<String, Object> node = byId.get(((Number) r.get("id")).intValue());
            if (level == 1) {
                roots.add(node);
            } else if (pid != null && byId.containsKey(((Number) pid).intValue())) {
                Map<String, Object> parent = byId.get(((Number) pid).intValue());
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> children = (List<Map<String, Object>>) parent.get("children");
                children.add(node);
            } else {
                orphans.add(node);
            }
        }
        for (Map<String, Object> s : sites) {
            Object rid = s.get("region_id");
            if (rid != null && byId.containsKey(((Number) rid).intValue())) {
                Map<String, Object> parent = byId.get(((Number) rid).intValue());
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> list = (List<Map<String, Object>>) parent.get("siteNodes");
                list.add(s);
            } else {
                orphans.add(s);
            }
        }
        Map<String, Object> tree = new LinkedHashMap<>();
        tree.put("roots", roots);
        tree.put("orphans", orphans);
        return tree;
    }

    private void orgAction(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User op = currentUser(req);
        String ip = LogUtil.clientIp(req);
        String action = param(req, "action", "");
        try {
            if ("saveRegion".equals(action)) {
                saveRegion(req, resp, op, ip);
            } else if ("deleteRegion".equals(action)) {
                deleteRegion(req, resp, op, ip);
            } else if ("saveSite".equals(action)) {
                saveSite(req, resp, op, ip);
            } else if ("deleteSite".equals(action)) {
                deleteSite(req, resp, op, ip);
            } else {
                fail(resp, "未知组织架构操作：" + action, 400);
            }
        } catch (IllegalArgumentException e) {
            fail(resp, e.getMessage(), 400);
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, "组织架构保存失败：" + e.getMessage(), 500);
        }
    }

    private void saveRegion(HttpServletRequest req, HttpServletResponse resp, User op, String ip)
            throws Exception {
        int id = intParam(req, "id", 0);
        String code = param(req, "code", "");
        String name = param(req, "name", "");
        int level = intParam(req, "level", 2);
        Integer parentId = integerParam(req, "parentId");
        String province = param(req, "province", "");
        String manager = param(req, "manager", "");
        String phone = param(req, "phone", "");
        int status = intParam(req, "status", 1);
        if (code.isEmpty() || name.isEmpty()) throw new IllegalArgumentException("区域编码与名称不能为空");
        if (code.length() > 40 || name.length() > 100) throw new IllegalArgumentException("编码或名称超长");
        if (level != 1 && level != 2) throw new IllegalArgumentException("层级只能是总部(1)或考区(2)");
        if (status != 0 && status != 1) throw new IllegalArgumentException("状态只能是启用(1)或停用(0)");
        if (level == 1) {
            parentId = null;
        } else {
            if (parentId == null || parentId <= 0) throw new IllegalArgumentException("考区必须选择所属总部");
            int hq = count("SELECT COUNT(*) FROM exam_region WHERE id=? AND level=1 AND status=1", parentId);
            if (hq == 0) throw new IllegalArgumentException("所选上级不是已启用的总部");
        }
        int dup = count("SELECT COUNT(*) FROM exam_region WHERE code=? AND id<>?", code, id);
        if (dup > 0) throw new IllegalArgumentException("区域编码已存在：" + code);

        String before = "";
        if (id > 0) {
            List<Map<String, Object>> old = queryMaps(
                    "SELECT code,name,level,parent_id,status FROM exam_region WHERE id=?", id);
            if (old.isEmpty()) throw new IllegalArgumentException("待编辑的总部/考区不存在");
            before = String.valueOf(old.get(0));
            int oldLevel = ((Number) old.get(0).get("level")).intValue();
            if (oldLevel == 1 && level == 2
                    && count("SELECT COUNT(*) FROM exam_region WHERE parent_id=?", id) > 0) {
                throw new IllegalArgumentException("该总部下仍有考区，不能改为考区层级");
            }
            if (oldLevel == 1 && status == 0
                    && count("SELECT COUNT(*) FROM exam_region WHERE parent_id=? AND status=1", id) > 0) {
                throw new IllegalArgumentException("该总部下仍有启用考区，请先停用下属考区");
            }
        }
        int savedId = id;
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(id > 0
                     ? "UPDATE exam_region SET code=?,name=?,parent_id=?,level=?,province=?,manager=?,phone=?,status=? WHERE id=?"
                     : "INSERT INTO exam_region(code,name,parent_id,level,province,manager,phone,status) VALUES(?,?,?,?,?,?,?,?)",
                     java.sql.Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, code);
            ps.setString(2, name);
            ps.setObject(3, parentId);
            ps.setInt(4, level);
            ps.setString(5, province);
            ps.setString(6, manager);
            ps.setString(7, phone);
            ps.setInt(8, status);
            if (id > 0) ps.setInt(9, id);
            ps.executeUpdate();
            if (id == 0) {
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    if (rs.next()) savedId = rs.getInt(1);
                }
            }
        }
        String after = (level == 1 ? "总部" : "考区") + " " + code + " " + name
                + "（上级 " + (parentId == null ? "无" : parentId) + "，状态 " + (status == 1 ? "启用" : "停用") + "）";
        LogUtil.record(req, op, "组织架构配置", (id > 0 ? "修改" : "新增") + after);
        audit(op, ip, "ORG_REGION_SAVE", "EXAM_REGION", String.valueOf(savedId), before, after,
                "SUCCESS", 0, null);
        ok(resp, "已保存" + (level == 1 ? "总部" : "考区") + "：" + name, savedId);
    }

    private void deleteRegion(HttpServletRequest req, HttpServletResponse resp, User op, String ip)
            throws Exception {
        int id = intParam(req, "id", 0);
        if (id <= 0) throw new IllegalArgumentException("缺少区域编号");
        List<Map<String, Object>> old = queryMaps("SELECT code,name,level FROM exam_region WHERE id=?", id);
        if (old.isEmpty()) throw new IllegalArgumentException("区域不存在");
        int childRegions = count("SELECT COUNT(*) FROM exam_region WHERE parent_id=?", id);
        int sites = count("SELECT COUNT(*) FROM exam_site WHERE region_id=?", id);
        if (childRegions > 0 || sites > 0) {
            throw new IllegalArgumentException("该节点下仍有 " + childRegions + " 个下级考区、"
                    + sites + " 个考点，请先移除或迁移下属节点（或改用停用）");
        }
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM exam_region WHERE id=?")) {
            ps.setInt(1, id);
            ps.executeUpdate();
        }
        String summary = String.valueOf(old.get(0));
        LogUtil.record(req, op, "组织架构配置", "删除总部/考区：" + summary);
        audit(op, ip, "ORG_REGION_DELETE", "EXAM_REGION", String.valueOf(id), summary, "已删除",
                "SUCCESS", 0, null);
        ok(resp, "组织节点已删除", null);
    }

    private void saveSite(HttpServletRequest req, HttpServletResponse resp, User op, String ip)
            throws Exception {
        if (com.exam.util.RuntimeConfig.isOn("exam_freeze")) {
            fail(resp, "考试期间已冻结考点结构调整", 423); return;
        }
        int id = intParam(req, "id", 0);
        String code = param(req, "siteCode", "");
        String name = param(req, "siteName", "");
        Integer regionId = integerParam(req, "regionId");
        if (code.isEmpty() || name.isEmpty()) throw new IllegalArgumentException("考点编码与名称不能为空");
        if (regionId == null || regionId <= 0) throw new IllegalArgumentException("考点必须归属一个已配置的考区");
        int validRegion = count("SELECT COUNT(*) FROM exam_region WHERE id=? AND level=2 AND status=1", regionId);
        if (validRegion == 0) throw new IllegalArgumentException("所选上级不是已启用的考区（level=2）");
        int dup = count("SELECT COUNT(*) FROM exam_site WHERE site_code=? AND id<>?", code, id);
        if (dup > 0) throw new IllegalArgumentException("考点编码已存在：" + code);
        int capacity = Math.max(1, intParam(req, "capacity", 500));
        int bandwidth = Math.max(1, intParam(req, "bandwidthMbps", 100));
        int offlineEnabled = intParam(req, "offlineEnabled", 1);
        int status = intParam(req, "status", 1);
        if (status < 0 || status > 2) throw new IllegalArgumentException("考点状态只能是停用(0)/正常(1)/应急(2)");
        String before = "";
        if (id > 0) {
            List<Map<String, Object>> old = queryMaps("SELECT * FROM exam_site WHERE id=?", id);
            if (old.isEmpty()) throw new IllegalArgumentException("待编辑考点不存在");
            before = String.valueOf(old.get(0));
        }
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(id > 0
                     ? "UPDATE exam_site SET region_id=?,site_code=?,site_name=?,province=?,city=?,address=?,"
                     + "capacity=?,bandwidth_mbps=?,offline_enabled=?,status=? WHERE id=?"
                     : "INSERT INTO exam_site(region_id,site_code,site_name,province,city,address,capacity,"
                     + "bandwidth_mbps,offline_enabled,status) VALUES(?,?,?,?,?,?,?,?,?,?)")) {
            ps.setInt(1, regionId);
            ps.setString(2, code);
            ps.setString(3, name);
            ps.setString(4, param(req, "province", ""));
            ps.setString(5, param(req, "city", ""));
            ps.setString(6, param(req, "address", ""));
            ps.setInt(7, capacity);
            ps.setInt(8, bandwidth);
            ps.setInt(9, offlineEnabled);
            ps.setInt(10, status);
            if (id > 0) ps.setInt(11, id);
            ps.executeUpdate();
        }
        String after = "考点 " + code + " " + name + "（考区 " + regionId + "，机位 " + capacity
                + "，带宽 " + bandwidth + "Mbps，状态 " + status + "）";
        LogUtil.record(req, op, "组织架构配置", (id > 0 ? "更新" : "新增") + after);
        audit(op, ip, "ORG_SITE_SAVE", "EXAM_SITE", String.valueOf(id > 0 ? id : code), before, after,
                "SUCCESS", 0, null);
        ok(resp, "考点保存成功", null);
    }

    /** 兼容旧版 /api/admin/sites POST 调用 */
    private void saveSite(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        orgActionWithDefault(req, resp, "saveSite");
    }

    private void orgActionWithDefault(HttpServletRequest req, HttpServletResponse resp, String action)
            throws IOException {
        req.setCharacterEncoding("UTF-8");
        if (req.getParameter("action") == null) req.setAttribute("action", action);
        // 通过包装请求补默认 action，避免重复实现
        orgAction(new DefaultActionRequest(req, action), resp);
    }

    /** 仅用于旧接口缺省 action 时的请求包装 */
    private static class DefaultActionRequest extends javax.servlet.http.HttpServletRequestWrapper {
        private final String action;
        DefaultActionRequest(HttpServletRequest req, String action) {
            super(req);
            this.action = action;
        }
        @Override
        public String getParameter(String name) {
            return "action".equals(name) && super.getParameter(name) == null
                    ? action : super.getParameter(name);
        }
    }

    private void deleteSite(HttpServletRequest req, HttpServletResponse resp, User op, String ip)
            throws Exception {
        int id = intParam(req, "id", 0);
        if (id <= 0) throw new IllegalArgumentException("缺少考点编号");
        List<Map<String, Object>> old = queryMaps("SELECT * FROM exam_site WHERE id=?", id);
        if (old.isEmpty()) throw new IllegalArgumentException("考点不存在");
        int assigned = count("SELECT COUNT(*) FROM exam_candidate WHERE site_id=?", id);
        int emergencies = count("SELECT COUNT(*) FROM exam_emergency_event WHERE site_id=?", id);
        if (assigned > 0) throw new IllegalArgumentException("该考点仍分配 " + assigned + " 名考生，请先迁移或改用停用");
        if (emergencies > 0) throw new IllegalArgumentException("该考点存在 " + emergencies + " 条应急处置记录，为保留追溯请改用停用");
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM exam_site WHERE id=?")) {
            ps.setInt(1, id);
            ps.executeUpdate();
        }
        String summary = String.valueOf(old.get(0));
        LogUtil.record(req, op, "组织架构配置", "删除考点：" + summary);
        audit(op, ip, "ORG_SITE_DELETE", "EXAM_SITE", String.valueOf(id), summary, "已删除",
                "SUCCESS", 0, null);
        ok(resp, "考点已删除", null);
    }

    private void audit(User op, String ip, String actionType, String objectType, String objectId,
                       String before, String after, String result, int risk, String evidenceRefId) {
        try {
            PrivacyAuditChain.append(null, null, op == null ? "admin" : op.getUsername(), "管理员",
                    ip, null, actionType, objectType, objectId, before, after, result, risk, evidenceRefId);
        } catch (Exception ignored) {
            // 审计链异常不阻断主业务，由完整性校验接口显示断链
        }
    }

    // ==================== 指挥巡考中心 ====================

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
            // 粗略带宽估算：每终端 0.3 Mbps（含监考视频通道），非网卡实测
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
        int headquarters = 0, regionCount = 0;
        for (Map<String, Object> r : (List<Map<String, Object>>) data.get("regions")) {
            int level = ((Number) r.get("level")).intValue();
            int status = ((Number) r.get("status")).intValue();
            if (status == 1 && level == 1) headquarters++;
            if (status == 1 && level == 2) regionCount++;
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("headquarters", headquarters);
        summary.put("regionCount", regionCount);
        summary.put("siteCount", sites.size());
        summary.put("totalOnline", sites.stream().mapToInt(s -> ((Number) s.get("online")).intValue()).sum());
        summary.put("totalCandidates", sites.stream().mapToInt(s -> ((Number) s.get("candidates")).intValue()).sum());
        summary.put("totalSubmitted", sites.stream().mapToInt(s -> ((Number) s.get("submitted")).intValue()).sum());
        summary.put("unassignedCandidates", count("SELECT COUNT(*) FROM exam_candidate WHERE site_id IS NULL"));
        summary.put("activeEmergencies", count("SELECT COUNT(*) FROM exam_emergency_event WHERE status=1"));
        data.put("summary", summary);
        ok(resp, data);
    }

    private void sites(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ok(resp, queryMaps("SELECT s.*, r.name AS region_name FROM exam_site s "
                + "LEFT JOIN exam_region r ON s.region_id=r.id ORDER BY s.id"));
    }

    /** 考点断网应急包：仅下发考生名单与不含参考答案的试题，用于本地缓存应急考试 */
    private void siteBundle(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int siteId = intParam(req, "siteId", 0);
        int examId = intParam(req, "examId", 0);
        if (siteId <= 0 || examId <= 0) { fail(resp, "缺少考点或考试编号", 400); return; }
        if (count("SELECT COUNT(*) FROM exam_site WHERE id=?", siteId) == 0) {
            fail(resp, "所选考点尚未配置或已删除，请先在组织架构配置中维护", 404); return;
        }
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
        String ip = LogUtil.clientIp(req);
        int examId = intParam(req, "examId", 0);
        int siteId = intParam(req, "siteId", 0);
        String eventType = param(req, "eventType", "NET_DOWN");
        String action = param(req, "action", "启用备用考场");
        String reason = param(req, "reason", "");
        if (examId <= 0 && siteId <= 0) { fail(resp, "请选择考试或考点", 400); return; }
        String extra = "";
        try {
            if (action.contains("延时") && examId > 0) {
                Exam exam = examDao.findById(examId);
                if (exam == null) throw new IllegalArgumentException("所选考试不存在");
                int minutes = Math.max(1, Math.min(180, intParam(req, "delayMinutes", 15)));
                try (Connection conn = DBUtil.getConn();
                     PreparedStatement ps = conn.prepareStatement(
                             "UPDATE exam SET end_time=DATE_ADD(end_time, INTERVAL ? MINUTE) WHERE id=?")) {
                    ps.setInt(1, minutes); ps.setInt(2, examId); ps.executeUpdate();
                }
                extra = "，考试「" + exam.getExamName() + "」结束时间已真实顺延 " + minutes + " 分钟";
            } else if (action.contains("备用考场") && examId > 0 && siteId > 0) {
                int targetSiteId = intParam(req, "targetSiteId", 0);
                if (targetSiteId <= 0) throw new IllegalArgumentException("请选择已配置的迁移目标考点");
                if (targetSiteId == siteId) throw new IllegalArgumentException("迁移目标考点不能与故障考点相同");
                int validTarget = count("SELECT COUNT(*) FROM exam_site s JOIN exam_region r ON s.region_id=r.id "
                        + "WHERE s.id=? AND s.status=1 AND r.status=1", targetSiteId);
                if (validTarget == 0) throw new IllegalArgumentException("目标考点不存在或已停用");
                Map<String, Object> target = queryMaps("SELECT site_name FROM exam_site WHERE id=?", targetSiteId).get(0);
                List<Map<String, Object>> names = queryMaps("SELECT site_name FROM exam_site WHERE id=?", siteId);
                int n;
                try (Connection conn = DBUtil.getConn();
                     PreparedStatement ps = conn.prepareStatement(
                             "UPDATE exam_candidate SET site_id=? WHERE exam_id=? AND site_id=?")) {
                    ps.setInt(1, targetSiteId); ps.setInt(2, examId); ps.setInt(3, siteId);
                    n = ps.executeUpdate();
                }
                if (n == 0) throw new IllegalArgumentException("源考点在该考试中无考生可迁移");
                extra = "，已真实迁移 " + n + " 名考生从「" + (names.isEmpty() ? siteId : names.get(0).get("site_name"))
                        + "」至备用考点「" + target.get("site_name") + "」";
            } else if (action.contains("解除冻结")) {
                int closed;
                try (Connection conn = DBUtil.getConn();
                     PreparedStatement ps = conn.prepareStatement(
                             "UPDATE exam_emergency_event SET status=0 WHERE status=1 AND action_text LIKE '%答卷冻结%'")) {
                    closed = ps.executeUpdate();
                }
                RuntimeConfig.refresh();
                extra = "，已解除 " + closed + " 条答卷冻结，考生保存/心跳/交卷恢复";
            } else if (action.contains("答卷冻结")) {
                extra = "，答卷冻结已生效，服务端将实时阻断考生保存答案、心跳与交卷（423）";
            } else if (action.contains("离线应急包")) {
                extra = "，请按所选考点点击「离线包」导出不含答案的 JSON 应急包";
            }
            // 仅“答卷冻结”属于待闭环处置（status=1），延时/迁移/离线包导出执行完即关闭（status=0）
            int eventStatus = (action.contains("答卷冻结") && !action.contains("解除冻结")) ? 1 : 0;
            try (Connection conn = DBUtil.getConn();
                 PreparedStatement ps = conn.prepareStatement(
                         "INSERT INTO exam_emergency_event(exam_id,site_id,event_type,action_text,reason,operator_id,status) "
                         + "VALUES(?,?,?,?,?,?,?)")) {
                ps.setObject(1, examId == 0 ? null : examId);
                ps.setObject(2, siteId == 0 ? null : siteId);
                ps.setString(3, eventType);
                ps.setString(4, action);
                ps.setString(5, reason);
                ps.setInt(6, op == null ? 1 : op.getId());
                ps.setInt(7, eventStatus);
                ps.executeUpdate();
            }
            LogUtil.record(req, op, "应急处置", eventType + " / " + action
                    + "，考试" + examId + "考点" + siteId + extra);
            audit(op, ip, "EMERGENCY_ACTION", "EXAM", String.valueOf(examId),
                    null, eventType + "/" + action + extra, "SUCCESS", 0, null);
            ok(resp, "应急调度已执行" + extra, null);
        } catch (IllegalArgumentException e) {
            fail(resp, e.getMessage(), 400);
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, "应急处置失败：" + e.getMessage(), 500);
        }
    }

    private int count(String sql, Object... args) {
        List<Map<String, Object>> list = queryMaps(sql, args);
        return list.isEmpty() ? 0 : ((Number) list.get(0).values().iterator().next()).intValue();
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
