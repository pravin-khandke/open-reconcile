package com.openreconcile.admin;

import com.openreconcile.auth.Role;
import com.openreconcile.auth.User;
import java.time.OffsetDateTime;

/** What the API shows of a user. No password, no hash, no session version. */
public record UserView(Long id, String username, String displayName, Role role, boolean enabled, OffsetDateTime createdAt) {
    static UserView of(User u) {
        return new UserView(u.getId(), u.getUsername(), u.getDisplayName(), u.getRole(), u.isEnabled(), u.getCreatedAt());
    }
}
