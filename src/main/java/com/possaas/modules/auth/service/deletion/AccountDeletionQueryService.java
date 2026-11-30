package com.possaas.modules.auth.service.deletion;

import com.possaas.common.exception.ResourceNotFoundException;
import com.possaas.common.security.CurrentUser;
import com.possaas.config.AccountDeletionProperties;
import com.possaas.modules.auth.application.port.AccountDeletionImpactReader;
import com.possaas.modules.auth.dto.AccountDeletionPreviewResponse;
import com.possaas.modules.auth.entity.AccountDeletionScope;
import com.possaas.modules.authorization.entity.Role;
import com.possaas.modules.authorization.repository.RoleRepository;
import com.possaas.modules.user.entity.User;
import com.possaas.modules.user.repository.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AccountDeletionQueryService {
    private final AccountDeletionPolicy policy;
    private final AccountDeletionProperties properties;
    private final UserRepository users;
    private final RoleRepository roles;
    private final AccountDeletionImpactReader impactReader;
    private final Clock clock;

    @Transactional(readOnly = true)
    public AccountDeletionPreviewResponse preview(CurrentUser actor) {
        policy.assertEligible(actor);
        User user = users.findByIdAndRestaurantIdAndDeletedAtIsNull(actor.userId(), actor.restaurantId())
            .orElseThrow(() -> new ResourceNotFoundException("USER_NOT_FOUND", "User not found"));
        Role role = roles.findById(user.getRoleId())
            .orElseThrow(() -> new ResourceNotFoundException("ROLE_NOT_FOUND", "User role not found"));
        policy.assertEligibleRole(role.getCode(), user.getRestaurantId());

        long ownerCount = users.countOwners(user.getRestaurantId());
        AccountDeletionScope scope = policy.resolveScope(role.getCode(), ownerCount);
        boolean deletesRestaurant = scope == AccountDeletionScope.RESTAURANT_AND_ALL_USERS;

        Instant now = clock.instant();
        Duration gracePeriod = properties.getGracePeriod();
        Instant scheduledPreview = now.plus(gracePeriod);

        if (!deletesRestaurant) {
            return new AccountDeletionPreviewResponse(
                role.getCode(),
                scope,
                gracePeriod.toDays(),
                scheduledPreview,
                false,
                false,
                0L,
                false,
                null,
                0L,
                0L
            );
        }

        AccountDeletionImpactReader.AccountDeletionImpact impact = impactReader.read(user.getRestaurantId(), now);
        return new AccountDeletionPreviewResponse(
            role.getCode(),
            scope,
            gracePeriod.toDays(),
            scheduledPreview,
            true,
            true,
            impact.activeStaffCount(),
            impact.hasActiveSubscription(),
            impact.subscriptionEndAt(),
            impact.pendingPurchaseCount(),
            impact.openTableSessionCount()
        );
    }
}
