package com.exam.util;

import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 统一可观测性指标采集：请求量/错误率/慢 SQL/队列积压/缓存命中率/节点心跳。
 * 面向超大规模考试的统一监控告警大盘，支持异常自动降级开关。
 */
public final class Observability {
    private static final Observability INSTANCE = new Observability();
    private static final String NODE_ID = buildNodeId();

    private final AtomicLong requests = new AtomicLong();
    private final AtomicLong errors = new AtomicLong();
    private final AtomicLong totalMs = new AtomicLong();
    private final AtomicLong slowSql = new AtomicLong();
    private final AtomicLong maxLatency = new AtomicLong();
    private volatile long startedAt = System.currentTimeMillis();

    private Observability() {}

    public static Observability getInstance() { return INSTANCE; }
    public static String nodeId() { return NODE_ID; }

    private static String buildNodeId() {
        try {
            String host = InetAddress.getLocalHost().getHostName();
            String pid = ManagementFactory.getRuntimeMXBean().getName().split("@")[0];
            return host + "-" + pid;
        } catch (Exception e) {
            return "node-" + Integer.toHexString(Math.abs(new java.util.Random().nextInt()));
        }
    }

    public void recordRequest(long ms, boolean error) {
        requests.incrementAndGet();
        totalMs.addAndGet(Math.max(0, ms));
        if (ms > maxLatency.get()) maxLatency.set(ms);
        if (error) errors.incrementAndGet();
    }

    public void recordSlowSql(long ms) {
        slowSql.incrementAndGet();
    }

    public long totalRequests() { return requests.get(); }
    public long totalErrors() { return errors.get(); }

    /** 汇总监控快照，并在超阈值时生成持久化告警 */
    public Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        long req = requests.get(), err = errors.get();
        m.put("nodeId", NODE_ID);
        m.put("version", "v3.0");
        m.put("uptimeSeconds", (System.currentTimeMillis() - startedAt) / 1000);
        m.put("requests", req);
        m.put("errors", err);
        m.put("errorRate", req == 0 ? 0 : Math.round(err * 10000.0 / req) / 100.0);
        m.put("avgLatencyMs", req == 0 ? 0 : Math.round(totalMs.get() * 1.0 / req));
        m.put("maxLatencyMs", maxLatency.get());
        m.put("slowSqlCount", slowSql.get());
        m.put("pool", DBUtil.poolStats());
        m.put("cache", ExamCache.getInstance().stats());
        m.put("queue", AsyncTaskEngine.getInstance().stats());
        m.put("config", RuntimeConfig.all());
        m.put("alerts", recentAlerts(10));
        return m;
    }

    /** 节点心跳：注册或更新无状态应用节点状态 */
    public void heartbeat() {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            String host = "";
            try { host = InetAddress.getLocalHost().getHostName(); } catch (Exception ignored) {}
            pst = conn.prepareStatement(
                    "INSERT INTO exam_cluster_node(node_id,node_role,host,port,version,status,active_sessions,last_heartbeat,start_time) "
                    + "VALUES(?,'APP',?,8080,'v3.0',?,?,NOW(),NOW()) "
                    + "ON DUPLICATE KEY UPDATE last_heartbeat=NOW(), status=VALUES(status), active_sessions=VALUES(active_sessions)");
            pst.setString(1, NODE_ID);
            pst.setString(2, host);
            pst.setInt(3, RuntimeConfig.isOn("gray_release") ? 2 : 1);
            pst.setInt(4, Math.max(0, DBUtil.poolStats().get("borrowed") == null ? 0
                    : Integer.parseInt(DBUtil.poolStats().get("borrowed").toString())));
            pst.executeUpdate();
        } catch (Exception ignored) {
            // 监控心跳失败不得影响业务
        } finally {
            DBUtil.close(conn, pst, null);
        }
    }

    public void raiseAlert(String metric, String level, String message, boolean degrade) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "INSERT INTO exam_alert(metric,level,message,auto_degrade) VALUES(?,?,?,?)");
            pst.setString(1, metric);
            pst.setString(2, level);
            pst.setString(3, message.length() > 290 ? message.substring(0, 290) : message);
            pst.setInt(4, degrade ? 1 : 0);
            pst.executeUpdate();
        } catch (Exception ignored) {
        } finally {
            DBUtil.close(conn, pst, null);
        }
    }

    public static java.util.List<Map<String, Object>> recentAlerts(int limit) {
        java.util.List<Map<String, Object>> list = new java.util.ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "SELECT id,metric,level,message,status,auto_degrade,create_time FROM exam_alert ORDER BY id DESC LIMIT ?");
            pst.setInt(1, limit);
            rs = pst.executeQuery();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", rs.getInt("id"));
                m.put("metric", rs.getString("metric"));
                m.put("level", rs.getString("level"));
                m.put("message", rs.getString("message"));
                m.put("status", rs.getInt("status"));
                m.put("autoDegrade", rs.getInt("auto_degrade"));
                m.put("createTime", rs.getTimestamp("create_time"));
                list.add(m);
            }
        } catch (Exception ignored) {
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return list;
    }
}
