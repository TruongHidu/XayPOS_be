package com.possaas.modules.auth.dto;

import com.possaas.modules.auth.entity.AccountDeletionScope;
import java.time.Instant;

public record AccountDeletionPreviewResponse(
    String roleCode,
    AccountDeletionScope scope,
    long gracePeriodDays,
    Instant scheduledPurgeAtPreview,
    boolean willDeleteRestaurant,
    boolean requiresRestaurantConfirmation,
    long activeStaffCount,
    boolean hasActiveSubscription,
    Instant subscriptionEndAt,
    long pendingPurchaseCount,
    long openTableSessionCount
) {}
