package com.openreconcile.auth;

import com.openreconcile.admin.PasswordPolicy;
import com.openreconcile.admin.UserAdminService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Creates the first admin from ADMIN_USERNAME / ADMIN_PASSWORD when no users exist. The username is normalized and
 * checked and the password must pass the password policy, otherwise startup fails with a message naming the rule.
 */
@Component
public class BootstrapAdmin implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BootstrapAdmin.class);

    private final UserService users;
    private final String username;
    private final String password;

    public BootstrapAdmin(
            UserService users,
            @Value("${openreconcile.admin.username:}") String username,
            @Value("${openreconcile.admin.password:}") String password) {
        this.users = users;
        this.username = username;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            return;
        }
        if (users.count() > 0) {
            return;
        }
        // Fail fast: an admin with a weak password must never be created. The messages name the rule and
        // never contain the password.
        String name = UserService.normalize(username);
        if (!UserAdminService.USERNAME.matcher(name).matches()) {
            throw new IllegalStateException("ADMIN_USERNAME is invalid: the username must be 3 to 64 characters of"
                    + " a-z, 0-9, dot, dash and underscore. No admin was created.");
        }
        String problem = PasswordPolicy.check(password, name);
        if (problem != null) {
            throw new IllegalStateException("ADMIN_PASSWORD is refused: " + problem + ". No admin was created."
                    + " Set a stronger ADMIN_PASSWORD and start again.");
        }
        users.create(name, password, Role.ADMIN);
        log.info("Created initial admin user '{}'", name);
    }
}
