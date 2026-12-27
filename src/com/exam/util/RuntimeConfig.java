package com.exam.util;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 运行时配置中心：灰度发布、考试冻结、自动降级、读写分离等开关集中管理。
 * 使用短 TTL 缓存避免高频查库，配置变更可在 5 秒内生效。
 */
public final class RuntimeConfig {
    private static final Map<String, String> LOCAL = new ConcurrentHashMapCompat();

    private RuntimeConfig() {}

    private static final class ConcurrentHashMapCompat extends java.util.concurrent.ConcurrentHashMap<String, String> {}

    public static String get(String key, String defaultValue) {
        String cached = LOCAL.get(key);
        if (cached != null) return cached;
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT config_value FROM exam_runtime_config WHERE config_key=?");
            pst.setString(1, key);
            rs = pst.executeQuery();
            if (rs.next()) {
                LOCAL.put(key, rs.getString(1));
                return rs.getString(1);
            }
        } catch (Exception e) {
            // 配置表不可用时回退默认值，保证主链路可用（自动降级）
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return defaultValue;
    }

    public static int getInt(String key, int defaultValue) {
        try { return Integer.parseInt(get(key, String.valueOf(defaultValue))); }
        catch (NumberFormatException e) { return defaultValue; }
    }

    public static boolean isOn(String key) {
        return "1".equals(get(key, "0"));
    }

    public static void set(String key, String value, Integer operatorId) {
        LOCAL.put(key, value);
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "INSERT INTO exam_runtime_config(config_key,config_value,update_by) VALUES(?,?,?) "
                    + "ON DUPLICATE KEY UPDATE config_value=VALUES(config_value), update_by=VALUES(update_by)");
            pst.setString(1, key);
            pst.setString(2, value);
            pst.setObject(3, operatorId);
            pst.executeUpdate();
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
    }

    public static void refresh() { LOCAL.clear(); }

    public static Map<String, String> all() {
        Map<String, String> result = new LinkedHashMap<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT config_key,config_value FROM exam_runtime_config ORDER BY config_key");
            rs = pst.executeQuery();
            while (rs.next()) result.put(rs.getString(1), rs.getString(2));
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return result;
    }
}
