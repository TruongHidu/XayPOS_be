# Sequence diagram – Nhóm 10: Quản lý kho (SD45–SD50)

Quy ước lifeline và các đoạn `ref` SD00-A…E: xem [00-quy-uoc.md](00-quy-uoc.md).

---

## SD45 – Quản lý kho hàng (UC45)

```plantuml
@startuml SD45_KhoHang
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD45 – Quản lý kho hàng: thêm / sửa / bật-tắt / đặt mặc định / xoá (UC45)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Kho → Danh sách kho" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "WarehouseController" as C
  control "WarehouseCommandService" as S
  control "InventoryAccessService" as ACC
  control "WarehouseLifecyclePolicy" as LIFE
  control "InventoryAudit" as AUD
  entity "Warehouse" as WH
  collections "InventoryBalance[] /\nInventoryReservation[] /\nStockAudit[]" as INV
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Kho"
UI -> SEC ++ : GET /api/v1/inventory/warehouses
ref over SEC : SD00-A (INVENTORY_VIEW)
SEC --> UI -- : 200 Page<WarehouseResponse{isDefault, active}>
alt Thêm kho
  U -> UI : "Thêm kho" → mã kho, tên
  UI -> SEC ++ : POST /api/v1/inventory/warehouses {code, name}
  ref over SEC : SD00-A (INVENTORY_VIEW + WAREHOUSE_CREATE)
  SEC -> C --++ : create(request)
  C -> S ++ : create(request)
  S -> ACC : require(actor)
  ref over ACC : SD00-B (INVENTORY_MANAGEMENT)
  group Giao dịch CSDL
    S -> WH ++ : còn kho nào của nhà hàng? (khoá nhà hàng)
    WH --> S --
    S -> WH ++ : saveAndFlush(Warehouse{code, name, active = true,\nisDefault = (kho đầu tiên)})
    WH -> DB : INSERT INTO warehouses (UNIQUE mã kho;\nmột kho mặc định / nhà hàng)
    WH --> S --
    break Mã kho trùng (3a)
      S --> C : 409 WAREHOUSE_CODE_EXISTS
    end
    S -> AUD : record(WAREHOUSE_CREATED)
  end
  S --> C -- : WarehouseResponse
  C --> UI -- : 201 Created
else Sửa / bật-tắt (2a)
  UI -> SEC ++ : PATCH …/warehouses/{id} {code, name, expectedVersion}\n| PATCH …/{id}/status {active, expectedVersion}
  ref over SEC : SD00-A (INVENTORY_VIEW + WAREHOUSE_UPDATE)
  SEC -> C --++ : update(...) / status(...)
  C -> S ++ : update(...) / status(...)
  group Giao dịch CSDL
    S -> WH : findByIdAndRestaurantId FOR UPDATE → requireVersion
    break Lệch phiên bản (E6)
      S --> C : 409 CONCURRENT_WAREHOUSE_UPDATE
    end
    S -> LIFE ++ : requireDisableAllowed(warehouse)
    LIFE --> S --
    break Tắt kho mặc định (2a-a)
      S --> C : 409 DEFAULT_WAREHOUSE_CANNOT_BE_DISABLED
    end
    S -> WH : UPDATE warehouses
    S -> AUD : record(WAREHOUSE_UPDATED / WAREHOUSE_DISABLED / WAREHOUSE_ENABLED)
  end
  S --> C --
  C --> UI -- : 200 OK
else Đặt làm kho mặc định (2b)
  UI -> SEC ++ : POST …/warehouses/{id}/make-default {expectedVersion}
  ref over SEC : SD00-A (INVENTORY_VIEW + WAREHOUSE_UPDATE)
  SEC -> C --++ : makeDefault(id, request)
  C -> S ++ : makeDefault(id, request)
  group Giao dịch CSDL
    S -> WH : khoá kho mặc định cũ + kho đích
    break Kho đích đang tắt
      S --> C : 409 WAREHOUSE_INACTIVE
    end
    S -> WH : cũ.isDefault = false; đích.isDefault = true → UPDATE
    S -> AUD : record(WAREHOUSE_DEFAULT_CHANGED)
  end
  S --> C --
  C --> UI -- : 200 OK
else Xoá kho (2c)
  UI -> SEC ++ : DELETE …/warehouses/{id}?expectedVersion
  ref over SEC : SD00-A (INVENTORY_VIEW + WAREHOUSE_DELETE)
  SEC -> C --++ : delete(id, expectedVersion)
  C -> S ++ : delete(id, expectedVersion)
  group Giao dịch CSDL
    S -> WH : FOR UPDATE → requireVersion
    S -> LIFE ++ : requireDeletable(warehouse)
    LIFE -> INV : còn tồn? còn giữ chỗ? đang kiểm kê?
    INV -> DB : SELECT inventory_balances / inventory_reservations / stock_audits
    LIFE --> S --
    break Kho mặc định (2c-a)
      S --> C : 409 DEFAULT_WAREHOUSE_CANNOT_BE_DELETED
    end
    break Còn tồn / giữ chỗ / đang kiểm kê (2c-b)
      S --> C : 409 WAREHOUSE_HAS_STOCK / WAREHOUSE_HAS_RESERVATIONS /\nWAREHOUSE_STOCK_AUDIT_IN_PROGRESS
    end
    S -> WH : deletedAt = now → UPDATE warehouses
    S -> AUD : record(WAREHOUSE_DELETED)
  end
  S --> C --
  C --> UI -- : 204 No Content
end
UI --> U -- : Danh sách kho cập nhật
@enduml
```

