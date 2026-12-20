package com.tixrush.tixrush_backend.identity.infrastructure;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.tixrush.tixrush_backend.identity.domain.EmailAddress;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;

/**
 * Persistence for {@link User}. Internal to the identity module: other modules use identity's application services,
 * never this repository (decision D-03).
 *
 * <p>Lookups take an {@link EmailAddress}, not a {@code String}, so callers must normalise with
 * {@link EmailAddress#of(String)} and a lookup always uses the same representation that is stored. Uniqueness is
 * enforced by the database ({@code uk_users_email}): code that inserts users must handle the resulting
 * {@code DataIntegrityViolationException}; a "does it exist?" pre-check alone is racy under concurrent requests.
 */
public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(EmailAddress email);

    /** Whether any account has this role (admin bootstrap, T018). */
    boolean existsByRole(Role role);
}
