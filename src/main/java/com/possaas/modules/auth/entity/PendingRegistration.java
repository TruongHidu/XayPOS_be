package com.possaas.modules.auth.entity;

import com.possaas.modules.auth.dto.SignupProfile;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A restaurant sign-up waiting for its 6-digit e-mail code (see PendingRegistrationService). */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "pending_registrations")
public class PendingRegistration {
    @Id @GeneratedValue(strategy = GenerationType.UUID) private UUID id;
    @Column(nullable = false, length = 254) private String email;
    @JdbcTypeCode(SqlTypes.JSON) @Column(nullable = false, columnDefinition = "jsonb") private SignupProfile profile;
    @Column(name = "password_hash", nullable = false) private String passwordHash;
    /** Null when the e-mail already had an account, so no code can match. */
    @Column(name = "code_hash", length = 64) private String codeHash;
    @Column(name = "code_expires_at", nullable = false) private Instant codeExpiresAt;
    @Column(name = "failed_attempts", nullable = false) private int failedAttempts;
    @Column(name = "send_count", nullable = false) private int sendCount = 1;
    @Column(name = "last_sent_at", nullable = false) private Instant lastSentAt;
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(name = "completed_at") private Instant completedAt;
    @Column(name = "ip_address", length = 64) private String ipAddress;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;

    /** Still waiting for its code: not completed and inside the registration window. */
    public boolean isOpenAt(Instant now) {
        return completedAt == null && now.isBefore(expiresAt);
    }
}
