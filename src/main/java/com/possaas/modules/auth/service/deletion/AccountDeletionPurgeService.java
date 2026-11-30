package com.possaas.modules.auth.service.deletion;

import com.possaas.modules.auth.repository.AccountDeletionRequestRepository;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Batch orchestrator for permanently purging due account-deletion requests. */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountDeletionPurgeService {
    private final AccountDeletionRequestRepository deletionRequests;
    private final AccountDeletionItemPurger itemPurger;
    private final Clock clock;

    public int purgeDueBatch(int batchSize) {
        int limit = Math.max(1, batchSize);
        List<UUID> dueIds = deletionRequests.findDuePendingIds(clock.instant(), limit);
        int purged = 0;
        for (UUID id : dueIds) {
            try {
                if (itemPurger.purgeOne(id)) {
                    purged++;
                }
            } catch (RuntimeException failure) {
                log.error("Failed to purge account deletion request {}: {}", id, failure.getMessage(), failure);
            }
        }
        return purged;
    }
}
