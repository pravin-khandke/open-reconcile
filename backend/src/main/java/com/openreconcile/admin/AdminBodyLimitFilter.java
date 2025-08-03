package com.openreconcile.admin;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Admin requests are small. A JSON body may be {@value #MAX_JSON_BYTES} bytes, a multipart upload (a profile file, at most
 * 256 KB itself) {@value #MAX_MULTIPART_BYTES}. A body that declares more is refused with 413 before it is read, and a body
 * without a declared length is cut off after the limit.
 */
@Component
class AdminBodyLimitFilter extends OncePerRequestFilter {
    static final int MAX_JSON_BYTES = 64 * 1024;
    static final int MAX_MULTIPART_BYTES = 512 * 1024;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/admin/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String type = req.getContentType();
        int max = type != null && type.toLowerCase(Locale.ROOT).startsWith("multipart/") ? MAX_MULTIPART_BYTES : MAX_JSON_BYTES;
        if (req.getContentLengthLong() > max) {
            res.setStatus(413);
            res.setContentType("application/json");
            res.getWriter().write("{\"error\":\"the request body is too large, the limit is " + max + " bytes\",\"code\":\"TOO_LARGE\"}");
            return;
        }
        chain.doFilter(req.getContentLengthLong() >= 0 ? req : new Limited(req, max), res);
    }

    private static final class Limited extends HttpServletRequestWrapper {
        private final int max;

        Limited(HttpServletRequest request, int max) {
            super(request);
            this.max = max;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            ServletInputStream in = super.getInputStream();
            return new ServletInputStream() {
                private long seen;

                @Override
                public int read() throws IOException {
                    int b = in.read();
                    if (b >= 0 && ++seen > max) throw new IOException("request body too large");
                    return b;
                }

                @Override
                public int read(byte[] buf, int off, int len) throws IOException {
                    int n = in.read(buf, off, len);
                    if (n > 0 && (seen += n) > max) throw new IOException("request body too large");
                    return n;
                }

                @Override
                public boolean isFinished() {
                    return in.isFinished();
                }

                @Override
                public boolean isReady() {
                    return in.isReady();
                }

                @Override
                public void setReadListener(ReadListener l) {
                    in.setReadListener(l);
                }
            };
        }
    }
}
