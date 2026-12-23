package com.exam.dao;

import com.exam.entity.User;
import com.exam.util.DBUtil;
import com.exam.util.PasswordUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/** 用户数据访问层：登录校验、账号增删改查、密码与状态维护 */
public class UserDao {

    /** 登录校验：账号存在、状态正常、加盐密码匹配 */
    public User login(String username, String password) {
        if (username == null || password == null) return null;
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT * FROM user WHERE username=? AND status=1");
            pst.setString(1, username.trim());
            rs = pst.executeQuery();
            if (rs.next() && PasswordUtil.matches(password, rs.getString("password"))) {
                return map(rs);
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return null;
    }

    public List<User> findAll(Integer role, String keyword, Integer classId) {
        List<User> list = new ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            StringBuilder sql = new StringBuilder(
                    "SELECT u.*, c.class_name FROM user u LEFT JOIN `class` c ON u.class_id=c.id WHERE 1=1");
            List<Object> params = new ArrayList<>();
            if (role != null && role > 0) {
                sql.append(" AND u.role=?");
                params.add(role);
            }
            if (classId != null && classId > 0) {
                sql.append(" AND u.class_id=?");
                params.add(classId);
            }
            if (keyword != null && !keyword.trim().isEmpty()) {
                sql.append(" AND (u.username LIKE ? OR u.real_name LIKE ? OR u.phone LIKE ?)");
                String kw = "%" + keyword.trim() + "%";
                params.add(kw); params.add(kw); params.add(kw);
            }
            sql.append(" ORDER BY u.role, u.id");
            pst = conn.prepareStatement(sql.toString());
            for (int i = 0; i < params.size(); i++) pst.setObject(i + 1, params.get(i));
            rs = pst.executeQuery();
            while (rs.next()) {
                User u = map(rs);
                u.setClassId(rs.getObject("class_id") == null ? null : rs.getInt("class_id"));
                u.setClassName(rs.getString("class_name"));
                list.add(u);
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return list;
    }

    public User findById(int id) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT * FROM user WHERE id=?");
            pst.setInt(1, id);
            rs = pst.executeQuery();
            return rs.next() ? map(rs) : null;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return null;
    }

    /** 统计启用状态的管理员数量，防止误删最后一个管理员 */
    public int countActiveAdmins() {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT COUNT(*) FROM user WHERE role=1 AND status=1");
            rs = pst.executeQuery();
            return rs.next() ? rs.getInt(1) : 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return 0;
    }

    public boolean existsUsername(String username) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT id FROM user WHERE username=?");
            pst.setString(1, username);
            rs = pst.executeQuery();
            return rs.next();
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return false;
    }

    public boolean add(User u) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "INSERT INTO user(username,password,real_name,role,class_id,phone,status) VALUES(?,?,?,?,?,?,?)");
            pst.setString(1, u.getUsername());
            pst.setString(2, PasswordUtil.encode(u.getPassword() == null ? "123456" : u.getPassword()));
            pst.setString(3, u.getRealName());
            pst.setInt(4, u.getRole());
            if (u.getClassId() == null) pst.setNull(5, java.sql.Types.INTEGER);
            else pst.setInt(5, u.getClassId());
            pst.setString(6, u.getPhone());
            pst.setInt(7, u.getStatus() == null ? 1 : u.getStatus());
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean update(User u) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "UPDATE user SET real_name=?, role=?, class_id=?, phone=?, status=? WHERE id=?");
            pst.setString(1, u.getRealName());
            pst.setInt(2, u.getRole());
            if (u.getClassId() == null) pst.setNull(3, java.sql.Types.INTEGER);
            else pst.setInt(3, u.getClassId());
            pst.setString(4, u.getPhone());
            pst.setInt(5, u.getStatus() == null ? 1 : u.getStatus());
            pst.setInt(6, u.getId());
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean updatePassword(int userId, String rawPassword) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("UPDATE user SET password=? WHERE id=?");
            pst.setString(1, PasswordUtil.encode(rawPassword));
            pst.setInt(2, userId);
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean updateStatus(int userId, int status) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("UPDATE user SET status=? WHERE id=?");
            pst.setInt(1, status);
            pst.setInt(2, userId);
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
            pst = conn.prepareStatement("DELETE FROM user WHERE id=?");
            pst.setInt(1, id);
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            // 存在关联的试题/试卷/答卷时由外键约束阻止删除
            return false;
        } finally {
            DBUtil.close(conn, pst, null);
        }
    }

    private User map(ResultSet rs) throws Exception {
        User u = new User();
        u.setId(rs.getInt("id"));
        u.setUsername(rs.getString("username"));
        u.setPassword(rs.getString("password"));
        u.setRealName(rs.getString("real_name"));
        u.setRole(rs.getInt("role"));
        u.setClassId(rs.getObject("class_id") == null ? null : rs.getInt("class_id"));
        u.setPhone(rs.getString("phone"));
        u.setCreateTime(rs.getTimestamp("create_time"));
        u.setStatus(rs.getInt("status"));
        return u;
    }
}
