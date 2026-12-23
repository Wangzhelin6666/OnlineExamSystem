package com.exam.util;

import com.exam.entity.User;

import javax.servlet.http.HttpServletRequest;
import java.sql.Connection;
import java.sql.PreparedStatement;

/** 系统操作日志工具（对应 sys_log 表） */
public final class LogUtil {
    private LogUtil() {}

    public static void record(HttpServletRequest request, User user, String operation, String content) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "INSERT INTO sys_log(user_id,username,operation,content,ip) VALUES(?,?,?,?,?)");
            pst.setObject(1, user == null ? null : user.getId());
            pst.setString(2, user == null ? null : user.getUsername());
            pst.setString(3, operation);
            pst.setString(4, content);
            pst.setString(5, request == null ? null : clientIp(request));
            pst.executeUpdate();
        } catch (Exception e) {
            System.err.println("记录操作日志失败: " + e.getMessage());
        } finally {
            DBUtil.close(conn, pst, null);
        }
    }

    public static String clientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            ip = request.getRemoteAddr();
        }
        if (ip != null && ip.contains(",")) {
            ip = ip.split(",")[0].trim();
        }
        return ip;
    }
}
