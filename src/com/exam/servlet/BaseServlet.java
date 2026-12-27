package com.exam.servlet;

import com.exam.entity.User;
import com.exam.util.JsonUtil;

import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/** 控制层公共工具：统一 JSON 响应与参数解析 */
public abstract class BaseServlet extends HttpServlet {

    /**
     * 只读接口（仅覆写 doGet 的子类）同时兼容 POST 读取，
     * 避免前端误用 POST 时 Tomcat 返回 HTML 格式的 405 错误页。
     * 覆写了 doPost 的子类不受影响。
     */
    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp)
            throws javax.servlet.ServletException, IOException {
        doGet(req, resp);
    }

    protected User currentUser(HttpServletRequest req) {
        Object obj = req.getSession(false) == null ? null : req.getSession(false).getAttribute("loginUser");
        return obj instanceof User ? (User) obj : null;
    }

    protected String param(HttpServletRequest req, String name) {
        String v = req.getParameter(name);
        return v == null ? null : v.trim();
    }

    protected String param(HttpServletRequest req, String name, String defaultValue) {
        String v = param(req, name);
        return v == null || v.isEmpty() ? defaultValue : v;
    }

    protected int intParam(HttpServletRequest req, String name, int defaultValue) {
        try {
            String v = param(req, name);
            return v == null || v.isEmpty() ? defaultValue : Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    protected Integer integerParam(HttpServletRequest req, String name) {
        try {
            String v = param(req, name);
            return v == null || v.isEmpty() ? null : Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    protected BigDecimal decimalParam(HttpServletRequest req, String name, BigDecimal defaultValue) {
        try {
            String v = param(req, name);
            return v == null || v.isEmpty() ? defaultValue : new BigDecimal(v);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    protected void ok(HttpServletResponse resp, Object data) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("code", 200);
        m.put("data", data);
        JsonUtil.write(resp, m);
    }

    protected void ok(HttpServletResponse resp, String msg, Object data) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("code", 200);
        m.put("msg", msg);
        m.put("data", data);
        JsonUtil.write(resp, m);
    }

    protected void fail(HttpServletResponse resp, String msg) throws IOException {
        fail(resp, msg, 400);
    }

    protected void fail(HttpServletResponse resp, String msg, int code) throws IOException {
        fail(resp, msg, code, null);
    }

    protected void fail(HttpServletResponse resp, String msg, int code, Object data) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("code", code);
        m.put("msg", msg);
        if (data != null) m.put("data", data);
        resp.setStatus(code);
        JsonUtil.write(resp, m);
    }
}
