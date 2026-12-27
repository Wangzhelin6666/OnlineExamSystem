package com.exam.dao;

import com.exam.util.DBUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 通知公告数据访问层 */
public class NoticeDao {

    public List<Map<String, Object>> findAll(boolean onlyPublished) {
        List<Map<String, Object>> list = new ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            String sql = "SELECT n.*,u.real_name AS author_name FROM notice n "
                    + "LEFT JOIN user u ON n.author_id=u.id "
                    + (onlyPublished ? "WHERE n.status=1 " : "")
                    + "ORDER BY n.id DESC";
            pst = conn.prepareStatement(sql);
            rs = pst.executeQuery();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", rs.getInt("id"));
                m.put("title", rs.getString("title"));
                m.put("content", rs.getString("content"));
                m.put("authorName", rs.getString("author_name"));
                m.put("createTime", rs.getTimestamp("create_time"));
                m.put("status", rs.getInt("status"));
                list.add(m);
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return list;
    }

    /** 查询单条公告；非管理员仅可查看已发布公告 */
    public Map<String, Object> findById(int id, boolean onlyPublished) {
        String sql = "SELECT n.*,u.real_name AS author_name FROM notice n "
                + "LEFT JOIN user u ON n.author_id=u.id "
                + "WHERE n.id=?" + (onlyPublished ? " AND n.status=1" : "");
        try (Connection conn = DBUtil.getConn();
             PreparedStatement pst = conn.prepareStatement(sql)) {
            pst.setInt(1, id);
            try (ResultSet rs = pst.executeQuery()) {
                if (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getInt("id"));
                    m.put("title", rs.getString("title"));
                    m.put("content", rs.getString("content"));
                    m.put("authorName", rs.getString("author_name"));
                    m.put("createTime", rs.getTimestamp("create_time"));
                    m.put("status", rs.getInt("status"));
                    return m;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    public boolean add(String title, String content, int authorId) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("INSERT INTO notice(title,content,author_id,status) VALUES(?,?,?,1)");
            pst.setString(1, title);
            pst.setString(2, content);
            pst.setInt(3, authorId);
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean update(int id, String title, String content, int status) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("UPDATE notice SET title=?,content=?,status=? WHERE id=?");
            pst.setString(1, title);
            pst.setString(2, content);
            pst.setInt(3, status);
            pst.setInt(4, id);
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean delete(int id) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("DELETE FROM notice WHERE id=?");
            pst.setInt(1, id);
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }
}
