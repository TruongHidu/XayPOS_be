package com.possaas.modules.auth.service.deletion;

import com.possaas.modules.auth.entity.AccountDeletionRequest;
import com.possaas.modules.auth.entity.AccountDeletionScope;
import com.possaas.modules.auth.repository.AccountDeletionRequestRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Purges one due deletion request in its own isolated transaction so one failure never rolls back a batch. */
@Service
@RequiredArgsConstructor
public class AccountDeletionItemPurger {
    private final AccountDeletionRequestRepository deletionRequests;
    private final List<AccountDeletionScopeHandler> scopeHandlers;
    private final Clock clock;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean purgeOne(UUID requestId) {
        AccountDeletionRequest request = deletionRequests.lockPendingForPurge(requestId).orElse(null);
        if (request == null) {
            return false;
        }
        Instant now = clock.instant();
        if (!request.isGraceExpiredAt(now)) {
            return false;
        }

        handlerFor(request.getScope()).purge(request, now, null);
        request.markCompleted(now);
        deletionRequests.saveAndFlush(request);
        return true;
    }

    private AccountDeletionScopeHandler handlerFor(AccountDeletionScope scope) {
        return scopeHandlers.stream()
            .filter(handler -> handler.supports(scope))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("No AccountDeletionScopeHandler registered for " + scope));
    }
}
