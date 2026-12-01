package com.possaas.modules.auth.service.deletion;

import com.possaas.modules.auth.repository.AccountDeletionRequestRepository;
import com.possaas.modules.user.application.port.StaffAccountPurger;
import com.possaas.modules.user.entity.User;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Auth-module adapter implementing {@link StaffAccountPurger}: reuses {@link UserAnonymizer} as the single source of
 * truth for PII scrubbing and closes any pending self-deletion request for the deleted staff member.
 */
@Component
@RequiredArgsConstructor
public class AuthBackedStaffAccountPurger implements StaffAccountPurger {
    private final UserAnonymizer anonymizer;
    private final AccountDeletionRequestRepository deletionRequests;

    @Override
    public void purge(User user, Instant now) {
        anonymizer.anonymize(user, now);
        deletionRequests.findPendingByUserIdForUpdate(user.getId())
            .ifPresent(pending -> {
                pending.markCompleted(now);
                deletionRequests.saveAndFlush(pending);
            });
    }
}
