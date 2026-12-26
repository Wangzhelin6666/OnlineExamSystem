package com.exam.util;

import java.io.IOException;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.Properties;

/**
 * 数据库连接工具。
 * 配置优先读取 classpath 下的 db.properties（webapp/WEB-INF/classes/db.properties），
 * 未配置时默认使用 localhost:3306/exam_system、root/123456。
 */
public final class DBUtil {
    private static final String URL;
    private static final String USER;
    private static final String PASSWORD;

    static {
        Properties props = new Properties();
        String url = "jdbc:mysql://localhost:3306/exam_system?useSSL=false&serverTimezone=Asia/Shanghai"
                + "&characterEncoding=utf8&allowPublicKeyRetrieval=true"
                + "&useServerPrepStmts=true&cachePrepStmts=true&prepStmtCacheSize=250"
                + "&prepStmtCacheSqlLimit=2048&rewriteBatchedStatements=true"
                + "&connectTimeout=5000&socketTimeout=30000";
        String user = "root";
        String pwd = "123456";
        try (InputStream in = DBUtil.class.getClassLoader().getResourceAsStream("db.properties")) {
            if (in != null) {
                props.load(in);
                url = props.getProperty("db.url", url);
                user = props.getProperty("db.username", user);
                pwd = props.getProperty("db.password", pwd);
            }
        } catch (IOException e) {
            System.err.println("读取 db.properties 失败，使用默认数据库连接配置: " + e.getMessage());
        }
        URL = url;
        USER = user;
        PASSWORD = pwd;
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } catch (ClassNotFoundException e) {
            throw new RuntimeException("MySQL 驱动加载失败，请检查 WEB-INF/lib/mysql-connector-java-8.0.30.jar", e);
        }
    }

    private DBUtil() {}

    public static String getUrl() { return URL; }
    public static String getUser() { return USER; }
    public static String getPassword() { return PASSWORD; }

    /** 从连接池获取连接（代理对象，close() 时归还池而非关闭物理连接） */
    public static Connection getConn() throws SQLException {
        return ConnectionPool.getInstance().borrow();
    }

    /** 连接池运行指标，供监控页面展示 */
    public static Map<String, Object> poolStats() {
        return ConnectionPool.getInstance().stats();
    }

    public static void close(Connection conn, PreparedStatement pst, ResultSet rs) {
        if (rs != null) { try { rs.close(); } catch (SQLException ignored) {} }
        if (pst != null) { try { pst.close(); } catch (SQLException ignored) {} }
        if (conn != null) { try { conn.close(); } catch (SQLException ignored) {} }
    }

    public static void closeQuietly(ResultSet rs) {
        if (rs != null) { try { rs.close(); } catch (SQLException ignored) {} }
    }

    public static void closeQuietly(PreparedStatement pst) {
        if (pst != null) { try { pst.close(); } catch (SQLException ignored) {} }
    }

    /** 回滚并关闭事务连接 */
    public static void rollbackAndClose(Connection conn) {
        if (conn != null) {
            try { conn.rollback(); } catch (SQLException ignored) {}
            try { conn.close(); } catch (SQLException ignored) {}
        }
    }
}