---

## SD46 – Theo dõi tồn kho & đặt ngưỡng tối thiểu (UC46)

```plantuml
@startuml SD46_TonKhoNguong
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD46 – Theo dõi tồn kho & đặt ngưỡng tối thiểu (UC46)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Kho → Tồn kho" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "InventoryBalanceController" as C
  control "InventoryBalanceQueryService" as Q
  control "InventoryBalanceCommandService" as S
  control "InventoryBalancePolicy" as POL
  control "LowStockAlertReconciliationService" as REC
  control "InventoryAudit" as AUD
  collections "InventoryBalance[]" as BAL
  collections "Item[] (theo dõi tồn)" as ITM
end box
database "PostgreSQL" as DB

U -> UI ++ : Chọn kho → "Tồn kho"
UI -> SEC ++ : GET /api/v1/inventory/warehouses/{warehouseId}/balances?q&belowThreshold&page
ref over SEC : SD00-A (INVENTORY_VIEW)
SEC -> C --++ : list(warehouseId, search)
C -> Q ++ : list(warehouseId, search)
ref over Q : SD00-B (INVENTORY_MANAGEMENT)
Q -> ITM ++ : nguyên liệu + món bán trực tiếp đang theo dõi tồn
ITM -> DB : SELECT … FROM items WHERE track_inventory
ITM --> Q --
Q -> BAL ++ : tồn theo kho (dòng chưa có = 0)
BAL -> DB : SELECT quantity, reserved_quantity, min_quantity,\naverage_cost FROM inventory_balances
BAL --> Q --
Q -> Q : available = quantity − reserved_quantity
Q --> C -- : Page<InventoryBalanceResponse>
C --> UI -- : 200 OK
UI --> U : Bảng tồn: vật lý, giữ chỗ, khả dụng, giá vốn BQ, ngưỡng
opt Xem "Sắp hết hàng" toàn nhà hàng (1a)
  UI -> SEC ++ : GET /api/v1/inventory/low-stock
  ref over SEC : SD00-A (INVENTORY_VIEW) + SD00-B (LOW_STOCK_ALERT)
  SEC -> C --++ : lowStock()
  C -> Q ++ : lowStock()
  Q -> BAL : SELECT … WHERE quantity − reserved_quantity < min_quantity
  Q --> C --
  C --> UI -- : 200 OK
end
U -> UI : Chọn dòng → "Đặt ngưỡng tối thiểu" → nhập số lượng
UI -> SEC ++ : PATCH …/warehouses/{warehouseId}/balances/{ingredientId}/threshold\n{minQuantity, expectedVersion}
ref over SEC : SD00-A (INVENTORY_THRESHOLD_UPDATE)
SEC -> C --++ : updateThreshold(...)
C -> S ++ : updateThreshold(...)
S -> POL ++ : validate(minQuantity)
POL --> S --
break Ngưỡng âm / vượt giới hạn (4a)
  S --> C : 400 INVENTORY_QUANTITY_OUT_OF_RANGE
end
group Giao dịch CSDL
  S -> BAL ++ : findByRestaurantIdAndWarehouseIdAndItemId FOR UPDATE
  BAL --> S --
  alt Chưa có dòng tồn
    S -> BAL : initialize(quantity = 0) → INSERT INTO inventory_balances
  else Có rồi
    S -> S : requireVersion
    break Lệch phiên bản (E6)
      S --> C : 409 CONCURRENT_INVENTORY_UPDATE
    end
  end
  S -> BAL : minQuantity = mới → saveAndFlush
  S -> REC ++ : changed(balance)
  REC -> REC : khả dụng < ngưỡng → mở / cập nhật cảnh báo;\nkhả dụng ≥ ngưỡng → RESOLVED
  ref over REC : SD49
  REC --> S --
  S -> AUD : threshold(INVENTORY_THRESHOLD_UPDATED)
end
S --> C -- : InventoryBalanceResponse
C --> UI -- : 200 OK
UI --> U -- : Ngưỡng mới, trạng thái cảnh báo
@enduml
```

