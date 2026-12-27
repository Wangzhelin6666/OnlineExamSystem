package com.exam.filter;

import com.exam.dao.UserDao;
import com.exam.entity.User;
import com.exam.util.JsonUtil;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.annotation.WebFilter;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 登录与角色权限拦截器：
 * 拦截全部角色页面、API 以及旧版 Servlet 路径（/login、/logout 除外），
 * 防止直接输入 URL 越权访问；同时校验账号在库中的实时状态，禁用后立即失效。
 */
@WebFilter({
        "/admin/*", "/teacher/*", "/student/*", "/common/*", "/api/*",
        "/login", "/logout", "/submitExam", "/examPage", "/examList", "/question"
})
public class AuthFilter implements Filter {

    @Override
    public void doFilter(ServletRequest req, ServletResponse resp, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) resp;
        String context = request.getContextPath();
        String path = request.getRequestURI().substring(context.length());

        // 登录、退出与容器存活/就绪探针无需登录校验（供弹性扩缩容与滚动重启使用）
        if ("/login".equals(path) || "/logout".equals(path) || "/api/common/health".equals(path)) {
            chain.doFilter(req, resp);
            return;
        }

        User user = currentValidUser(request);
        boolean isApi = path.startsWith("/api/") || "/submitExam".equals(path);
        if (user == null) {
            if (isApi) {
                response.setStatus(401);
                JsonUtil.write(response, json(false, "未登录或会话已过期，请重新登录", 401));
            } else {
                response.sendRedirect(context + "/login.html");
            }
            return;
        }

        Integer requiredRole = requiredRole(path);
        if (requiredRole != null && !requiredRole.equals(user.getRole())) {
            if (isApi) {
                response.setStatus(403);
                JsonUtil.write(response, json(false, "无权限访问该资源", 403));
            } else {
                response.sendError(403, "无权限访问该页面");
            }
            return;
        }
        chain.doFilter(req, resp);
    }

    /** 从会话读取用户，并核对数据库中账号是否仍存在、启用且角色未变 */
    private User currentValidUser(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) return null;
        Object obj = session.getAttribute("loginUser");
        if (!(obj instanceof User)) return null;
        User sessionUser = (User) obj;
        User fresh = new UserDao().findById(sessionUser.getId());
        if (fresh == null || fresh.getStatus() == null || fresh.getStatus() != 1
                || fresh.getRole() == null || !fresh.getRole().equals(sessionUser.getRole())) {
            session.invalidate();
            return null;
        }
        return fresh;
    }

    private Integer requiredRole(String path) {
        if (path.startsWith("/api/common/")) return null;
        if (path.startsWith("/admin/") || path.startsWith("/api/admin/")) return 1;
        if (path.startsWith("/teacher/") || path.startsWith("/api/teacher/") || "/question".equals(path)) return 2;
        if (path.startsWith("/student/") || path.startsWith("/api/student/")
                || "/submitExam".equals(path) || "/examPage".equals(path) || "/examList".equals(path)) return 3;
        return null;
    }

    private Map<String, Object> json(boolean ok, String msg, int code) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", ok);
        m.put("code", code);
        m.put("msg", msg);
        return m;
    }
}
