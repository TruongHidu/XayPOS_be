package com.possaas.modules.auth.entity;

import com.possaas.common.persistence.BaseAuditable;
import com.possaas.modules.restaurant.entity.RestaurantStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "account_deletion_requests")
public class AccountDeletionRequest extends BaseAuditable {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "restaurant_id", nullable = false)
    private UUID restaurantId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private AccountDeletionScope scope;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AccountDeletionStatus status;

    @Column(name = "previous_user_active", nullable = false)
    private boolean previousUserActive;

    @Enumerated(EnumType.STRING)
    @Column(name = "previous_restaurant_status", length = 20)
    private RestaurantStatus previousRestaurantStatus;

    @Column(length = 500)
    private String reason;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @Column(name = "scheduled_purge_at", nullable = false)
    private Instant scheduledPurgeAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    public boolean isGraceExpiredAt(Instant now) {
        return !now.isBefore(scheduledPurgeAt);
    }

    public void markCancelled(Instant now) {
        this.status = AccountDeletionStatus.CANCELLED;
        this.cancelledAt = now;
    }

    public void markCompleted(Instant now) {
        this.status = AccountDeletionStatus.COMPLETED;
        this.completedAt = now;
    }
}
