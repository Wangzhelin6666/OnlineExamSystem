package com.exam.dao;

import com.exam.entity.ClassInfo;
import com.exam.util.DBUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/** 班级数据访问层 */
public class ClassInfoDao {

    public List<ClassInfo> findAll() {
        List<ClassInfo> list = new ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            String sql = "SELECT c.*, (SELECT COUNT(*) FROM user u WHERE u.class_id=c.id AND u.role=3) AS student_count "
                    + "FROM `class` c ORDER BY c.id";
            pst = conn.prepareStatement(sql);
            rs = pst.executeQuery();
            while (rs.next()) {
                ClassInfo c = new ClassInfo();
                c.setId(rs.getInt("id"));
                c.setClassName(rs.getString("class_name"));
                c.setRemark(rs.getString("remark"));
                c.setCreateTime(rs.getTimestamp("create_time"));
                list.add(c);
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return list;
    }

    public ClassInfo findById(int id) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT * FROM `class` WHERE id=?");
            pst.setInt(1, id);
            rs = pst.executeQuery();
            if (rs.next()) {
                ClassInfo c = new ClassInfo();
                c.setId(rs.getInt("id"));
                c.setClassName(rs.getString("class_name"));
                c.setRemark(rs.getString("remark"));
                c.setCreateTime(rs.getTimestamp("create_time"));
                return c;
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return null;
    }

    public int countStudents(int classId) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT COUNT(*) FROM user WHERE class_id=? AND role=3");
            pst.setInt(1, classId);
            rs = pst.executeQuery();
            return rs.next() ? rs.getInt(1) : 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return 0;
    }

    public boolean add(ClassInfo c) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("INSERT INTO `class`(class_name,remark) VALUES(?,?)");
            pst.setString(1, c.getClassName());
            pst.setString(2, c.getRemark());
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean update(ClassInfo c) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("UPDATE `class` SET class_name=?, remark=? WHERE id=?");
            pst.setString(1, c.getClassName());
            pst.setString(2, c.getRemark());
            pst.setInt(3, c.getId());
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            DBUtil.close(conn, pst, null);
        }
        return false;
    }

    public boolean delete(int id) {
        if (countStudents(id) > 0) return false;
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("DELETE FROM `class` WHERE id=?");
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
