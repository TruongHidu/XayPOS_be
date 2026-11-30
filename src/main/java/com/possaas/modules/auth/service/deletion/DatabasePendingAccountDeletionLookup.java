package com.possaas.modules.auth.service.deletion;

import com.possaas.modules.auth.application.port.PendingAccountDeletionLookup;
import com.possaas.modules.auth.entity.AccountDeletionStatus;
import com.possaas.modules.auth.repository.AccountDeletionRequestRepository;
import com.possaas.modules.user.application.port.PendingUserDeletionChecker;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class DatabasePendingAccountDeletionLookup implements PendingAccountDeletionLookup, PendingUserDeletionChecker {
    private final AccountDeletionRequestRepository requests;

    @Override
    @Transactional(readOnly = true)
    public Optional<PendingDeletionSummary> findActivePendingForUser(UUID userId, Instant now) {
        return requests.findByUserIdAndStatus(userId, AccountDeletionStatus.PENDING)
            .filter(request -> !request.isGraceExpiredAt(now))
            .map(request -> new PendingDeletionSummary(request.getScope(), request.getScheduledPurgeAt()));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasPendingDeletion(UUID userId) {
        return requests.existsByUserIdAndStatus(userId, AccountDeletionStatus.PENDING);
    }
}