---

## SD47a – Lập phiếu nhập / xuất / điều chỉnh kho (UC47, bước 1–4)

```plantuml
@startuml SD47a_LapPhieuKho
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD47a – Lập phiếu kho nháp: nhập / xuất / điều chỉnh (UC47)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Kho → Phiếu kho" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "StockDocumentController" as C
  control "StockDocumentCommandService" as S
  control "StockDocumentPermissionPolicy" as PERM
  control "StockDocumentRequestHasher" as HASH
  control "StockDocumentValidationPolicy" as VAL
  control "StockDocumentItemFactory" as FAC
  control "StockDocumentCodeGenerator" as GEN
  control "InventoryAudit" as AUD
  entity "Warehouse" as WH
  collections "Item[] (theo dõi tồn)" as ITM
  entity "StockDocument" as DOC
  collections "StockDocumentItem[]" as DI
end box
database "PostgreSQL" as DB

U -> UI ++ : "Tạo phiếu" → chọn loại (Nhập / Xuất / Điều chỉnh), kho, ghi chú,\ncác dòng: nguyên liệu, số lượng, đơn giá (phiếu nhập), chiều tăng / giảm
UI -> SEC ++ : POST /api/v1/inventory/stock-documents\n{documentType, warehouseId, note, items[]}\nIdempotency-Key
ref over SEC : SD00-A (INVENTORY_VIEW + INVENTORY_RECEIVE | ISSUE | ADJUST)
SEC -> C --++ : create(request, key)
C -> S ++ : create(request, key)
ref over S : SD00-B (INVENTORY_MANAGEMENT)
S -> PERM ++ : requireFor(documentType, actor)
PERM --> S --
break Thiếu quyền theo loại phiếu
  S --> C : 403 FORBIDDEN
end
S -> HASH : hash(request)
S -> DOC ++ : findByRestaurantIdAndIdempotencyKey(key)
DOC --> S --
alt Đã tạo với cùng key (E7)
  S --> C : phiếu cũ (201, replay) / 409 IDEMPOTENCY_KEY_REUSED
else Lần đầu
  group Giao dịch CSDL
    S -> WH ++ : inventoryAccess.warehouse(warehouseId)
    WH --> S --
    break Kho tắt / đã xoá
      S --> C : 409 WAREHOUSE_INACTIVE / 404 WAREHOUSE_NOT_FOUND
    end
    S -> ITM ++ : requireTrackedBatch(ingredientIds)
    ITM -> DB : SELECT … FROM items WHERE id IN (…) AND track_inventory
    ITM --> S --
    break Nguyên liệu không theo dõi tồn / ngừng dùng khi nhập (4a)
      S --> C : 409 TRACKED_INGREDIENT_NOT_FOUND / INGREDIENT_INACTIVE_FOR_RECEIPT
    end
    S -> VAL ++ : validate(lines)
    VAL --> S --
    break Trùng nguyên liệu / số lượng ≤ 0 / đơn giá sai (4a)
      S --> C : 409 DUPLICATE_STOCK_DOCUMENT_ITEM /\n400 INVALID_DOCUMENT_QUANTITY / INVALID_DOCUMENT_COST
    end
    S -> GEN : generate() → mã phiếu (PN / PX / DC…)
    S -> DOC ++ : saveAndFlush(StockDocument{type, warehouseId, status = DRAFT,\ncode, idempotencyKey, creationRequestHash})
    DOC -> DB : INSERT INTO stock_documents
    DOC --> S --
    break Mã phiếu trùng (1b)
      S --> C : 409 STOCK_DOCUMENT_CODE_EXISTS
    end
    S -> FAC ++ : create(lines) – chụp tên, SKU, đơn vị
    FAC --> S --
    S -> DI ++ : saveAll(items)
    DI -> DB : INSERT INTO stock_document_items
    DI --> S --
    S -> AUD : document(STOCK_DOCUMENT_CREATED)
  end
  S --> C -- : StockDocumentResponse (DRAFT)
  C --> UI -- : 201 Created
end
opt Sửa phiếu nháp (3a)
  U -> UI : thêm / sửa / xoá dòng, sửa ghi chú
  UI -> SEC ++ : POST …/{documentId}/items | PATCH …/items/{itemId}\n| DELETE …/items/{itemId} | PATCH …/{documentId} (kèm expectedVersion)
  SEC -> C --++ : addItem / updateItem / removeItem / update
  C -> S ++ : …
  S -> DOC : access.documentForUpdate(documentId) → status = DRAFT? version?
  break Phiếu đã xác nhận (3a-a)
    S --> C : 409 CONFIRMED_STOCK_DOCUMENT_IMMUTABLE
  end
  break Phiếu do kiểm kê sinh ra (3a-a)
    S --> C : 409 STOCK_DOCUMENT_MANAGED_BY_AUDIT
  end
  break Lệch phiên bản (E6)
    S --> C : 409 CONCURRENT_STOCK_DOCUMENT_UPDATE
  end
  S -> DI : INSERT / UPDATE / DELETE stock_document_items
  S -> AUD : document(STOCK_DOCUMENT_ITEM_ADDED / _UPDATED / _REMOVED / STOCK_DOCUMENT_UPDATED)
  S --> C --
  C --> UI -- : 200 OK
end
UI --> U -- : Phiếu nháp – sẵn sàng xác nhận (SD47b)
@enduml
```

