package com.possaas.modules.auth.jobs;

import com.possaas.modules.auth.service.PendingRegistrationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Deletes sign-ups that were never confirmed in time and completed ones older than a day. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
    name = "app.jobs.pending-registration-cleanup.enabled",
    havingValue = "true",
    matchIfMissing = true
)
public class PendingRegistrationCleanupJob {
    private final PendingRegistrationService pendingRegistrations;

    @Scheduled(
        fixedDelayString = "${app.jobs.pending-registration-cleanup.fixed-delay:PT1H}",
        initialDelayString = "${app.jobs.pending-registration-cleanup.initial-delay:PT5M}"
    )
    public void run() {
        int removed = pendingRegistrations.purgeStale();
        if (removed > 0) log.info("Removed {} stale pending registrations", removed);
    }
}
