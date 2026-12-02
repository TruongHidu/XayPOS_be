package com.possaas.modules.subscription.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.possaas.config.OnboardingSubscriptionProperties;
import com.possaas.modules.audit.service.AuditService;
import com.possaas.modules.subscription.domain.SubscriptionFeatureSnapshot;
import com.possaas.modules.subscription.domain.SubscriptionFeatureSnapshot.FeatureGrant;
import com.possaas.modules.subscription.entity.PackagePlan;
import com.possaas.modules.subscription.entity.RestaurantSubscription;
import com.possaas.modules.subscription.entity.SubscriptionStatus;
import com.possaas.modules.subscription.repository.PackagePlanRepository;
import com.possaas.modules.subscription.repository.RestaurantSubscriptionRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TrialSubscriptionProvisionerTest {
    private static final Instant FIXED_NOW = Instant.parse("2026-10-01T08:00:00Z");

    private OnboardingSubscriptionProperties properties;
    private PackagePlanRepository packageRepository;
    private RestaurantSubscriptionRepository subscriptionRepository;
    private FeatureSnapshotFactory snapshotFactory;
    private AuditService auditService;
    private Clock clock;
    private TrialSubscriptionProvisioner provisioner;

    @BeforeEach
    void setUp() {
        properties = new OnboardingSubscriptionProperties();
        properties.setEnabled(true);
        properties.setPackageCode("TRIAL");
        properties.setDurationDays(35);
        packageRepository = mock(PackagePlanRepository.class);
        subscriptionRepository = mock(RestaurantSubscriptionRepository.class);
        snapshotFactory = mock(FeatureSnapshotFactory.class);
        auditService = mock(AuditService.class);
        clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        provisioner = new TrialSubscriptionProvisioner(
            properties, packageRepository, subscriptionRepository, snapshotFactory, auditService, clock
        );
    }

    @Test
    void doesNothingWhenDisabled() {
        properties.setEnabled(false);

        provisioner.provisionForNewRestaurant(UUID.randomUUID(), UUID.randomUUID(), "127.0.0.1");

        verifyNoInteractions(packageRepository, subscriptionRepository, snapshotFactory, auditService);
    }

    @Test
    void provisions35DayNonRenewingZeroPriceActiveTrialWithMaxSixStaffAndAuditLog() {
        UUID restaurantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID packageId = UUID.randomUUID();
        UUID subscriptionId = UUID.randomUUID();

        PackagePlan trialPlan = new PackagePlan();
        trialPlan.setId(packageId);
        trialPlan.setCode("TRIAL");
        trialPlan.setName("Dùng thử");
        trialPlan.setPriceAmount(BigDecimal.ZERO);
        trialPlan.setCurrencyCode("VND");
        trialPlan.setBillingCycleMonths((short) 1);
        trialPlan.setActive(true);
        trialPlan.setPurchasable(false);
        trialPlan.setMaxStaff(6L);

        SubscriptionFeatureSnapshot snapshot = new SubscriptionFeatureSnapshot(
            2,
            "TRIAL",
            List.of(
                new FeatureGrant("MENU_MANAGEMENT", Map.of()),
                new FeatureGrant("INVENTORY_MANAGEMENT", Map.of())
            ),
            FIXED_NOW,
            6L
        );

        when(packageRepository.findByCodeAndActiveTrue("TRIAL")).thenReturn(Optional.of(trialPlan));
        when(snapshotFactory.capture(trialPlan)).thenReturn(snapshot);
        when(subscriptionRepository.saveAndFlush(any(RestaurantSubscription.class))).thenAnswer(inv -> {
            RestaurantSubscription saved = inv.getArgument(0);
            saved.setId(subscriptionId);
            return saved;
        });

        provisioner.provisionForNewRestaurant(restaurantId, ownerId, "203.0.113.10");

        ArgumentCaptor<RestaurantSubscription> subCaptor = ArgumentCaptor.forClass(RestaurantSubscription.class);
        verify(subscriptionRepository).saveAndFlush(subCaptor.capture());
        RestaurantSubscription saved = subCaptor.getValue();

        assertThat(saved.getRestaurantId()).isEqualTo(restaurantId);
        assertThat(saved.getPackageId()).isEqualTo(packageId);
        assertThat(saved.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
        assertThat(saved.getStartAt()).isEqualTo(FIXED_NOW);
        assertThat(saved.getActivatedAt()).isEqualTo(FIXED_NOW);
        assertThat(saved.getEndAt()).isEqualTo(FIXED_NOW.plus(Duration.ofDays(35)));
        assertThat(saved.isAutoRenew()).isFalse();
        assertThat(saved.getPriceAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(saved.getCurrencyCode()).isEqualTo("VND");

        SubscriptionFeatureSnapshot parsed = SubscriptionFeatureSnapshot.fromMap(saved.getFeatureSnapshot());
        assertThat(parsed.schemaVersion()).isEqualTo(2);
        assertThat(parsed.packageCode()).isEqualTo("TRIAL");
        assertThat(parsed.effectiveMaxStaff()).isEqualTo(6L);
        assertThat(parsed.contains("MENU_MANAGEMENT")).isTrue();
        assertThat(parsed.contains("INVENTORY_MANAGEMENT")).isTrue();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> auditCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditService).record(
            eq(restaurantId),
            eq(ownerId),
            eq("SUBSCRIPTION_TRIAL_ACTIVATED"),
            eq("restaurant_subscriptions"),
            eq(subscriptionId),
            isNull(),
            auditCaptor.capture(),
            eq("203.0.113.10")
        );
        assertThat(auditCaptor.getValue())
            .containsEntry("status", "ACTIVE")
            .containsEntry("packageCode", "TRIAL")
            .containsEntry("trial", true)
            .containsEntry("durationDays", 35)
            .containsEntry("featureCount", 2);
    }

    @Test
    void throwsWhenConfiguredTrialPackageIsMissingOrInactive() {
        when(packageRepository.findByCodeAndActiveTrue("TRIAL")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> provisioner.provisionForNewRestaurant(UUID.randomUUID(), UUID.randomUUID(), "127.0.0.1"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("TRIAL");

        verify(subscriptionRepository, never()).saveAndFlush(any());
        verifyNoInteractions(auditService);
    }

    @Test
    void propertiesFailFastWhenEnabledWithInvalidSettings() {
        OnboardingSubscriptionProperties blankCode = new OnboardingSubscriptionProperties();
        blankCode.setEnabled(true);
        blankCode.setPackageCode("   ");
        blankCode.setDurationDays(35);
        assertThatThrownBy(blankCode::afterPropertiesSet)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("package-code");

        OnboardingSubscriptionProperties nonPositiveDays = new OnboardingSubscriptionProperties();
        nonPositiveDays.setEnabled(true);
        nonPositiveDays.setPackageCode("TRIAL");
        nonPositiveDays.setDurationDays(0);
        assertThatThrownBy(nonPositiveDays::afterPropertiesSet)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("duration-days");

        OnboardingSubscriptionProperties disabled = new OnboardingSubscriptionProperties();
        disabled.setEnabled(false);
        disabled.setPackageCode("");
        disabled.setDurationDays(0);
        disabled.afterPropertiesSet();
    }
}