---

## SD47b – Xác nhận / huỷ phiếu kho (UC47, bước 5–7, luồng 5a)

```plantuml
@startuml SD47b_XacNhanPhieuKho
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD47b – Xác nhận / huỷ phiếu kho (UC47)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Chi tiết phiếu kho" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "StockDocumentController" as C
  control "StockDocumentCommandService" as S
  control "StockDocumentLifecyclePolicy" as LIFE
  control "StockPostingService" as POST
  control "StockMovementStrategyRegistry\n(Receipt / Issue / Adjustment)" as STR
  control "InventoryAvailabilityPolicy" as AV
  control "ReceiptReferenceCostService\n+ WeightedAverageCostPolicy" as COST
  control "LowStockAlertReconciliationService" as REC
  control "InventoryAudit" as AUD
  entity "StockDocument" as DOC
  collections "StockDocumentItem[]" as DI
  collections "InventoryBalance[]" as BAL
  collections "InventoryTransaction[]" as TX
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở phiếu nháp
alt Xác nhận phiếu (luồng chính)
  U -> UI : "Xác nhận phiếu"
  UI -> SEC ++ : POST /api/v1/inventory/stock-documents/{documentId}/confirm\n{expectedVersion}
  ref over SEC : SD00-A (INVENTORY_VIEW + quyền theo loại phiếu)
  SEC -> C --++ : confirm(documentId, request)
  C -> S ++ : confirm(documentId, request)
  group Giao dịch CSDL (lỗi một dòng → rollback toàn phiếu)
    S -> DOC ++ : access.documentForUpdate(documentId)
    DOC --> S --
    S -> LIFE ++ : requireConfirmable(document, expectedVersion)
    LIFE --> S --
    alt Phiếu đã CONFIRMED (gửi lặp)
      S --> C : phiếu hiện tại (idempotent)
    end
    S -> DI ++ : các dòng của phiếu
    DI --> S --
    break Phiếu rỗng (6a)
      S --> C : 409 STOCK_DOCUMENT_EMPTY
    end
    S -> POST ++ : post(document, items)
    POST -> STR ++ : get(documentType) → validateDocument
    STR --> POST -- : chiến lược nhập / xuất / điều chỉnh
    POST -> BAL ++ : findAllForUpdate(warehouseId, ingredientIds)
    BAL -> DB : SELECT … FROM inventory_balances FOR UPDATE
    BAL --> POST --
    loop Mỗi dòng phiếu
      POST -> POST : delta = strategy.calculateQuantityChange(line)\n(RECEIPT +, ISSUE −, ADJUSTMENT ± theo chiều)
      POST -> AV ++ : requireStockPosting(balance, delta, reserved)
      AV --> POST --
      break Tồn âm hoặc lấn phần đang giữ chỗ cho đơn (6b)
        POST --> C : 409 INSUFFICIENT_STOCK / INSUFFICIENT_AVAILABLE_STOCK
        C --> UI : 409
        UI --> U : "Không đủ tồn để xuất / giảm"
      end
      POST -> BAL : applyQuantityChange(delta)
      POST -> TX : ledger.add(RECEIPT | ISSUE | ADJUSTMENT_INCREASE | ADJUSTMENT_DECREASE)
    end
    opt Phiếu nhập
      POST -> COST ++ : recalculate(balances, receipt lines)
      COST -> COST : giá vốn bình quân gia quyền mới,\ncập nhật giá tham chiếu nguyên liệu
      COST --> POST --
    end
    POST -> BAL : saveAllAndFlush → UPDATE inventory_balances
    POST -> TX ++ : saveAll(ledger)
    TX -> DB : INSERT INTO inventory_transactions (append-only)
    TX --> POST --
    POST -> REC ++ : changed(balances)
    ref over REC : SD49 – mở / đóng cảnh báo sắp hết hàng
    REC --> POST --
    POST --> S --
    S -> DOC : status = CONFIRMED, confirmedAt, confirmedBy → UPDATE stock_documents
    S -> AUD : transitions(STOCK_DOCUMENT_CONFIRMED)
  end
  S --> C -- : StockDocumentResponse (CONFIRMED – không sửa được nữa)
  C --> UI -- : 200 OK
else Huỷ phiếu nháp (5a)
  U -> UI : "Huỷ phiếu"
  UI -> SEC ++ : POST …/stock-documents/{documentId}/cancel {expectedVersion}
  SEC -> C --++ : cancel(documentId, request)
  C -> S ++ : cancel(documentId, request)
  group Giao dịch CSDL
    S -> DOC : documentForUpdate → requireVersion
    break Phiếu đã xác nhận
      S --> C : 409 CONFIRMED_STOCK_DOCUMENT_IMMUTABLE
    end
    S -> DOC : status = CANCELLED → UPDATE (không ảnh hưởng tồn)
    S -> AUD : transitions(STOCK_DOCUMENT_CANCELLED)
  end
  S --> C --
  C --> UI -- : 200 OK
end
UI --> U -- : Trạng thái phiếu cập nhật
note over DOC : Phiếu nhập không tự sinh khoản chi;\nghi chi trả NCC ở SD55 (có thể liên kết phiếu nhập)
@enduml
```

