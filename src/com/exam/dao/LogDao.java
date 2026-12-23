package com.exam.dao;

import com.exam.util.DBUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 系统日志查询数据访问层 */
public class LogDao {

    public List<Map<String, Object>> findRecent(int limit) {
        List<Map<String, Object>> list = new ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "SELECT * FROM sys_log ORDER BY id DESC LIMIT ?");
            pst.setInt(1, Math.max(1, Math.min(limit, 500)));
            rs = pst.executeQuery();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", rs.getInt("id"));
                m.put("userId", rs.getObject("user_id") == null ? null : rs.getInt("user_id"));
                m.put("username", rs.getString("username"));
                m.put("operation", rs.getString("operation"));
                m.put("content", rs.getString("content"));
                m.put("ip", rs.getString("ip"));
                m.put("createTime", rs.getTimestamp("create_time"));
                list.add(m);
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return list;
    }
}
