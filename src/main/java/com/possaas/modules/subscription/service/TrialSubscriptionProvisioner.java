package com.possaas.modules.subscription.service;

import com.possaas.config.OnboardingSubscriptionProperties;
import com.possaas.modules.audit.service.AuditService;
import com.possaas.modules.restaurant.application.port.OnboardingSubscriptionProvisioner;
import com.possaas.modules.subscription.domain.SubscriptionFeatureSnapshot;
import com.possaas.modules.subscription.entity.PackagePlan;
import com.possaas.modules.subscription.entity.RestaurantSubscription;
import com.possaas.modules.subscription.entity.SubscriptionStatus;
import com.possaas.modules.subscription.repository.PackagePlanRepository;
import com.possaas.modules.subscription.repository.RestaurantSubscriptionRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Automatically grants a non-renewing free trial subscription when a new restaurant completes registration.
 */
@Service
@RequiredArgsConstructor
public class TrialSubscriptionProvisioner implements OnboardingSubscriptionProvisioner {
    private final OnboardingSubscriptionProperties properties;
    private final PackagePlanRepository packageRepository;
    private final RestaurantSubscriptionRepository subscriptionRepository;
    private final FeatureSnapshotFactory snapshotFactory;
    private final AuditService auditService;
    private final Clock clock;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void provisionForNewRestaurant(UUID restaurantId, UUID ownerUserId, String ipAddress) {
        if (!properties.isEnabled()) {
            return;
        }
        String packageCode = properties.getPackageCode().trim().toUpperCase(Locale.ROOT);
        PackagePlan packagePlan = packageRepository.findByCodeAndActiveTrue(packageCode)
            .orElseThrow(() -> new IllegalStateException(
                "Onboarding subscription package is missing or inactive: " + packageCode
            ));

        Instant now = clock.instant();
        Instant endAt = now.plus(Duration.ofDays(properties.getDurationDays()));
        SubscriptionFeatureSnapshot snapshot = snapshotFactory.capture(packagePlan);

        RestaurantSubscription subscription = new RestaurantSubscription();
        subscription.setRestaurantId(restaurantId);
        subscription.setPackageId(packagePlan.getId());
        subscription.setStatus(SubscriptionStatus.ACTIVE);
        subscription.setStartAt(now);
        subscription.setEndAt(endAt);
        subscription.setActivatedAt(now);
        subscription.setAutoRenew(false);
        subscription.setPriceAmount(BigDecimal.ZERO);
        subscription.setCurrencyCode(packagePlan.getCurrencyCode());
        subscription.setFeatureSnapshot(snapshot.toMap());
        subscription = subscriptionRepository.saveAndFlush(subscription);

        Map<String, Object> audited = new LinkedHashMap<>();
        audited.put("status", SubscriptionStatus.ACTIVE.name());
        audited.put("packageCode", packagePlan.getCode());
        audited.put("trial", true);
        audited.put("durationDays", properties.getDurationDays());
        audited.put("startAt", now.toString());
        audited.put("endAt", endAt.toString());
        audited.put("featureCount", snapshot.features().size());
        auditService.record(
            restaurantId,
            ownerUserId,
            "SUBSCRIPTION_TRIAL_ACTIVATED",
            "restaurant_subscriptions",
            subscription.getId(),
            null,
            audited,
            ipAddress
        );
    }
}
