package com.possaas.modules.auth.service.deletion;

import com.possaas.common.exception.BusinessException;
import com.possaas.modules.audit.service.AuditService;
import com.possaas.modules.auth.application.port.RestaurantDeletionLifecyclePort;
import com.possaas.modules.auth.entity.AccountDeletionRequest;
import com.possaas.modules.auth.entity.AccountDeletionScope;
import com.possaas.modules.auth.repository.AccountDeletionRequestRepository;
import com.possaas.modules.auth.repository.AuthRefreshTokenRepository;
import com.possaas.modules.restaurant.application.port.RestaurantSessionRevoker;
import com.possaas.modules.restaurant.entity.QrOrderingSettings;
import com.possaas.modules.restaurant.entity.Restaurant;
import com.possaas.modules.restaurant.entity.RestaurantStatus;
import com.possaas.modules.restaurant.repository.RestaurantRepository;
import com.possaas.modules.user.entity.User;
import com.possaas.modules.user.repository.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Handles grace-period suspension, restoration, and permanent purge for a sole owner and their entire tenant. */
@Component
@RequiredArgsConstructor
public class RestaurantAccountDeletionHandler implements AccountDeletionScopeHandler {
    private final RestaurantRepository restaurants;
    private final UserRepository users;
    private final AccountDeletionRequestRepository deletionRequests;
    private final AuthRefreshTokenRepository refreshTokens;
    private final RestaurantSessionRevoker restaurantSessionRevoker;
    private final RestaurantDeletionLifecyclePort restaurantLifecycle;
    private final UserAnonymizer anonymizer;
    private final ApplicationEventPublisher events;
    private final AuditService audit;

    @Override
    public boolean supports(AccountDeletionScope scope) {
        return scope == AccountDeletionScope.RESTAURANT_AND_ALL_USERS;
    }

    @Override
    public void suspend(AccountDeletionRequest request, User user, Restaurant restaurant, Instant now) {
        user.setActive(false);
        users.saveAndFlush(user);

        // Keep publicOrderToken intact during grace period so printed QR codes keep working if restored;
        // PublicRestaurantMenuResolver already blocks access while status != ACTIVE.
        restaurant.setStatus(RestaurantStatus.INACTIVE);
        restaurants.saveAndFlush(restaurant);

        restaurantLifecycle.onRestaurantDeletionSuspended(restaurant.getId(), now);
        restaurantSessionRevoker.revokeAllActiveForRestaurant(restaurant.getId());
    }

    @Override
    public void restore(AccountDeletionRequest request, User user, Restaurant restaurant, String roleCode, Instant now) {
        if (restaurant == null || restaurant.getDeletedAt() != null) {
            throw new BusinessException(
                HttpStatus.CONFLICT,
                "RESTAURANT_UNAVAILABLE",
                "Restaurant is no longer available and cannot be restored"
            );
        }
        user.setActive(request.isPreviousUserActive());
        users.saveAndFlush(user);

        // Preserve any administrative SUSPENDED override while restoring pre-deletion status when still INACTIVE.
        if (restaurant.getStatus() == RestaurantStatus.INACTIVE && request.getPreviousRestaurantStatus() != null) {
            restaurant.setStatus(request.getPreviousRestaurantStatus());
            restaurants.saveAndFlush(restaurant);
        }
    }

    @Override
    public void purge(AccountDeletionRequest request, Instant now, String ipAddress) {
        Restaurant restaurant = restaurants.findByIdForUpdate(request.getRestaurantId()).orElse(null);
        String previousPublicOrderToken = null;
        if (restaurant != null) {
            previousPublicOrderToken = restaurant.getPublicOrderToken();
            restaurant.setDeletedAt(now);
            restaurant.setStatus(RestaurantStatus.INACTIVE);
            restaurant.setLegalName(null);
            restaurant.setPhone(null);
            restaurant.setAddress(null);
            restaurant.changeTransferAccount(null);
            restaurant.changeQrOrdering(new QrOrderingSettings(false, false));
            restaurant.setPublicOrderToken(null);
            restaurants.saveAndFlush(restaurant);
        }

        restaurantLifecycle.onRestaurantDeletionPurged(
            request.getRestaurantId(),
            request.getUserId(),
            previousPublicOrderToken,
            now,
            ipAddress
        );

        List<User> tenantUsers = users.findAllTenantUsersForUpdate(request.getRestaurantId());
        for (User tenantUser : tenantUsers) {
            anonymizer.anonymize(tenantUser, now);
        }
        refreshTokens.deleteByRestaurantId(request.getRestaurantId());
        deletionRequests.completeOtherPendingForRestaurant(request.getRestaurantId(), request.getId(), now);

        events.publishEvent(new RestaurantMediaPurgeRequested(request.getRestaurantId()));

        audit.record(
            request.getRestaurantId(),
            null,
            "RESTAURANT_DELETION_PURGED",
            "restaurants",
            request.getRestaurantId(),
            null,
            Map.of(
                "requestId", request.getId().toString(),
                "scope", request.getScope().name(),
                "anonymizedUserCount", tenantUsers.size()
            ),
            ipAddress
        );
    }
}
