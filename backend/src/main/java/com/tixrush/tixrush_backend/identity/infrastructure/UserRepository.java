package com.tixrush.tixrush_backend.identity.infrastructure;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

    /** Escape character used in {@link #search} patterns (see {@code UserManagementService.likePattern}). */
    char LIKE_ESCAPE = '!';

    Optional<User> findByEmail(EmailAddress email);

    /** Whether any account has this role (admin bootstrap, T018). */
    boolean existsByRole(Role role);

    /**
     * Loads a user and locks its row until the transaction ends ({@code SELECT ... FOR UPDATE}). Used by every
     * administrative change (role, status; T018/T019): Hibernate writes the whole row on update, so without the lock a
     * concurrent role change and suspension of the same user could each overwrite the other's column. Requires an
     * active transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") long id);

    /**
     * Admin user listing (T019), filtered and paginated by MySQL, ordered by id (oldest account first).
     *
     * @param role    exact role name, or {@code null} for all roles
     * @param pattern a {@code LIKE} pattern matched against email <em>or</em> display name (wildcards in user input
     *                already escaped with {@link #LIKE_ESCAPE}), or {@code null} for no search. Matching follows the
     *                column collations: email {@code utf8mb4_0900_as_ci} (case-insensitive, accent-sensitive),
     *                display name {@code utf8mb4_0900_ai_ci} (case- and accent-insensitive)
     * @param pageable page number and size; its sort is ignored (the order is fixed)
     */
    @Query(value = """
            SELECT * FROM users u
            WHERE (:role IS NULL OR u.role = :role)
              AND (:pattern IS NULL OR u.email LIKE :pattern ESCAPE '!' OR u.display_name LIKE :pattern ESCAPE '!')
            ORDER BY u.id""",
            countQuery = """
            SELECT COUNT(*) FROM users u
            WHERE (:role IS NULL OR u.role = :role)
              AND (:pattern IS NULL OR u.email LIKE :pattern ESCAPE '!' OR u.display_name LIKE :pattern ESCAPE '!')""",
            nativeQuery = true)
    Page<User> search(@Param("role") String role, @Param("pattern") String pattern, Pageable pageable);
}
