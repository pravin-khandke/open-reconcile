package com.openreconcile.ingest;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Protects the upload endpoint, because CSRF protection is switched off in this application. A browser
 * cannot add a custom header to a cross-site form post, so the request must carry
 * {@code X-Requested-With: XMLHttpRequest} (403 otherwise) and must be a multipart form (415 otherwise).
 * It runs after the security filters, so anonymous callers still get 401 first, and before multipart
 * parsing, so an oversized body without the header is refused cheaply.
 */
@Component
public class ImportRequestGuardFilter extends OncePerRequestFilter {
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !"POST".equals(request.getMethod()) || !(path.equals("/api/imports") || path.equals("/api/imports/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String header = req.getHeader("X-Requested-With");
        if (header == null || !header.trim().equalsIgnoreCase("XMLHttpRequest")) {
            reject(res, 403, "the X-Requested-With: XMLHttpRequest header is required");
            return;
        }
        String type = req.getContentType();
        if (type == null || !type.toLowerCase(Locale.ROOT).startsWith("multipart/form-data")) {
            reject(res, 415, "the request must be multipart/form-data with a file part");
            return;
        }
        chain.doFilter(req, res);
    }

    private static void reject(HttpServletResponse res, int status, String message) throws IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.getWriter().write("{\"error\":\"" + message + "\"}");
    }
}
