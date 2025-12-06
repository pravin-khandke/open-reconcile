package com.openreconcile.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

class BootstrapAdminTest {
    private final UserService users = mock(UserService.class);

    private BootstrapAdmin bootstrap(String username, String password) {
        return new BootstrapAdmin(users, username, password);
    }

    private void refused(String username, String password, String rule) {
        assertThatThrownBy(() -> bootstrap(username, password).run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(rule)
                .hasMessageNotContaining(password);
        verify(users, never()).create(any(), any(), any());
    }

    @Test
    void a_weak_password_stops_startup_and_creates_no_user() {
        refused("admin", "short1", "at least 12 characters");
        refused("admin", "password1234", "too common");
        refused("admin", "Administrator", "too common");
        refused("admin", "\t\t\t\t\t\t\t\t\t\t\t\t", "must not be blank");
        refused("admin", "x".repeat(73), "at most 72 bytes");
    }

    @Test
    void a_password_equal_to_the_username_is_refused() {
        refused("long-user-name-1", "long-user-name-1", "must not equal the username");
    }

    @Test
    void an_invalid_username_stops_startup() {
        refused("a b", "a-long-unique-password", "username");
        refused("ab", "a-long-unique-password", "username");
    }

    @Test
    void a_strong_password_creates_the_admin_with_a_normalized_username() {
        bootstrap("  Admin ", "a-long-unique-password").run(null);
        verify(users).create("admin", "a-long-unique-password", Role.ADMIN);
    }

    @Test
    void an_existing_user_is_left_alone_even_with_a_weak_password() {
        when(users.count()).thenReturn(1L);
        bootstrap("admin", "weak").run(null);
        verify(users, never()).create(any(), any(), any());
    }

    @Test
    void nothing_happens_when_the_variables_are_not_set() {
        bootstrap("", "").run(null);
        bootstrap(null, null).run(null);
        verify(users, never()).create(any(), any(), any());
        assertThat(users.count()).isZero();
    }
}
