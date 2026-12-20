package com.tixrush.tixrush_backend.identity.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A user account (table {@code users}, Flyway {@code V2__create_users.sql}).
 *
 * <p>Invariants: the email is always normalised (it is an {@link EmailAddress}); password hash and display name are
 * non-blank and fit their columns; role and status are set; {@code updatedAt} is never before {@code createdAt}. The
 * database enforces the same rules with NOT NULL, UNIQUE and CHECK constraints, and it is the database unique
 * constraint that guarantees one account per email (case-insensitive), also under concurrent inserts.
 *
 * <p>Timestamps are UTC instants supplied by the caller from the injected {@link java.time.Clock} (decision D-11), and
 * truncated to microseconds, the precision of the {@code DATETIME(6)} columns, so the in-memory value equals the
 * stored one. This class never stores a raw password: {@code passwordHash} must already be an encoded hash (encoding
 * is added with Spring Security in T014/T015). JPA entities are never exposed through the API (decision D-04).
 */
@Entity
@Table(name = "users")
public class User {

    /** Column length of {@code users.password_hash}. */
    public static final int PASSWORD_HASH_MAX_LENGTH = 255;

    /** Column length of {@code users.display_name}. */
    public static final int DISPLAY_NAME_MAX_LENGTH = 100;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Convert(converter = EmailAddressConverter.class)
    @Column(name = "email", nullable = false, length = EmailAddress.MAX_LENGTH)
    private EmailAddress email;

    @Column(name = "password_hash", nullable = false, length = PASSWORD_HASH_MAX_LENGTH)
    private String passwordHash;

    @Column(name = "display_name", nullable = false, length = DISPLAY_NAME_MAX_LENGTH)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    private Role role;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private UserStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** For JPA only. */
    protected User() {
    }

    /**
     * Creates a new, {@link UserStatus#ACTIVE ACTIVE} user.
     *
     * @param email        normalised email address
     * @param passwordHash already encoded password hash, never a raw password
     * @param displayName  non-blank display name
     * @param role         the user's role
     * @param now          current time from the injected UTC {@code Clock}
     * @throws IllegalArgumentException if any argument is null, blank or too long
     */
    public User(EmailAddress email, String passwordHash, String displayName, Role role, Instant now) {
        this.email = requireNonNull(email, "email");
        this.passwordHash = requireText(passwordHash, "passwordHash", PASSWORD_HASH_MAX_LENGTH);
        this.displayName = requireText(displayName, "displayName", DISPLAY_NAME_MAX_LENGTH);
        this.role = requireNonNull(role, "role");
        this.status = UserStatus.ACTIVE;
        this.createdAt = toStoredPrecision(requireNonNull(now, "now"));
        this.updatedAt = this.createdAt;
    }

    /**
     * Replaces the email address. Uniqueness is checked by the database when the change is flushed.
     *
     * @param newEmail normalised email address
     * @param now      current time from the injected UTC {@code Clock}; must not be before {@link #getCreatedAt()}
     */
    public void changeEmail(EmailAddress newEmail, Instant now) {
        requireNonNull(newEmail, "newEmail");
        Instant updated = updateTime(now);
        this.email = newEmail;
        this.updatedAt = updated;
    }

    /**
     * Sets the user's role (T018). Which role changes are <em>allowed</em> (who may change what) is decided by the
     * application service; this method only keeps the entity consistent. Setting the current role again changes
     * nothing, not even {@code updatedAt}.
     *
     * @param newRole the new role
     * @param now     current time from the injected UTC {@code Clock}; must not be before {@link #getCreatedAt()}
     * @return whether the role actually changed
     */
    public boolean changeRole(Role newRole, Instant now) {
        requireNonNull(newRole, "newRole");
        Instant updated = updateTime(now);
        if (newRole == role) {
            return false;
        }
        this.role = newRole;
        this.updatedAt = updated;
        return true;
    }

    /**
     * Suspends the account (T019): a suspended user cannot log in. Role and all other data stay unchanged; suspending
     * an already suspended account changes nothing, not even {@code updatedAt}. Who may suspend whom is decided by the
     * application service.
     *
     * @param now current time from the injected UTC {@code Clock}; must not be before {@link #getCreatedAt()}
     * @return whether the status actually changed
     */
    public boolean suspend(Instant now) {
        return changeStatus(UserStatus.SUSPENDED, now);
    }

    /**
     * Reactivates a suspended account (T019); reactivating an active account changes nothing.
     *
     * @param now current time from the injected UTC {@code Clock}; must not be before {@link #getCreatedAt()}
     * @return whether the status actually changed
     */
    public boolean reactivate(Instant now) {
        return changeStatus(UserStatus.ACTIVE, now);
    }

    private boolean changeStatus(UserStatus newStatus, Instant now) {
        Instant updated = updateTime(now);
        if (newStatus == status) {
            return false;
        }
        this.status = newStatus;
        this.updatedAt = updated;
        return true;
    }

    /** Validates a modification time before any field is changed, so a rejected update leaves the user unchanged. */
    private Instant updateTime(Instant now) {
        Instant stored = toStoredPrecision(requireNonNull(now, "now"));
        if (stored.isBefore(createdAt)) {
            throw new IllegalArgumentException("now must not be before createdAt");
        }
        return stored;
    }

    private static Instant toStoredPrecision(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    private static <T> T requireNonNull(T value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        return value;
    }

    private static String requireText(String value, String name, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        if (value.length() > maxLength) {
            throw new IllegalArgumentException(name + " must not be longer than " + maxLength + " characters");
        }
        return value;
    }

    public Long getId() {
        return id;
    }

    public EmailAddress getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getDisplayName() {
        return displayName;
    }

    public Role getRole() {
        return role;
    }

    public UserStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** Never includes the password hash. */
    @Override
    public String toString() {
        return "User[id=" + id + ", role=" + role + ", status=" + status + "]";
    }
}