---

## SD48a – Kiểm kê kho: tạo phiếu & bắt đầu đếm (UC48, bước 1–3)

```plantuml
@startuml SD48a_KiemKe_BatDau
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD48a – Kiểm kê kho: tạo phiếu & bắt đầu đếm (UC48)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Kho → Kiểm kê" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "StockAuditController" as C
  control "StockAuditCommandService" as S
  control "StockAuditAccessService" as ACC
  control "StockAuditPolicy" as POL
  control "StockAuditSnapshotOperation" as SNAP
  control "StockAuditAudit" as AUD
  entity "Warehouse" as WH
  entity "StockAudit" as SA
  collections "StockAuditItem[]" as SI
  collections "InventoryBalance[] /\nInventoryTransaction[]" as BAL
end box
database "PostgreSQL" as DB

U -> UI ++ : "Tạo phiếu kiểm kê" → chọn kho, ghi chú
UI -> SEC ++ : POST /api/v1/inventory/audits {warehouseId, note}\nIdempotency-Key
ref over SEC : SD00-A (INVENTORY_VIEW + STOCK_AUDIT_MANAGE)
SEC -> C --++ : create(request, key)
C -> S ++ : create(request, key)
S -> ACC : require(actor)
ref over ACC : SD00-B (INVENTORY_MANAGEMENT + STOCK_AUDIT)
ref over S, SA : SD00-C (Idempotency-Key)
group Giao dịch CSDL
  S -> WH : warehouse(warehouseId) – còn hoạt động?
  S -> SA ++ : saveAndFlush(StockAudit{warehouseId, status = DRAFT, note})
  SA -> DB : INSERT INTO stock_audits
  SA --> S --
  S -> AUD : record(STOCK_AUDIT_CREATED)
end
S --> C -- : StockAuditDetail (DRAFT)
C --> UI -- : 201 Created
U -> UI : "Bắt đầu đếm"
UI -> SEC ++ : POST /api/v1/inventory/audits/{auditId}/start {expectedVersion}
ref over SEC : SD00-A (INVENTORY_VIEW + STOCK_AUDIT_MANAGE)
SEC -> C --++ : start(auditId, request)
C -> S ++ : start(auditId, request)
group Giao dịch CSDL
  S -> SA ++ : findForUpdate(auditId)
  SA --> S --
  S -> POL ++ : requireTransition(DRAFT → COUNTING, expectedVersion)
  POL --> S --
  break Kho đã có phiếu đang đếm (3a)
    S --> C : 409 WAREHOUSE_STOCK_AUDIT_IN_PROGRESS
    C --> UI : 409
    UI --> U : "Kho đang được kiểm kê ở phiếu khác"
  end
  S -> SNAP ++ : snapshot(audit)
  SNAP -> BAL ++ : nguyên liệu theo dõi tồn của kho (kể cả đang tắt)\n+ tồn hiện tại + số giao dịch ledger
  BAL -> DB : SELECT items, inventory_balances, count(inventory_transactions)
  BAL --> SNAP --
  break Kho không có nguyên liệu nào (3a)
    SNAP --> C : 409 STOCK_AUDIT_EMPTY
  end
  SNAP -> SI ++ : saveAll(StockAuditItem{ingredient, systemQuantity,\nreferenceCost, movementCountSnapshot, countedQuantity = null})
  SI -> DB : INSERT INTO stock_audit_items
  SI --> SNAP --
  SNAP --> S --
  S -> SA : status = COUNTING, startedAt → UPDATE stock_audits\n(UNIQUE một phiếu COUNTING / kho)
  S -> AUD : record(STOCK_AUDIT_STARTED)
end
S --> C -- : StockAuditDetail (COUNTING)
C --> UI -- : 200 OK
UI --> U -- : Danh sách dòng cần đếm (số hệ thống được chụp lại)
@enduml
```

