package com.possaas.modules.auth.service.deletion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.possaas.modules.auth.entity.AccountDeletionRequest;
import com.possaas.modules.auth.entity.AccountDeletionStatus;
import com.possaas.modules.auth.repository.AccountDeletionRequestRepository;
import com.possaas.modules.user.entity.User;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuthBackedStaffAccountPurgerTest {
    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");

    @Test
    void anonymizesUserAndCompletesPendingSelfDeletionRequest() {
        UserAnonymizer anonymizer = mock(UserAnonymizer.class);
        AccountDeletionRequestRepository requests = mock(AccountDeletionRequestRepository.class);

        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);

        AccountDeletionRequest pending = new AccountDeletionRequest();
        pending.setId(UUID.randomUUID());
        pending.setUserId(userId);
        pending.setStatus(AccountDeletionStatus.PENDING);

        when(requests.findPendingByUserIdForUpdate(userId)).thenReturn(Optional.of(pending));

        AuthBackedStaffAccountPurger purger = new AuthBackedStaffAccountPurger(anonymizer, requests);
        purger.purge(user, NOW);

        verify(anonymizer).anonymize(user, NOW);
        assertThat(pending.getStatus()).isEqualTo(AccountDeletionStatus.COMPLETED);
        assertThat(pending.getCompletedAt()).isEqualTo(NOW);
        verify(requests).saveAndFlush(pending);
    }

    @Test
    void anonymizesUserCleanlyWhenNoPendingSelfDeletionExists() {
        UserAnonymizer anonymizer = mock(UserAnonymizer.class);
        AccountDeletionRequestRepository requests = mock(AccountDeletionRequestRepository.class);

        UUID userId = UUID.randomUUID();
        User user = new User();
        user.setId(userId);

        when(requests.findPendingByUserIdForUpdate(userId)).thenReturn(Optional.empty());

        AuthBackedStaffAccountPurger purger = new AuthBackedStaffAccountPurger(anonymizer, requests);
        purger.purge(user, NOW);

        verify(anonymizer).anonymize(user, NOW);
        verify(requests, never()).saveAndFlush(any());
    }
}
