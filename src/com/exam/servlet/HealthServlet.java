package com.exam.servlet;

import com.exam.util.Observability;
import com.exam.util.RuntimeConfig;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.LinkedHashMap;
import java.util.Map;

/** 容器存活/就绪探针：无状态弹性扩缩容与滚动重启依赖此接口 */
@WebServlet("/api/common/health")
public class HealthServlet extends BaseServlet {
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        boolean dbOk = false;
        String dbError = null;
        try (Connection conn = com.exam.util.DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement("SELECT 1")) {
            ps.executeQuery();
            dbOk = true;
        } catch (Exception e) {
            dbError = e.getMessage();
        }
        boolean queueOk = Boolean.TRUE.equals(
                com.exam.util.AsyncTaskEngine.getInstance().stats().get("workerAlive"));
        boolean ready = dbOk && queueOk;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", ready ? "UP" : "DEGRADED");
        m.put("ready", ready);
        m.put("db", dbOk);
        m.put("queueWorker", queueOk);
        m.put("nodeId", Observability.nodeId());
        m.put("version", "v3.0");
        m.put("examFreeze", RuntimeConfig.isOn("exam_freeze"));
        m.put("grayRelease", RuntimeConfig.isOn("gray_release"));
        if (dbError != null) m.put("error", dbError);
        ok(resp, m);
    }
}
