package com.openreconcile.auth;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByUsername(String username);

    Optional<User> findByUsernameIgnoreCase(String username);

    boolean existsByUsernameIgnoreCase(String username);

    /** What a session must still match on every request. */
    interface SessionState {
        boolean getEnabled();
        Role getRole();
        int getSessionVersion();
    }

    @Query("select u.enabled as enabled, u.role as role, u.sessionVersion as sessionVersion from User u where u.id = :id")
    Optional<SessionState> findSessionState(@Param("id") long id);

    /**
     * Locks the rows of all enabled admins (FOR UPDATE, in id order) until the transaction ends. Every change that
     * could remove an admin takes this lock first, so two of them never both see "another admin remains".
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.role = :role and u.enabled = true order by u.id")
    List<User> lockEnabledWithRole(@Param("role") Role role);
}
