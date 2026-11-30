package com.possaas.modules.restaurant.service;

import com.possaas.modules.auth.application.port.RestaurantDeletionLifecyclePort;
import com.possaas.modules.menu.repository.ItemRepository;
import com.possaas.modules.restaurant.application.port.RestaurantMenuGuestAccessLifecycle;
import com.possaas.modules.subscription.entity.RestaurantSubscription;
import com.possaas.modules.subscription.entity.SubscriptionStatus;
import com.possaas.modules.subscription.repository.RestaurantSubscriptionRepository;
import com.possaas.modules.subscriptionpurchase.entity.PurchaseStatus;
import com.possaas.modules.subscriptionpurchase.repository.SubscriptionPaymentAttemptRepository;
import com.possaas.modules.subscriptionpurchase.repository.SubscriptionPurchaseRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class DatabaseRestaurantDeletionLifecycleAdapter implements RestaurantDeletionLifecyclePort {
    private static final String PURCHASE_CANCEL_REASON = "Cancelled due to restaurant account deletion";

    private final RestaurantSubscriptionRepository subscriptions;
    private final SubscriptionPurchaseRepository purchases;
    private final SubscriptionPaymentAttemptRepository paymentAttempts;
    private final RestaurantMenuGuestAccessLifecycle menuGuestAccess;
    private final ItemRepository items;

    @Override
    public void onRestaurantDeletionSuspended(UUID restaurantId, Instant now) {
        Instant timestamp = now.truncatedTo(ChronoUnit.MICROS);
        List<RestaurantSubscription> subs = subscriptions.findAllActiveOrPendingForUpdate(restaurantId);
        for (RestaurantSubscription sub : subs) {
            if (sub.isAutoRenew()) {
                sub.setAutoRenew(false);
            }
        }
        if (!subs.isEmpty()) {
            subscriptions.saveAllAndFlush(subs);
        }
        cancelPendingPaymentPurchase(restaurantId, timestamp);
    }

    @Override
    public void onRestaurantDeletionPurged(
        UUID restaurantId,
        UUID actorUserId,
        String previousPublicOrderToken,
        Instant now,
        String ip
    ) {
        Instant timestamp = now.truncatedTo(ChronoUnit.MICROS);
        List<RestaurantSubscription> subs = subscriptions.findAllActiveOrPendingForUpdate(restaurantId);
        for (RestaurantSubscription sub : subs) {
            sub.setStatus(SubscriptionStatus.CANCELLED);
            sub.setAutoRenew(false);
            if (sub.getCancelledAt() == null) {
                sub.setCancelledAt(timestamp);
            }
        }
        if (!subs.isEmpty()) {
            subscriptions.saveAllAndFlush(subs);
        }
        cancelPendingPaymentPurchase(restaurantId, timestamp);
        if (previousPublicOrderToken != null && !previousPublicOrderToken.isBlank()) {
            menuGuestAccess.invalidateRestaurantCredential(restaurantId, previousPublicOrderToken, actorUserId, timestamp, ip);
        }
        items.clearImageUrlsByRestaurantId(restaurantId);
    }

    private void cancelPendingPaymentPurchase(UUID restaurantId, Instant now) {
        purchases.findOpenForUpdate(restaurantId)
            .filter(purchase -> purchase.getStatus() == PurchaseStatus.PENDING_PAYMENT && purchase.getPaidAt() == null)
            .ifPresent(purchase -> {
                paymentAttempts.lockPending(restaurantId, purchase.getId());
                paymentAttempts.endPending(restaurantId, purchase.getId(), "CANCELLED", now);
                purchase.cancel(now, PURCHASE_CANCEL_REASON);
                purchases.flush();
            });
    }
}