---

## SD48b – Kiểm kê kho: nhập số đếm & chốt / huỷ (UC48, bước 4–8)

```plantuml
@startuml SD48b_KiemKe_Chot
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD48b – Kiểm kê kho: nhập số đếm & chốt / huỷ (UC48)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Phiếu kiểm kê" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "StockAuditController" as C
  control "StockAuditCommandService" as S
  control "StockAuditConfirmationOperation" as CONF
  control "StockAuditAdjustmentOperation" as ADJ
  control "InventoryAvailabilityPolicy" as AV
  control "LowStockAlertReconciliationService" as REC
  control "StockAuditAudit" as AUD
  entity "StockAudit" as SA
  collections "StockAuditItem[]" as SI
  collections "InventoryBalance[]" as BAL
  collections "StockDocument (ADJUSTMENT)\n+ InventoryTransaction[]" as ADOC
end box
database "PostgreSQL" as DB

loop Có thể nhập nhiều lần trong lúc đếm
  U -> UI ++ : Nhập số đếm thực tế từng dòng\n(để trống = chưa đếm, 0 = đếm được 0)
  UI -> SEC ++ : PATCH /api/v1/inventory/audits/{auditId}/items\n{expectedVersion, items[{auditItemId, countedQuantity, note}]}
  ref over SEC : SD00-A (INVENTORY_VIEW + STOCK_AUDIT_MANAGE)
  SEC -> C --++ : count(auditId, request)
  C -> S ++ : count(auditId, request)
  group Giao dịch CSDL
    S -> SA : findForUpdate → status = COUNTING? version?
    S -> SI : countedQuantity, differenceQuantity = counted − system → UPDATE
    S -> AUD : record(STOCK_AUDIT_COUNTS_UPDATED)
  end
  S --> C --
  C --> UI -- : 200 StockAuditDetail (chênh lệch từng dòng)
end
alt Chốt kiểm kê
  U -> UI : "Chốt kiểm kê"
  UI -> SEC ++ : POST /api/v1/inventory/audits/{auditId}/confirm {expectedVersion}
  ref over SEC : SD00-A (INVENTORY_VIEW + STOCK_AUDIT_CONFIRM)
  SEC -> C --++ : confirm(auditId, request)
  C -> S ++ : confirm(auditId, request)
  group Giao dịch CSDL
    S -> SA : findForUpdate → requireVersion, status = COUNTING
    S -> CONF ++ : confirm(audit)
    CONF -> SI ++ : findAllByRestaurantIdAndStockAuditIdOrderByIngredientId
    SI --> CONF --
    break Còn dòng chưa đếm (7a)
      CONF --> C : 409 STOCK_AUDIT_INCOMPLETE
    end
    CONF -> BAL ++ : findAllForUpdate(warehouseId, ingredientIds)\n+ movements.counts() + reservations.sumReserved()
    BAL --> CONF --
    break Có biến động kho sau khi bắt đầu đếm (7b)
      CONF --> C : 409 STOCK_AUDIT_SNAPSHOT_STALE
      C --> UI : 409
      UI --> U : "Tồn đã thay đổi trong lúc đếm – huỷ và kiểm kê lại"
    end
    CONF -> AV : requireStockPosting(counted ≥ reserved)
    break Điều chỉnh vượt giới hạn / lấn phần giữ chỗ (8a)
      CONF --> C : 409 STOCK_AUDIT_ADJUSTMENT_OUT_OF_RANGE
    end
    CONF -> ADJ ++ : post(dòng có chênh lệch)
    ADJ -> ADOC ++ : phiếu ADJUSTMENT gắn kiểm kê (CONFIRMED)\n+ ADJUSTMENT_INCREASE / DECREASE
    ADOC -> DB : INSERT stock_documents, stock_document_items,\ninventory_transactions
    ADOC --> ADJ --
    ADJ -> BAL : quantity = countedQuantity → UPDATE inventory_balances
    ADJ --> CONF --
    CONF -> REC : changed(balances) (SD49)
    CONF --> S --
    S -> SA : status = CONFIRMED, confirmedAt → UPDATE stock_audits
    S -> AUD : record(STOCK_AUDIT_CONFIRMED)
  end
  S --> C --
  C --> UI -- : 200 StockAuditDetail (CONFIRMED)
else Huỷ phiếu (2a/4a)
  U -> UI : "Huỷ phiếu" → ghi chú
  UI -> SEC ++ : POST /api/v1/inventory/audits/{auditId}/cancel {expectedVersion, note}
  ref over SEC : SD00-A (INVENTORY_VIEW + STOCK_AUDIT_MANAGE)
  SEC -> C --++ : cancel(auditId, request)
  C -> S ++ : cancel(auditId, request)
  S -> SA : status DRAFT | COUNTING → CANCELLED (không ảnh hưởng tồn)
  S -> AUD : record(STOCK_AUDIT_CANCELLED)
  S --> C --
  C --> UI -- : 200 OK
end
UI --> U -- : Kết quả kiểm kê
@enduml
```

