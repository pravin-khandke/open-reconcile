package com.openreconcile.ingest;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * CSRF protection is off in this application, so endpoints marked {@link RequireAjaxHeader} must carry
 * {@code X-Requested-With: XMLHttpRequest} (403 otherwise) and be multipart/form-data (415 otherwise). The
 * check runs on the handler Spring MVC resolved, not on the URL text, so encoded or odd paths that still
 * reach the handler are checked too. Security filters run first, so anonymous callers get 401.
 */
@Configuration
public class AjaxHeaderInterceptor implements HandlerInterceptor, WebMvcConfigurer {
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) throws IOException {
        if (!(handler instanceof HandlerMethod hm) || !hm.hasMethodAnnotation(RequireAjaxHeader.class)) return true;
        String header = req.getHeader("X-Requested-With");
        if (header == null || !header.trim().equalsIgnoreCase("XMLHttpRequest")) {
            reject(res, 403, "the X-Requested-With: XMLHttpRequest header is required");
            return false;
        }
        if (!hm.getMethodAnnotation(RequireAjaxHeader.class).multipart()) return true;
        String type = req.getContentType();
        if (type == null || !type.toLowerCase(Locale.ROOT).startsWith("multipart/form-data")) {
            reject(res, 415, "the request must be multipart/form-data with a file part");
            return false;
        }
        return true;
    }

    private static void reject(HttpServletResponse res, int status, String message) throws IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.getWriter().write("{\"error\":\"" + message + "\"}");
    }
}
