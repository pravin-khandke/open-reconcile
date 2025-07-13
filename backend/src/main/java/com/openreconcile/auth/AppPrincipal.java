package com.openreconcile.auth;

import java.util.Collection;
import org.springframework.security.core.GrantedAuthority;

/** The logged in user as kept in the session: the Spring user plus the id and the session version it was issued with. */
public class AppPrincipal extends org.springframework.security.core.userdetails.User {
    private static final long serialVersionUID = 1L;

    private final long id;
    private final Role role;
    private final int sessionVersion;

    public AppPrincipal(String username, String password, boolean enabled, Collection<? extends GrantedAuthority> authorities,
                        long id, Role role, int sessionVersion) {
        super(username, password, enabled, true, true, true, authorities);
        this.id = id;
        this.role = role;
        this.sessionVersion = sessionVersion;
    }

    public long id() { return id; }
    public Role role() { return role; }
    public int sessionVersion() { return sessionVersion; }
}
