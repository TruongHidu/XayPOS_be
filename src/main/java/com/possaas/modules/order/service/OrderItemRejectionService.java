package com.possaas.modules.order.service;

import com.possaas.common.exception.ConflictException;
import com.possaas.common.exception.ResourceNotFoundException;
import com.possaas.common.security.CurrentTenantProvider;
import com.possaas.common.security.CurrentUserProvider;
import com.possaas.modules.order.application.port.OrderMenuAvailabilityCommand;
import com.possaas.modules.order.dto.OrderRequests;
import com.possaas.modules.order.dto.OrderResponse;
import com.possaas.modules.order.entity.OrderItemStatus;
import com.possaas.modules.order.entity.OrderStatus;
import com.possaas.modules.order.event.OrderChanged.Change;
import com.possaas.modules.order.repository.OrderItemRepository;
import com.possaas.modules.order.repository.OrderRepository;
import com.possaas.modules.restaurant.repository.RestaurantRepository;
import com.possaas.modules.subscription.application.port.FeatureAccessChecker;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OrderItemRejectionService {
    private final CurrentTenantProvider tenants;
    private final CurrentUserProvider users;
    private final RestaurantRepository restaurants;
    private final FeatureAccessChecker features;
    private final OrderRepository orders;
    private final OrderItemRepository items;
    private final OrderItemTransitionPolicy transitionPolicy;
    private final OrderLifecyclePolicy lifecycle;
    private final OrderServingStatusPolicy servingStatus;
    private final OrderMoneyCalculator money;
    private final OrderInventoryAllocationOperation inventory;
    private final OrderMenuAvailabilityCommand menuAvailability;
    private final OrderHistory history;
    private final OrderAudit audit;
    private final OrderEventPublisher events;
    private final OrderResponseMapper mapper;
    private final Clock clock;

    @Transactional
    public OrderResponse reject(UUID orderId, UUID lineId, OrderRequests.RejectItem request, String ip) {
        var tenant = tenants.getRequiredRestaurantId();
        restaurants.findByIdForUpdate(tenant).orElseThrow(() ->
                new ResourceNotFoundException("RESTAURANT_NOT_FOUND", "Restaurant not found"));
        var actor = users.getRequired();
        if (!actor.hasPermission("KITCHEN_REJECT_ITEM")) {
            throw new AccessDeniedException("Required kitchen rejection permission is missing");
        }
        features.requireFeature(tenant, "KITCHEN_DISPLAY");
        if (request.shouldMarkOutOfStock()) {
            if (!actor.hasPermission("MENU_AVAILABILITY_UPDATE")) {
                throw new AccessDeniedException("Required menu availability permission is missing");
            }
            features.requireFeature(tenant, "MENU_MANAGEMENT");
        }
        var order = orders.findByIdAndRestaurantId(orderId, tenant).orElseThrow(() ->
                new ResourceNotFoundException("ORDER_NOT_FOUND", "Order not found"));
        var lines = items.findAllByRestaurantIdAndOrderIdOrderByLineNumberAsc(tenant, orderId);
        var line = lines.stream().filter(l -> l.getId().equals(lineId)).findFirst().orElseThrow(() ->
                new ResourceNotFoundException("ORDER_ITEM_NOT_FOUND", "Order item not found"));
        if (order.getConfirmedAt() == null) {
            throw new ConflictException("INVALID_ORDER_ITEM_TRANSITION", "Order is not being served");
        }
        inventory.validate(order, lines);
        if (line.getStatus() == OrderItemStatus.CANCELLED) {
            return mapper.detail(order, lines);
        }
        transitionPolicy.requireSubmitted(order);
        lifecycle.requireUnpaid(order);
        lifecycle.requireCancellableLine(line);
        boolean consumed = inventory.isConsumed(order, line);
        lifecycle.requireConsumedCookingCancellationPermission(line, consumed, actor);
        lifecycle.requireVersion(order, request.expectedOrderVersion());

        var before = audit.snapshot(order, lines);
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var previousStatus = line.getStatus();
        String reason = request.reason().trim();

        if (previousStatus == OrderItemStatus.PENDING) {
            inventory.release(order, List.of(line), actor, now, ip);
        }
        line.setStatus(OrderItemStatus.CANCELLED);
        line.setCancelReason(reason);
        line.setUpdatedAt(now);

        boolean cancelledOrder = lines.stream().allMatch(l -> l.getStatus() == OrderItemStatus.CANCELLED);
        if (cancelledOrder) {
            order.setStatus(OrderStatus.CANCELLED);
            order.setCancelledAt(now);
            order.setCancelReason(reason);
        } else {
            order.setStatus(servingStatus.aggregate(order, lines));
        }

        money.recalculate(order, lines);
        order.changed(now);
        items.saveAll(lines);
        orders.saveAndFlush(order);

        boolean markedOutOfStock = request.shouldMarkOutOfStock()
                && menuAvailability.markOutOfStock(actor, line.getItemId(), now, ip);

        history.cancelled(order, line, previousStatus, actor.userId(), reason, now);
        var metadata = new LinkedHashMap<String, Object>();
        metadata.put("rejectedOrderItemId", line.getId());
        metadata.put("fromStatus", previousStatus.name());
        metadata.put("inventoryConsumed", consumed);
        metadata.put("markedOutOfStock", markedOutOfStock);
        metadata.put("reason", reason);
        audit.record(actor, "KITCHEN_ITEM_REJECTED", order, before, lines, metadata, ip);
        if (cancelledOrder) {
            audit.record(actor, "ORDER_CANCELLED", order, before, lines, ip);
        }
        orders.flush();

        var changes = cancelledOrder
                ? Set.of(Change.ITEM_REJECTED, Change.ITEM_CANCELLED, Change.CANCELLED)
                : Set.of(Change.ITEM_REJECTED, Change.ITEM_CANCELLED);
        events.publish(order, changes, List.of(line), List.of());
        return mapper.detail(order, lines);
    }
}
