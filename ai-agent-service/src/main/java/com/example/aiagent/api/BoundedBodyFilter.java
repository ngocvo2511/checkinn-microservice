package com.example.aiagent.api;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.*;
import org.springframework.web.filter.OncePerRequestFilter;

/** Reads at most {@code limit + 1} bytes before deserialization (Content-Length or chunked); larger bodies get 413. */
final class BoundedBodyFilter extends OncePerRequestFilter {
    private final int limit;
    private final AgentApiErrors errors;
    BoundedBodyFilter(int limit, AgentApiErrors errors) { this.limit = limit; this.errors = errors; }

    @Override protected boolean shouldNotFilter(HttpServletRequest request) { return !request.getRequestURI().startsWith("/api/agent/"); }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > limit) { errors.write(request, response, 413, "PAYLOAD_TOO_LARGE"); return; }
        var buffer = new ByteArrayOutputStream();
        try (var in = request.getInputStream()) {
            byte[] chunk = new byte[4096]; int read;
            while ((read = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
                if (buffer.size() > limit) { errors.write(request, response, 413, "PAYLOAD_TOO_LARGE"); return; }
            }
        }
        byte[] body = buffer.toByteArray();
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override public ServletInputStream getInputStream() {
                var source = new ByteArrayInputStream(body);
                return new ServletInputStream() {
                    @Override public boolean isFinished() { return source.available() == 0; }
                    @Override public boolean isReady() { return true; }
                    @Override public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException(); }
                    @Override public int read() { return source.read(); }
                    @Override public int read(byte[] b, int off, int len) { return source.read(b, off, len); }
                };
            }
            @Override public BufferedReader getReader() { return new BufferedReader(new InputStreamReader(getInputStream(), java.nio.charset.StandardCharsets.UTF_8)); }
            @Override public int getContentLength() { return body.length; }
            @Override public long getContentLengthLong() { return body.length; }
        }, response);
    }
}
