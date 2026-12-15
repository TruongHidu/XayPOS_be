package com.possaas.modules.order.application.port;

import com.possaas.common.security.CurrentUser;
import java.time.Instant;
import java.util.UUID;

/** Synchronous internal menu availability side effect; the caller holds the restaurant mutation lock. */
public interface OrderMenuAvailabilityCommand {
    /**
     * Marks an active menu item as OUT_OF_STOCK.
     *
     * @return true if the item transitioned from AVAILABLE to OUT_OF_STOCK; false if already OUT_OF_STOCK,
     *     missing, deleted, inactive, or not a sellable menu item.
     */
    boolean markOutOfStock(CurrentUser actor, UUID menuItemId, Instant now, String ip);
}
