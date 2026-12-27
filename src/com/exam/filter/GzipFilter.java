package com.exam.filter;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletOutputStream;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.annotation.WebFilter;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpServletResponseWrapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.util.zip.GZIPOutputStream;

/**
 * API 响应 GZIP 压缩：对大于 1KB 的 JSON / 文本响应启用压缩，
 * 典型接口响应体积可下降 60%~80%，降低局域网传输耗时。
 * 采用缓冲后一次性输出，避免与重定向、错误页、文件下载冲突。
 */
@WebFilter({"/api/*"})
public class GzipFilter implements Filter {

    @Override
    public void doFilter(ServletRequest req, ServletResponse resp, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) resp;
        String ae = request.getHeader("Accept-Encoding");
        if (ae == null || !ae.toLowerCase().contains("gzip")) {
            chain.doFilter(req, resp);
            return;
        }
        CaptureResponse capture = new CaptureResponse(response);
        chain.doFilter(request, capture);
        capture.finish();
    }

    private static final class CaptureResponse extends HttpServletResponseWrapper {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream(2048);
        private PrintWriter writer;

        CaptureResponse(HttpServletResponse response) {
            super(response);
        }

        @Override
        public ServletOutputStream getOutputStream() throws IOException {
            return new ServletOutputStream() {
                @Override
                public void write(int b) { buffer.write(b); }
                @Override
                public void write(byte[] b, int off, int len) { buffer.write(b, off, len); }
                @Override
                public boolean isReady() { return true; }
                @Override
                public void setWriteListener(javax.servlet.WriteListener listener) {}
            };
        }

        @Override
        public PrintWriter getWriter() throws IOException {
            if (writer == null) {
                String enc = getCharacterEncoding();
                writer = new PrintWriter(new OutputStreamWriter(buffer,
                        enc == null ? "UTF-8" : enc), true);
            }
            return writer;
        }

        @Override
        public void flushBuffer() {
            if (writer != null) writer.flush();
        }

        @Override
        public void setContentLength(int len) { /* 由压缩后结果决定 */ }
        @Override
        public void setContentLengthLong(long len) { /* 由压缩后结果决定 */ }

        void finish() throws IOException {
            if (writer != null) writer.flush();
            byte[] body = buffer.toByteArray();
            if (body.length == 0) return;
            String ct = getContentType();
            String cd = getHeader("Content-Disposition");
            boolean attachment = cd != null && cd.toLowerCase().contains("attachment");
            String mime = ct == null ? "" : ct.toLowerCase();
            // 仅压缩明确的文本/JSON 类型；附件下载（xlsx/csv 等）与二进制一律不压缩，
            // 避免 openxmlformats 等 MIME 被 contains("xml") 误判导致下载文件损坏
            boolean textLike = !attachment && (mime.startsWith("application/json")
                    || mime.startsWith("text/")
                    || mime.startsWith("application/javascript")
                    || mime.startsWith("application/xml")
                    || mime.endsWith("+json")
                    || mime.endsWith("+xml"));
            if (textLike && body.length >= 1024) {
                ByteArrayOutputStream gz = new ByteArrayOutputStream(body.length / 2 + 64);
                try (GZIPOutputStream g = new GZIPOutputStream(gz)) {
                    g.write(body);
                }
                byte[] compressed = gz.toByteArray();
                if (compressed.length < body.length) {
                    super.setHeader("Content-Encoding", "gzip");
                    super.setHeader("Vary", "Accept-Encoding");
                    super.setContentLength(compressed.length);
                    super.getOutputStream().write(compressed);
                    super.getOutputStream().flush();
                    return;
                }
            }
            super.setContentLength(body.length);
            super.getOutputStream().write(body);
            super.getOutputStream().flush();
        }
    }
}
