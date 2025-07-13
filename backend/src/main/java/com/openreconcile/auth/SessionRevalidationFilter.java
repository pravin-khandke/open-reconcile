package com.openreconcile.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Checks on every request that the user of the session still exists, is enabled, still has the role the session was
 * issued with and has not had the password reset (session version). If not, the session is invalidated and the
 * request goes on as anonymous (401 on protected routes). One indexed query by primary key per request. Because the
 * state lives in the database this also works with more than one application instance.
 */
public class SessionRevalidationFilter extends OncePerRequestFilter {
    private final UserRepository users;

    public SessionRevalidationFilter(UserRepository users) {
        this.users = users;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AppPrincipal p && !stillValid(p)) {
            SecurityContextHolder.clearContext();
            HttpSession session = req.getSession(false);
            if (session != null) session.invalidate();
        }
        chain.doFilter(req, res);
    }

    private boolean stillValid(AppPrincipal p) {
        return users.findSessionState(p.id())
                .map(s -> s.getEnabled() && s.getRole() == p.role() && s.getSessionVersion() == p.sessionVersion())
                .orElse(false);
    }
}