---

## SD49 – Xử lý cảnh báo sắp hết hàng (UC49)

```plantuml
@startuml SD49_CanhBaoHetHang
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD49 – Xử lý cảnh báo sắp hết hàng (UC49)

box "Backend XayPOS" #FFFFFF
  control "Nguồn biến động\n(SD37, SD46, SD47b, SD48b)" as SRC
  control "LowStockAlertReconciliationService" as REC
  control "LowStockAlertPolicy" as POL
  control "LowStockAlertEventPublisher" as PUB
  control "Security Filter Chain" as SEC
  control "LowStockAlertController" as C
  control "LowStockAlertQueryService" as Q
  control "LowStockAlertCommandService" as S
  control "LowStockAlertAudit" as AUD
  entity "LowStockAlert" as AL
  collections "InventoryBalance[]" as BAL
end box
database "PostgreSQL" as DB
queue "STOMP Broker /ws" as MQ
box "Frontend" #F7F7F7
  boundary "Màn hình\nCảnh báo kho" as UI
  actor "Chủ nhà hàng" as U
end box

== Hệ thống tự sinh / đóng cảnh báo (cùng transaction với biến động kho) ==
SRC -> REC ++ : changed(balances)
loop Mỗi dòng tồn bị ảnh hưởng
  REC -> POL ++ : evaluate(available = quantity − reserved, minQuantity)
  POL --> REC -- : BELOW | OK
  REC -> AL ++ : findUnresolvedForUpdate(warehouseId, itemId)
  AL --> REC --
  alt Khả dụng < ngưỡng, chưa có cảnh báo mở
    REC -> AL : save(LowStockAlert{status = OPEN, triggeredAt, quantity, threshold})
    AL -> DB : INSERT INTO low_stock_alerts
  else Khả dụng < ngưỡng, đã có cảnh báo
    REC -> AL : cập nhật số liệu hiện tại
  else Khả dụng ≥ ngưỡng, đang có cảnh báo (6)
    REC -> AL : status = RESOLVED, resolvedAt, resolutionReason
  end
  REC -> PUB : publish(INVENTORY_LOW_STOCK_ALERT_CHANGED)
end
REC --> SRC --
... sau commit ...
PUB ->> MQ : SD00-E
MQ ->> UI : /user/queue/inventory-alerts
UI -> UI : hiện huy hiệu số cảnh báo
== Người dùng xử lý ==
U -> UI ++ : Mở "Cảnh báo kho"
UI -> SEC ++ : GET /api/v1/inventory/alerts?status=OPEN&warehouseId&page
ref over SEC : SD00-A (INVENTORY_VIEW)
SEC -> C --++ : search(filter)
C -> Q ++ : search(filter)
ref over Q : SD00-B (INVENTORY_MANAGEMENT + LOW_STOCK_ALERT)
Q -> AL : SELECT … FROM low_stock_alerts
Q --> C -- : Page<LowStockAlertResponse>
C --> UI -- : 200 OK
U -> UI : Chọn cảnh báo → xem chi tiết (tồn, ngưỡng, kho)
UI -> SEC ++ : GET /api/v1/inventory/alerts/{alertId}
SEC --> UI -- : 200 OK
U -> UI : "Đã xem" (ghi chú tuỳ chọn)
UI -> SEC ++ : POST /api/v1/inventory/alerts/{alertId}/acknowledge {expectedVersion}
ref over SEC : SD00-A (INVENTORY_VIEW + INVENTORY_ALERT_ACKNOWLEDGE)
SEC -> C --++ : acknowledge(alertId, request)
C -> S ++ : acknowledge(alertId, request)
group Giao dịch CSDL
  S -> AL ++ : findForUpdate(alertId)
  AL --> S --
  break Cảnh báo đã xử lý / đã tự đóng (5a)
    S --> C : 409 INVALID_LOW_STOCK_ALERT_TRANSITION
  end
  break Lệch phiên bản
    S --> C : 409 CONCURRENT_LOW_STOCK_ALERT_UPDATE
  end
  S -> AL : status = ACKNOWLEDGED, acknowledgedBy, acknowledgedAt → UPDATE
  S -> AUD : record(LOW_STOCK_ALERT_ACKNOWLEDGED)
  S -> PUB : publish(INVENTORY_LOW_STOCK_ALERT_CHANGED)
end
S --> C -- : LowStockAlertResponse
C --> UI -- : 200 OK
UI --> U -- : Cảnh báo "Đã xem"; tự RESOLVED khi nhập kho đủ (SD47b)
@enduml
```

