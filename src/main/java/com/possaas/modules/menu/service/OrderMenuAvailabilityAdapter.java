package com.possaas.modules.menu.service;

import com.possaas.common.security.CurrentUser;
import com.possaas.modules.menu.entity.AvailabilityStatus;
import com.possaas.modules.menu.entity.Item;
import com.possaas.modules.menu.entity.ItemType;
import com.possaas.modules.menu.repository.ItemRepository;
import com.possaas.modules.order.application.port.OrderMenuAvailabilityCommand;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Joins the ORDER transaction after its restaurant mutation lock. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class OrderMenuAvailabilityAdapter implements OrderMenuAvailabilityCommand {
    private final ItemRepository items;
    private final MenuItemLifecyclePolicy lifecycle;
    private final MenuAudit audit;

    @Override
    public boolean markOutOfStock(CurrentUser actor, UUID menuItemId, Instant now, String ip) {
        if (actor == null || menuItemId == null) return false;
        Item item = items.findByIdAndRestaurantIdAndItemType(menuItemId, actor.restaurantId(), ItemType.MENU_ITEM)
                .orElse(null);
        if (item == null || item.getDeletedAt() != null || !item.isActive()
                || item.getAvailabilityStatus() == AvailabilityStatus.OUT_OF_STOCK) {
            return false;
        }
        var before = audit.snapshot(item);
        lifecycle.changeAvailability(item, AvailabilityStatus.OUT_OF_STOCK);
        item.setUpdatedAt(now);
        items.saveAndFlush(item);
        audit.record(actor, "MENU_ITEM_AVAILABILITY_CHANGED", item, before, audit.snapshot(item), ip);
        return true;
    }
}
