package com.possaas.modules.inventory.service;

import com.possaas.common.exception.BusinessException;
import com.possaas.common.exception.ConflictException;
import com.possaas.common.exception.ResourceNotFoundException;
import com.possaas.common.security.CurrentUser;
import com.possaas.modules.inventory.application.port.IngredientReferenceCostWriter;
import com.possaas.modules.inventory.application.port.TrackedIngredientCatalog;
import com.possaas.modules.inventory.dto.StockDocumentDetailResponse;
import com.possaas.modules.inventory.dto.StockDocumentRequests;
import com.possaas.modules.inventory.entity.StockDocument;
import com.possaas.modules.inventory.entity.StockDocumentItem;
import com.possaas.modules.inventory.entity.StockDocumentStatus;
import com.possaas.modules.inventory.entity.StockDocumentType;
import com.possaas.modules.inventory.repository.StockDocumentItemRepository;
import com.possaas.modules.inventory.repository.StockDocumentRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class StockDocumentCommandService {
    private final StockDocumentAccessService access;
    private final com.possaas.modules.restaurant.repository.RestaurantRepository restaurants;
    private final InventoryAccessService inventoryAccess;
    private final StockDocumentRepository documents;
    private final StockDocumentItemRepository items;
    private final TrackedIngredientCatalog ingredients;
    private final IngredientReferenceCostWriter referenceCosts;
    private final StockDocumentLifecyclePolicy lifecycle;
    private final StockDocumentPermissionPolicy permissions;
    private final StockDocumentValidationPolicy validation;
    private final StockDocumentCodeGenerator codes;
    private final StockDocumentRequestHasher hasher;
    private final StockDocumentItemFactory itemFactory;
    private final StockPostingService posting;
    private final StockDocumentResponseMapper mapper;
    private final InventoryAudit audit;
    private final Clock clock;

    public StockDocumentDetailResponse create(String idempotencyHeader, StockDocumentRequests.Create request,
            String ipAddress) {
        CurrentUser actor = access.mutationActor();
        permissions.require(actor, request.documentType());
        String key = validation.publicDocumentKey(idempotencyHeader);
        String hash = hasher.hash(request);
        var replay = documents.findByRestaurantIdAndIdempotencyKey(actor.restaurantId(), key);
        if (replay.isPresent()) {
            StockDocument existing = replay.orElseThrow();
            if (!existing.getCreationRequestHash().equals(hash))
                throw new ConflictException("IDEMPOTENCY_KEY_REUSED", "Idempotency-Key was used for another request");
            return response(existing);
        }
        var warehouse = inventoryAccess.warehouse(actor.restaurantId(), request.warehouseId());
        requireActiveWarehouse(warehouse.isActive());
        ensureDistinct(request.safeItems().stream().map(StockDocumentRequests.Line::stockItemId).toList());
        StockDocument document = new StockDocument();
        document.initialize(actor.restaurantId(), warehouse.getId(), codes.generate(request.documentType()),
                request.documentType(), key, hash, validation.note(request.note()), actor.userId(), clock.instant());
        if (request.documentType() == com.possaas.modules.inventory.entity.StockDocumentType.RECEIPT) {
            var restaurant = restaurants.findByIdAndDeletedAtIsNull(actor.restaurantId())
                    .orElseThrow(() -> new ResourceNotFoundException("RESTAURANT_NOT_FOUND", "Restaurant not found"));
            try { document.captureReceiptCurrency(restaurant.getCurrencyCode()); }
            catch (IllegalArgumentException | NullPointerException failure) {
                throw new ConflictException("INVALID_STOCK_RECEIPT_CURRENCY", "Restaurant currency is invalid");
            }
        }
        documents.saveAndFlush(document);

        if (!request.safeItems().isEmpty()) {
            var snapshots = ingredients.requireTrackedBatch(actor.restaurantId(),
                    request.safeItems().stream().map(StockDocumentRequests.Line::stockItemId).toList());
            Map<UUID, IngredientReferenceCostWriter.ReferenceCost> defaultCosts =
                    request.documentType() == StockDocumentType.RECEIPT
                            ? Map.of()
                            : loadDefaultCosts(actor.restaurantId(), request.safeItems().stream()
                                    .filter(line -> line.unitCost() == null)
                                    .map(StockDocumentRequests.Line::stockItemId).toList());
            List<StockDocumentItem> created = request.safeItems().stream().map(line -> itemFactory.create(document,
                    requireLegacy(line.ingredientId(), snapshots.get(line.stockItemId())), line.quantity(),
                    resolvedUnitCost(document.getDocumentType(), line.unitCost(), defaultCosts.get(line.stockItemId())),
                    line.zeroCostAllowed(), line.adjustmentDirection(), line.note())).toList();
            items.saveAllAndFlush(created);
            recalculate(document, created);
        }
        documents.saveAndFlush(document);
        audit.document(actor, "STOCK_DOCUMENT_CREATED", document, null, audit.document(document), ipAddress);
        return response(document);
    }

    public StockDocumentDetailResponse update(UUID documentId, StockDocumentRequests.Update request,
            String ipAddress) {
        CurrentUser actor = access.mutationActor();
        StockDocument document = access.documentForUpdate(actor.restaurantId(), documentId);
        permissions.require(actor, document.getDocumentType());
        lifecycle.requireManual(document);
        lifecycle.requireDraft(document);
        lifecycle.requireVersion(document, request.expectedVersion());
        String note = validation.note(request.note());
        if (Objects.equals(document.getNote(), note)) return response(document);
        Map<String, Object> before = audit.document(document);
        document.updateNote(note, clock.instant());
        documents.saveAndFlush(document);
        audit.document(actor, "STOCK_DOCUMENT_UPDATED", document, before, audit.document(document), ipAddress);
        return response(document);
    }

    public StockDocumentDetailResponse addItem(UUID documentId, StockDocumentRequests.AddItem request,
            String ipAddress) {
        CurrentUser actor = access.mutationActor();
        StockDocument document = mutable(actor, documentId, request.expectedVersion());
        validation.requireLineCapacity(document.getLineCount());
        if (items.existsByRestaurantIdAndStockDocumentIdAndIngredientId(
                actor.restaurantId(), documentId, request.stockItemId()))
            throw new ConflictException("DUPLICATE_STOCK_DOCUMENT_ITEM", "Ingredient already exists in document");
        var ingredient = requireLegacy(request.ingredientId(), ingredients.requireTracked(actor.restaurantId(), request.stockItemId()));
        BigDecimal unitCost = resolvedUnitCost(document.getDocumentType(), request.unitCost(),
                document.getDocumentType() == StockDocumentType.RECEIPT || request.unitCost() != null
                        ? null : loadDefaultCosts(actor.restaurantId(), List.of(ingredient.id())).get(ingredient.id()));
        StockDocumentItem item = itemFactory.create(document, ingredient, request.quantity(), unitCost,
                request.zeroCostAllowed(), request.adjustmentDirection(), request.note());
        items.saveAndFlush(item);
        recalculate(document, loadItems(document));
        documents.saveAndFlush(document);
        audit.document(actor, "STOCK_DOCUMENT_ITEM_ADDED", document, null, itemAudit(item), ipAddress);
        return response(document);
    }

    public StockDocumentDetailResponse updateItem(UUID documentId, UUID itemId,
            StockDocumentRequests.UpdateItem request, String ipAddress) {
        CurrentUser actor = access.mutationActor();
        StockDocument document = mutable(actor, documentId, request.expectedVersion());
        StockDocumentItem item = requireItem(actor.restaurantId(), documentId, itemId);
        Map<String, Object> before = itemAudit(item);
        BigDecimal unitCost = resolvedUnitCost(document.getDocumentType(), request.unitCost(),
                document.getDocumentType() == StockDocumentType.RECEIPT || request.unitCost() != null
                        ? null : loadDefaultCosts(actor.restaurantId(), List.of(item.getIngredientId())).get(item.getIngredientId()));
        boolean changed = itemFactory.update(document, item, request.quantity(), unitCost,
                request.zeroCostAllowed(), request.adjustmentDirection(), request.note());
        if (!changed) return response(document);
        items.saveAndFlush(item);
        recalculate(document, loadItems(document));
        documents.saveAndFlush(document);
        audit.document(actor, "STOCK_DOCUMENT_ITEM_UPDATED", document, before, itemAudit(item), ipAddress);
        return response(document);
    }

    public void removeItem(UUID documentId, UUID itemId, long expectedVersion, String ipAddress) {
        CurrentUser actor = access.mutationActor();
        StockDocument document = mutable(actor, documentId, expectedVersion);
        StockDocumentItem item = requireItem(actor.restaurantId(), documentId, itemId);
        Map<String, Object> before = itemAudit(item);
        items.delete(item);
        items.flush();
        recalculate(document, loadItems(document));
        documents.saveAndFlush(document);
        audit.document(actor, "STOCK_DOCUMENT_ITEM_REMOVED", document, before, null, ipAddress);
    }

    public StockDocumentDetailResponse confirm(UUID documentId, StockDocumentRequests.Transition request,
            String ipAddress) {
        CurrentUser actor = access.mutationActor();
        StockDocument document = access.documentForUpdate(actor.restaurantId(), documentId);
        permissions.require(actor, document.getDocumentType());
        lifecycle.requireManual(document);
        if (document.getStatus() == StockDocumentStatus.CONFIRMED) return response(document);
        lifecycle.requireDraft(document);
        lifecycle.requireVersion(document, request.expectedVersion());
        lifecycle.requireNotEmpty(document);
        var warehouse = inventoryAccess.warehouse(actor.restaurantId(), document.getWarehouseId());
        requireActiveWarehouse(warehouse.isActive());
        List<StockDocumentItem> documentItems = loadItems(document);
        posting.post(actor, document, documentItems, ipAddress);
        Map<String, Object> before = audit.document(document);
        document.confirm(actor.userId(), clock.instant());
        documents.saveAndFlush(document);
        audit.document(actor, "STOCK_DOCUMENT_CONFIRMED", document, before, audit.document(document), ipAddress);
        return mapper.detail(document, warehouse, documentItems);
    }

    public StockDocumentDetailResponse cancel(UUID documentId, StockDocumentRequests.Transition request,
            String ipAddress) {
        CurrentUser actor = access.mutationActor();
        StockDocument document = access.documentForUpdate(actor.restaurantId(), documentId);
        permissions.require(actor, document.getDocumentType());
        lifecycle.requireManual(document);
        if (document.getStatus() == StockDocumentStatus.CANCELLED) return response(document);
        lifecycle.requireDraft(document);
        lifecycle.requireVersion(document, request.expectedVersion());
        Map<String, Object> before = audit.document(document);
        document.cancel(actor.userId(), clock.instant());
        documents.saveAndFlush(document);
        audit.document(actor, "STOCK_DOCUMENT_CANCELLED", document, before, audit.document(document), ipAddress);
        return response(document);
    }

    private StockDocument mutable(CurrentUser actor, UUID documentId, long expectedVersion) {
        StockDocument document = access.documentForUpdate(actor.restaurantId(), documentId);
        permissions.require(actor, document.getDocumentType());
        lifecycle.requireManual(document);
        lifecycle.requireDraft(document);
        lifecycle.requireVersion(document, expectedVersion);
        return document;
    }

    private Map<UUID, IngredientReferenceCostWriter.ReferenceCost> loadDefaultCosts(UUID restaurantId, List<UUID> itemIds) {
        if (itemIds.isEmpty()) return Map.of();
        return referenceCosts.lockReferenceCostStates(restaurantId, itemIds);
    }

    private static BigDecimal resolvedUnitCost(StockDocumentType type, BigDecimal requested,
            IngredientReferenceCostWriter.ReferenceCost referenceCost) {
        if (type == StockDocumentType.RECEIPT || requested != null) return requested;
        return referenceCost != null && referenceCost.configured() ? referenceCost.price() : new BigDecimal("0.00");
    }

    private void recalculate(StockDocument document, List<StockDocumentItem> values) {
        BigDecimal quantity = values.stream().map(StockDocumentItem::getQuantity)
                .reduce(new BigDecimal("0.000"), BigDecimal::add).setScale(3);
        BigDecimal cost = values.stream().map(StockDocumentItem::getTotalCost)
                .reduce(new BigDecimal("0.00"), BigDecimal::add).setScale(2);
        validation.documentTotals(values.size(), quantity, cost);
        document.updateTotals(values.size(), quantity, cost, clock.instant());
    }

    private StockDocumentDetailResponse response(StockDocument document) {
        var warehouse = inventoryAccess.warehouseIncludingDeleted(document.getRestaurantId(), document.getWarehouseId());
        return mapper.detail(document, warehouse, loadItems(document));
    }

    private List<StockDocumentItem> loadItems(StockDocument document) {
        return items.findAllByRestaurantIdAndStockDocumentIdOrderByCreatedAtAscIdAsc(
                document.getRestaurantId(), document.getId());
    }

    private StockDocumentItem requireItem(UUID restaurantId, UUID documentId, UUID itemId) {
        return items.findByIdAndRestaurantIdAndStockDocumentId(itemId, restaurantId, documentId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "STOCK_DOCUMENT_ITEM_NOT_FOUND", "Stock document item not found"));
    }

    private static TrackedIngredientCatalog.TrackedIngredientSnapshot requireLegacy(UUID legacy, TrackedIngredientCatalog.TrackedIngredientSnapshot item) {
        if(legacy!=null && !"INGREDIENT".equals(item.itemType())) throw new BusinessException(HttpStatus.BAD_REQUEST,"INVALID_STOCK_ITEM_REFERENCE","Use itemId for menu stock items");
        return item;
    }
    private static void ensureDistinct(List<UUID> ids) {
        if (new HashSet<>(ids).size() != ids.size())
            throw new ConflictException("DUPLICATE_STOCK_DOCUMENT_ITEM", "Ingredient is duplicated in document");
    }

    private static void requireActiveWarehouse(boolean active) {
        if (!active) throw new ConflictException("WAREHOUSE_INACTIVE", "Warehouse is inactive");
    }

    private static Map<String, Object> itemAudit(StockDocumentItem item) {
        return Map.of("ingredientId", item.getIngredientId(), "quantity", item.getQuantity(),
                "unitCost", item.getUnitCost(), "totalCost", item.getTotalCost(),
                "direction", item.getAdjustmentDirection() == null ? "" : item.getAdjustmentDirection().name());
    }
}
