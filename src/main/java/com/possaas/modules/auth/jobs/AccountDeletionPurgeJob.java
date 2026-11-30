package com.possaas.modules.auth.jobs;

import com.possaas.modules.auth.service.deletion.AccountDeletionPurgeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Permanently purges account-deletion requests whose grace period has elapsed. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
    name = "app.jobs.account-deletion-purge.enabled",
    havingValue = "true",
    matchIfMissing = true
)
public class AccountDeletionPurgeJob {
    private final AccountDeletionPurgeService purgeService;

    @Value("${app.jobs.account-deletion-purge.batch-size:50}")
    private int batchSize = 50;

    @Scheduled(
        fixedDelayString = "${app.jobs.account-deletion-purge.fixed-delay:PT15M}",
        initialDelayString = "${app.jobs.account-deletion-purge.initial-delay:PT2M}"
    )
    public void run() {
        int purged = purgeService.purgeDueBatch(batchSize);
        if (purged > 0) {
            log.info("Permanently purged {} due account deletion requests", purged);
        }
    }
}
