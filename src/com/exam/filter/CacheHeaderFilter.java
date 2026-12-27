package com.exam.filter;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.annotation.WebFilter;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * 多级缓存响应头与安全响应头：
 * - 静态资源（CSS/JS/图片）允许浏览器缓存，减轻开考高峰带宽压力；
 * - 试卷与答题 API 严格 no-store，杜绝共享代理缓存导致的试题泄露；
 * - Service Worker 脚本 no-cache，保证离线续考逻辑可及时更新。
 */
@WebFilter("/*")
public class CacheHeaderFilter implements Filter {
    @Override
    public void doFilter(ServletRequest req, ServletResponse resp, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) resp;
        String path = request.getRequestURI().substring(request.getContextPath().length());
        long start = System.currentTimeMillis();
        boolean error = false;
        try {
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader("X-Frame-Options", "SAMEORIGIN");
            if (path.startsWith("/css/") || path.startsWith("/js/") || path.startsWith("/images/")) {
                // 协商缓存：仍可通过 ETag/Last-Modified 返回 304 节省开考高峰带宽，
                // 但版本升级后浏览器必须向服务端校验，避免继续沿用旧版菜单/脚本。
                response.setHeader("Cache-Control", "no-cache, must-revalidate");
            } else if ("/sw.js".equals(path) || path.endsWith(".html")) {
                response.setHeader("Cache-Control", "no-cache, must-revalidate");
            } else if (path.startsWith("/api/student/exam") || path.startsWith("/api/student/saveAnswer")
                    || path.startsWith("/api/student/answerEvents") || path.startsWith("/api/student/heartbeat")
                    || "/submitExam".equals(path) || path.startsWith("/api/student/violation")) {
                response.setHeader("Cache-Control", "no-store, no-cache, must-revalidate, private");
            }
            chain.doFilter(req, resp);
        } catch (Exception e) {
            error = true;
            throw e;
        } finally {
            com.exam.util.Observability.getInstance().recordRequest(System.currentTimeMillis() - start, error);
        }
    }
}
