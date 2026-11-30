package com.possaas.modules.auth.service.deletion;

import com.possaas.infrastructure.storage.RestaurantMediaPurger;
import java.util.concurrent.RejectedExecutionException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Triggers best-effort Cloudinary cleanup only after the restaurant purge transaction has committed. */
@Slf4j
@Component
public class RestaurantMediaPurgeDispatcher {
    private final RestaurantMediaPurger purger;
    private final TaskExecutor executor;

    public RestaurantMediaPurgeDispatcher(
        RestaurantMediaPurger purger,
        @Qualifier("mailDispatchExecutor") TaskExecutor executor
    ) {
        this.purger = purger;
        this.executor = executor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = false)
    public void dispatch(RestaurantMediaPurgeRequested event) {
        try {
            executor.execute(() -> purge(event));
        } catch (RejectedExecutionException full) {
            log.warn("Media purge task queued fallback on caller thread for restaurant {}", event.restaurantId());
            purge(event);
        }
    }

    private void purge(RestaurantMediaPurgeRequested event) {
        try {
            purger.purgeRestaurantMenuImages(event.restaurantId());
        } catch (RuntimeException failure) {
            log.warn("Media purge failed for restaurant {}: {}", event.restaurantId(), failure.getMessage());
        }
    }
}
