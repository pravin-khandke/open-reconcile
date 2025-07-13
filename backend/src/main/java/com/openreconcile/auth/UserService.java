package com.openreconcile.auth;

import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService implements UserDetailsService {

    private final UserRepository repo;
    private final PasswordEncoder encoder;

    public UserService(UserRepository repo, PasswordEncoder encoder) {
        this.repo = repo;
        this.encoder = encoder;
    }

    @Transactional
    public User create(String username, String password, Role role) {
        return repo.save(new User(normalize(username), encoder.encode(password), role));
    }

    /** Usernames are trimmed and lowercased everywhere (stored, created, looked up). */
    public static String normalize(String username) {
        return username == null ? null : username.strip().toLowerCase(java.util.Locale.ROOT);
    }

    public long count() {
        return repo.count();
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) {
        User u = repo.findByUsernameIgnoreCase(normalize(username))
                .orElseThrow(() -> new UsernameNotFoundException("unknown user"));
        return new AppPrincipal(u.getUsername(), u.getPasswordHash(), u.isEnabled(),
                org.springframework.security.core.authority.AuthorityUtils.createAuthorityList("ROLE_" + u.getRole().name()),
                u.getId(), u.getRole(), u.getSessionVersion());
    }
}
