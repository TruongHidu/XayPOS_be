package com.possaas.modules.auth.service.deletion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.possaas.infrastructure.storage.CloudinaryProperties;
import com.possaas.infrastructure.storage.CloudinaryRestaurantMediaPurger;
import com.possaas.modules.auth.entity.AccountDeletionRequest;
import com.possaas.modules.auth.entity.AccountDeletionScope;
import com.possaas.modules.auth.entity.AccountDeletionStatus;
import com.possaas.modules.auth.repository.AccountDeletionRequestRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountDeletionPurgeServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-30T00:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void purgeDueBatchIsolatesFailuresAcrossItems() {
        AccountDeletionRequestRepository repository = mock(AccountDeletionRequestRepository.class);
        AccountDeletionItemPurger itemPurger = mock(AccountDeletionItemPurger.class);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID third = UUID.randomUUID();

        when(repository.findDuePendingIds(NOW, 50)).thenReturn(List.of(first, second, third));
        when(itemPurger.purgeOne(first)).thenReturn(true);
        doThrow(new IllegalStateException("Transient failure")).when(itemPurger).purgeOne(second);
        when(itemPurger.purgeOne(third)).thenReturn(true);

        AccountDeletionPurgeService service = new AccountDeletionPurgeService(repository, itemPurger, FIXED_CLOCK);
        int count = service.purgeDueBatch(50);

        assertThat(count).isEqualTo(2);
        verify(itemPurger).purgeOne(first);
        verify(itemPurger).purgeOne(second);
        verify(itemPurger).purgeOne(third);
    }

    @Test
    void itemPurgerIsIdempotentAndSkipsNotYetDueRequests() {
        AccountDeletionRequestRepository repository = mock(AccountDeletionRequestRepository.class);
        AccountDeletionScopeHandler handler = mock(AccountDeletionScopeHandler.class);
        when(handler.supports(AccountDeletionScope.USER_ONLY)).thenReturn(true);

        AccountDeletionItemPurger purger = new AccountDeletionItemPurger(repository, List.of(handler), FIXED_CLOCK);

        UUID alreadyPurgedId = UUID.randomUUID();
        when(repository.lockPendingForPurge(alreadyPurgedId)).thenReturn(Optional.empty());
        assertThat(purger.purgeOne(alreadyPurgedId)).isFalse();

        UUID futureId = UUID.randomUUID();
        AccountDeletionRequest future = new AccountDeletionRequest();
        future.setId(futureId);
        future.setScope(AccountDeletionScope.USER_ONLY);
        future.setStatus(AccountDeletionStatus.PENDING);
        future.setScheduledPurgeAt(NOW.plusSeconds(60));
        when(repository.lockPendingForPurge(futureId)).thenReturn(Optional.of(future));
        assertThat(purger.purgeOne(futureId)).isFalse();
        verify(handler, never()).purge(any(), any(), any());

        UUID dueId = UUID.randomUUID();
        AccountDeletionRequest due = new AccountDeletionRequest();
        due.setId(dueId);
        due.setScope(AccountDeletionScope.USER_ONLY);
        due.setStatus(AccountDeletionStatus.PENDING);
        due.setScheduledPurgeAt(NOW.minusSeconds(1));
        when(repository.lockPendingForPurge(dueId)).thenReturn(Optional.of(due));
        assertThat(purger.purgeOne(dueId)).isTrue();
        assertThat(due.getStatus()).isEqualTo(AccountDeletionStatus.COMPLETED);
        assertThat(due.getCompletedAt()).isEqualTo(NOW);
        verify(handler).purge(eq(due), eq(NOW), eq(null));
    }

    @Test
    void cloudinaryMediaPurgerIsNoOpWhenUnconfigured() {
        CloudinaryProperties unconfigured = new CloudinaryProperties();
        CloudinaryRestaurantMediaPurger purger = new CloudinaryRestaurantMediaPurger(unconfigured);
        assertThatCode(() -> purger.purgeRestaurantMenuImages(UUID.randomUUID())).doesNotThrowAnyException();
    }
}
