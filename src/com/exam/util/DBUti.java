package com.exam.util;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * 兼容早期代码中的 DBUti 命名，实际委托给 DBUtil。
 */
public final class DBUti {
    private DBUti() {}

    public static Connection getConn() throws SQLException {
        return DBUtil.getConn();
    }

    public static void close(Connection conn, PreparedStatement pst, ResultSet rs) {
        DBUtil.close(conn, pst, rs);
    }
}