---

## SD50 – Tra cứu lịch sử biến động kho (UC50)

```plantuml
@startuml SD50_LichSuKho
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD50 – Tra cứu lịch sử biến động kho (UC50)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Kho → Lịch sử" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "StockDocumentController" as C
  control "StockDocumentQueryService" as Q
  control "InventoryAllocationController" as AC
  control "InventoryAllocationQueryService" as AQ
  control "StockItemController" as SC
  control "StockItemQueryService" as SQ
  collections "InventoryTransaction[]" as TX
  collections "OrderItemInventoryAllocation[]" as AL
  collections "Item[] (theo dõi tồn)" as ITM
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Lịch sử kho", chọn kho, nguyên liệu, loại giao dịch, khoảng ngày
UI -> SEC ++ : GET /api/v1/inventory/transactions?warehouseId&itemId&type&from&to&page
ref over SEC : SD00-A (INVENTORY_VIEW)
SEC -> C --++ : transactions(filter)
C -> Q ++ : transactions(filter)
ref over Q : SD00-B (INVENTORY_MANAGEMENT)
Q -> TX ++ : tìm theo bộ lọc (phân trang, mới nhất trước)
TX -> DB : SELECT … FROM inventory_transactions
TX --> Q --
Q --> C -- : Page<TransactionResponse{thời điểm, loại, ±số lượng,\ntồn sau, chứng từ / đơn nguồn, người thực hiện}>
C --> UI -- : 200 OK
UI --> U : Bảng biến động kho
opt Xem tình trạng kho của một món trong đơn (1a)
  UI -> SEC ++ : GET /api/v1/inventory/orders/{orderId}/items/{itemId}/allocation
  ref over SEC : SD00-A (ORDER_VIEW + INVENTORY_VIEW)
  SEC -> AC --++ : get(orderId, itemId)
  AC -> AQ ++ : find(orderId, itemId)
  AQ -> AL : SELECT … FROM order_item_inventory_allocations
  break Không có phân bổ
    AQ --> AC : 404 INVENTORY_ALLOCATION_NOT_FOUND
  end
  AQ --> AC -- : từng nguyên liệu: RESERVED / CONSUMED / RELEASED / SKIPPED
  AC --> UI -- : 200 OK
end
opt Xem danh mục mặt hàng theo dõi tồn (1b)
  UI -> SEC ++ : GET /api/v1/inventory/stock-items?q&type
  SEC -> SC --++ : search(...)
  SC -> SQ ++ : search(...)
  SQ -> ITM : SELECT nguyên liệu + món bán trực tiếp có track_inventory
  SQ --> SC --
  SC --> UI -- : 200 OK
end
UI --> U -- : 
@enduml
```
