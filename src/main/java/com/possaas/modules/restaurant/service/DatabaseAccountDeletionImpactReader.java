package com.possaas.modules.restaurant.service;

import com.possaas.common.exception.BusinessException;
import com.possaas.modules.auth.application.port.AccountDeletionImpactReader;
import com.possaas.modules.subscription.application.port.CurrentEntitlementQuery;
import com.possaas.modules.subscription.entity.RestaurantSubscription;
import com.possaas.modules.subscription.repository.RestaurantSubscriptionRepository;
import com.possaas.modules.subscriptionpurchase.entity.PurchaseStatus;
import com.possaas.modules.subscriptionpurchase.repository.SubscriptionPurchaseRepository;
import com.possaas.modules.table.entity.TableSessionStatus;
import com.possaas.modules.table.repository.TableSessionRepository;
import com.possaas.modules.user.repository.UserRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class DatabaseAccountDeletionImpactReader implements AccountDeletionImpactReader {
    private final UserRepository users;
    private final RestaurantSubscriptionRepository subscriptions;
    private final SubscriptionPurchaseRepository purchases;
    private final TableSessionRepository tableSessions;
    private final CurrentEntitlementQuery entitlements;

    @Override
    @Transactional(readOnly = true)
    public AccountDeletionImpact read(UUID restaurantId, Instant now) {
        long activeStaffCount = users.countActiveStaff(restaurantId);
        Optional<RestaurantSubscription> effectiveSub = subscriptions.findEffectiveSubscription(restaurantId, now);
        long pendingPurchaseCount = purchases.countByRestaurantIdAndStatus(restaurantId, PurchaseStatus.PENDING_PAYMENT);
        long openTableSessionCount = tableSessions.countByRestaurantIdAndStatus(restaurantId, TableSessionStatus.OPEN);
        return new AccountDeletionImpact(
            activeStaffCount,
            effectiveSub.isPresent(),
            effectiveSub.map(RestaurantSubscription::getEndAt).orElse(null),
            pendingPurchaseCount,
            openTableSessionCount
        );
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> findActiveMaxStaffLimit(UUID restaurantId) {
        try {
            return Optional.ofNullable(entitlements.getForRestaurant(restaurantId).maxStaff());
        } catch (BusinessException noActiveSubscription) {
            return Optional.empty();
        }
    }
}
