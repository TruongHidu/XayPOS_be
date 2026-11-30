package com.possaas.modules.auth.service.deletion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.possaas.common.exception.BusinessException;
import com.possaas.common.security.CurrentUser;
import com.possaas.modules.auth.entity.AccountDeletionScope;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class AccountDeletionPolicyTest {
    private final AccountDeletionPolicy policy = new AccountDeletionPolicy();

    @Test
    void resolvesSoleOwnerToRestaurantDeletion() {
        assertThat(policy.resolveScope("OWNER", 1L)).isEqualTo(AccountDeletionScope.RESTAURANT_AND_ALL_USERS);
    }

    @Test
    void resolvesNonSoleOwnerAndStaffToUserOnly() {
        assertThat(policy.resolveScope("OWNER", 2L)).isEqualTo(AccountDeletionScope.USER_ONLY);
        assertThat(policy.resolveScope("MANAGER", 1L)).isEqualTo(AccountDeletionScope.USER_ONLY);
        assertThat(policy.resolveScope("WAITER", 1L)).isEqualTo(AccountDeletionScope.USER_ONLY);
        assertThat(policy.resolveScope("KITCHEN", 1L)).isEqualTo(AccountDeletionScope.USER_ONLY);
        assertThat(policy.resolveScope("CASHIER", 1L)).isEqualTo(AccountDeletionScope.USER_ONLY);
    }

    @Test
    void rejectsSuperAdminAndTenantlessActors() {
        CurrentUser superAdmin = new CurrentUser(UUID.randomUUID(), null, "admin@example.com", "SUPER_ADMIN", Set.of());
        assertThatThrownBy(() -> policy.assertEligible(superAdmin))
            .isInstanceOf(BusinessException.class)
            .satisfies(ex -> {
                BusinessException biz = (BusinessException) ex;
                assertThat(biz.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                assertThat(biz.getCode()).isEqualTo("SUPER_ADMIN_DELETION_NOT_ALLOWED");
            });
    }

    @Test
    void requiresExplicitConfirmationOnlyForRestaurantDeletion() {
        assertThatThrownBy(() -> policy.requireConfirmation(AccountDeletionScope.RESTAURANT_AND_ALL_USERS, null))
            .isInstanceOf(BusinessException.class)
            .satisfies(ex -> {
                BusinessException biz = (BusinessException) ex;
                assertThat(biz.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(biz.getCode()).isEqualTo("RESTAURANT_DELETION_CONFIRMATION_REQUIRED");
            });

        assertThatThrownBy(() -> policy.requireConfirmation(AccountDeletionScope.RESTAURANT_AND_ALL_USERS, false))
            .isInstanceOf(BusinessException.class);

        policy.requireConfirmation(AccountDeletionScope.RESTAURANT_AND_ALL_USERS, true);
        policy.requireConfirmation(AccountDeletionScope.USER_ONLY, null);
        policy.requireConfirmation(AccountDeletionScope.USER_ONLY, false);
    }

    @Test
    void normalizesBlankReasonToNull() {
        assertThat(policy.normalizeReason(null)).isNull();
        assertThat(policy.normalizeReason("   ")).isNull();
        assertThat(policy.normalizeReason("  Closing shop  ")).isEqualTo("Closing shop");
    }
}
