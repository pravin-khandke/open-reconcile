package com.openreconcile.admin;

import com.openreconcile.auth.Role;
import com.openreconcile.auth.User;
import com.openreconcile.auth.UserRepository;
import com.openreconcile.auth.UserService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * User administration. Every method that could remove an enabled admin first locks all enabled admin rows
 * (SELECT ... FOR UPDATE), so two concurrent changes are serialized and the second one sees the result of the first.
 * Disable, role change, password reset and delete end the user's sessions: see SessionRevalidationFilter.
 */
@Service
public class UserAdminService {
    private static final Pattern USERNAME = Pattern.compile("[a-z0-9._-]{3,64}");

    private final UserRepository repo;
    private final PasswordEncoder encoder;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    public UserAdminService(UserRepository repo, PasswordEncoder encoder, AuditService audit, JdbcTemplate jdbc) {
        this.repo = repo;
        this.encoder = encoder;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<UserView> list() {
        return repo.findAll().stream().sorted(java.util.Comparator.comparing(User::getUsername)).map(UserView::of).toList();
    }

    @Transactional(readOnly = true)
    public UserView get(long id) {
        return UserView.of(repo.findById(id).orElseThrow(() -> AdminException.notFound("user")));
    }

    @Transactional
    public UserView create(String rawUsername, String password, Role role, String displayName, String actor) {
        String username = UserService.normalize(rawUsername);
        Map<String, String> errors = new LinkedHashMap<>();
        if (username == null || !USERNAME.matcher(username).matches()) {
            errors.put("username", "username must be 3 to 64 characters of a-z, 0-9, dot, underscore or hyphen");
        }
        String pw = PasswordPolicy.check(password, username);
        if (pw != null) errors.put("password", pw);
        if (role == null) errors.put("role", "role is required (ADMIN or REVIEWER)");
        String dn = cleanDisplay(displayName, errors);
        if (!errors.isEmpty()) throw AdminException.invalid(errors);
        if (repo.existsByUsernameIgnoreCase(username)) throw AdminException.conflict("USERNAME_TAKEN", "that username is already used");
        User u = new User(username, encoder.encode(password), role);
        u.setDisplayName(dn);
        try {
            u = repo.saveAndFlush(u);
        } catch (DataIntegrityViolationException e) {
            throw AdminException.conflict("USERNAME_TAKEN", "that username is already used");
        }
        audit.record(actor, "USER_CREATED", "user", String.valueOf(u.getId()),
                AuditDetails.of().put("username", username).put("role", role.name()).put("displayName", dn).json());
        return UserView.of(u);
    }

    @Transactional
    public UserView update(long id, Role role, boolean enabled, String displayName, String actor) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (role == null) errors.put("role", "role is required (ADMIN or REVIEWER)");
        String dn = cleanDisplay(displayName, errors);
        if (!errors.isEmpty()) throw AdminException.invalid(errors);
        User u = lockAndLoad(id);
        boolean self = u.getUsername().equals(actor);
        if (self && (role != u.getRole() || !enabled)) {
            throw AdminException.conflict("SELF_CHANGE", "you cannot disable or demote yourself, ask another admin");
        }
        guardLastAdmin(u, role == Role.ADMIN && enabled);
        AuditDetails d = AuditDetails.of().put("username", u.getUsername())
                .change("role", u.getRole().name(), role.name())
                .change("enabled", u.isEnabled(), enabled)
                .change("displayName", u.getDisplayName(), dn);
        if (role != u.getRole() || (u.isEnabled() && !enabled)) u.endSessions();
        u.setRole(role);
        u.setEnabled(enabled);
        u.setDisplayName(dn);
        repo.saveAndFlush(u);
        if (d.hasChanges()) audit.record(actor, "USER_UPDATED", "user", String.valueOf(id), d.json());
        return UserView.of(u);
    }

    @Transactional
    public UserView setEnabled(long id, boolean enabled, String actor) {
        User u = lockAndLoad(id);
        return update(id, u.getRole(), enabled, u.getDisplayName(), actor);
    }

    @Transactional
    public void resetPassword(long id, String password, String actor) {
        User u = lockAndLoad(id);
        String pw = PasswordPolicy.check(password, u.getUsername());
        if (pw != null) throw AdminException.invalid(Map.of("password", pw));
        u.setPasswordHash(encoder.encode(password));
        u.endSessions();
        repo.saveAndFlush(u);
        audit.record(actor, "USER_PASSWORD_RESET", "user", String.valueOf(id), AuditDetails.of().put("username", u.getUsername()).json());
    }

    @Transactional
    public void delete(long id, String actor) {
        User u = lockAndLoad(id);
        if (u.getUsername().equals(actor)) throw AdminException.conflict("SELF_CHANGE", "you cannot delete yourself");
        guardLastAdmin(u, false);
        Integer history = jdbc.queryForObject("SELECT (SELECT count(*) FROM audit_log WHERE user_name = ?)"
                + " + (SELECT count(*) FROM payment WHERE approved_by = ? OR exported_by = ?)"
                + " + (SELECT count(*) FROM proposal WHERE confirmed_by = ?)"
                + " + (SELECT count(*) FROM export_batch WHERE created_by = ?)"
                + " + (SELECT count(*) FROM setting WHERE updated_by = ?)", Integer.class,
                u.getUsername(), u.getUsername(), u.getUsername(), u.getUsername(), u.getUsername(), u.getUsername());
        if (history != null && history > 0) {
            throw AdminException.conflict("HAS_HISTORY", "this user has audit or approval history and cannot be deleted. Disable the user instead");
        }
        repo.delete(u);
        repo.flush();
        audit.record(actor, "USER_DELETED", "user", String.valueOf(id), AuditDetails.of().put("username", u.getUsername()).put("role", u.getRole().name()).json());
    }

    /** Locks all enabled admins first (fixed order), then loads the target, so the checks see committed state. */
    private User lockAndLoad(long id) {
        repo.lockEnabledWithRole(Role.ADMIN);
        return repo.findById(id).orElseThrow(() -> AdminException.notFound("user"));
    }

    private void guardLastAdmin(User target, boolean staysEnabledAdmin) {
        boolean isEnabledAdmin = target.getRole() == Role.ADMIN && target.isEnabled();
        if (!isEnabledAdmin || staysEnabledAdmin) return;
        long others = repo.lockEnabledWithRole(Role.ADMIN).stream().filter(a -> !a.getId().equals(target.getId())).count();
        if (others == 0) throw AdminException.conflict("LAST_ADMIN", "this is the last enabled admin: the system must keep one");
    }

    private static String cleanDisplay(String raw, Map<String, String> errors) {
        if (raw == null) return null;
        String s = raw.strip();
        if (s.isEmpty()) return null;
        if (s.length() > 128) errors.put("displayName", "display name must be at most 128 characters");
        else if (s.chars().anyMatch(c -> c < 0x20 || c == 0x7F)) errors.put("displayName", "display name must not contain control characters");
        return s;
    }
}
