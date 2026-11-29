# Sequence diagram – Nhóm 6: Gọi món & đơn hàng (SD28–SD35)

Quy ước lifeline và các đoạn `ref` SD00-A…E: xem [00-quy-uoc.md](00-quy-uoc.md).

Lệnh tạo đơn và gọi thêm được xử lý theo mẫu **Chain of Responsibility** (`OrderChain`): `ReplayHandler` (chống gửi lặp) → `PrepareHandler` (kiểm tra, dựng dữ liệu) → `PersistHandler` (ghi CSDL). Bước "gửi đơn xuống bếp" dùng chung ở nhiều UC được vẽ riêng ở SD28c.

---

## SD28a – Tạo đơn tại bàn và gửi bếp (UC28, luồng chính)

```plantuml
@startuml SD28a_TaoDonTaiBan
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 170
hide footbox
autonumber "<b>0."
title SD28a – Tạo đơn tại bàn và gửi bếp (UC28)

box "Frontend" #F7F7F7
  actor "Phục vụ / Thu ngân /\nQuản lý" as U
  boundary "Màn hình POS" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "OrderCommandController" as C
  control "OrderCreationService" as S
  control "CreateOrderReplayHandler" as REP
  control "CreateOrderPrepareHandler" as PREP
  control "DineInOrderCreationStrategy" as STR
  control "OrderMenuQueryAdapter" as MENU
  control "CreateOrderPersistHandler" as PER
  control "OrderSeatingCommandAdapter" as SEAT
  control "OrderConfirmationOperation" as CONF
  control "OrderAudit" as AUD
  control "OrderEventPublisher" as PUB
  entity "TableSession" as SES
  entity "Order" as ORD
  collections "OrderItem[]" as ITM
end box
database "PostgreSQL" as DB
queue "STOMP Broker /ws" as MQ
box "Frontend" #F7F7F7
  boundary "Màn hình bếp\n(KDS)" as KDS
end box

U -> UI ++ : Chọn bàn trên sơ đồ bàn
UI -> SEC ++ : GET /api/v1/tables/{tableId}/current-session
ref over SEC : SD00-A (TABLE_VIEW)
SEC --> UI -- : phiên OPEN hoặc 404 (bàn trống)
UI -> SEC ++ : GET /api/v1/menu/items?active=true
ref over SEC : SD00-A (MENU_VIEW)
SEC --> UI -- : món đang bán (kèm tình trạng còn / hết)
U -> UI : Chọn món, số lượng, ghi chú từng món,\nsố khách, ghi chú đơn → "Gửi bếp"
UI -> SEC ++ : POST /api/v1/orders\n{serviceType = DINE_IN, sourceChannel = WAITER, tableId | tableSessionId,\nguestCount, note, items[{itemId, quantity, note}], submissionMode = SUBMIT}\nIdempotency-Key
ref over SEC : SD00-A (ORDER_CREATE + ORDER_UPDATE; tự mở phiên cần TABLE_OPEN)
SEC -> C --++ : create(request, key)
C -> S ++ : create(request, key, ip)
S -> REP ++ : chain.execute(CreateOrderContext)
REP -> REP : access.requireCreationFeatures(DINE_IN)
ref over REP : SD00-B (ORDER_MANAGEMENT + TABLE_MANAGEMENT)
REP -> REP : OrderRequestNormalizer.normalize(request)
break Đơn rỗng (5b)
  REP --> C : 400 EMPTY_ORDER
end
break Không có bàn / phiên, hoặc gửi cả hai (5c)
  REP --> C : 400 DINE_IN_SESSION_REQUIRED / AMBIGUOUS_ORDER_SEATING
end
break Tạo theo tableId nhưng ở chế độ nháp (5c)
  REP --> C : 400 TABLE_ORDER_REQUIRES_SUBMIT
end
REP -> REP : OrderSubmissionPolicy.requireCreate(actor, SUBMIT)
REP -> ORD ++ : findByRestaurantIdAndIdempotencyKey(key)
ORD -> DB : SELECT … FROM orders
ORD --> REP --
alt Đã có đơn với key này (E7)
  REP -> REP : requireReplayMatch(hash)
  REP --> C : OrderResponse cũ (Idempotency-Replayed: true)\nhoặc 409 IDEMPOTENCY_KEY_REUSED
else Chưa có
  REP -> PREP --++ : next.proceed()
end
PREP -> STR ++ : factory.prepare(request) → plan(DINE_IN)
STR -> SES ++ : phiên OPEN của bàn (nếu có)
SES -> DB : SELECT … FROM table_sessions WHERE table_id = ? AND status = 'OPEN'
SES --> STR --
STR --> PREP -- : OrderCreationPlan{kind = EXISTING_SESSION | OPEN_NEW_SESSION}
PREP -> PREP : OrderSessionServingPolicy.requireAvailable(session)
break Phiên đã có đơn đang phục vụ (5a)
  PREP --> C : 409 TABLE_SESSION_HAS_SERVING_ORDER
  C --> UI : 409
  UI -> SEC : GET /api/v1/table-sessions/{sessionId}/active-order
  UI --> U : Mở đơn hiện tại → chuyển sang gọi thêm (SD29a)
end
loop Mỗi dòng món
  PREP -> MENU ++ : món theo itemId (giá bán, đơn vị, trạng thái)
  MENU -> DB : SELECT … FROM items
  MENU --> PREP --
  break Món ngừng bán / tạm hết (5e)
    PREP --> C : 409 ITEM_NOT_SELLABLE / ITEM_OUT_OF_STOCK
  end
  PREP -> PREP : OrderLineFactory.create() – chụp tên, đơn vị, đơn giá
end
PREP -> PREP : OrderCodeGenerator.generate(); OrderMoneyCalculator.recalculate()
break Tổng tiền vượt giới hạn
  PREP --> C : 409 ORDER_AMOUNT_LIMIT_EXCEEDED
end
PREP -> CONF : validate(order, lines) – kiểm tra trước khi ghi
PREP -> PER --++ : next.proceed()
group Giao dịch CSDL
  opt Bàn chưa có phiên (extend UC25)
    PER -> SEAT ++ : open(tableId, guestCount)
    ref over SEAT, SES : SD25 – mở phiên bàn (TableSessionOpeningOperation)
    break Bàn vừa được người khác mở (5f)
      SEAT --> C : 409 TABLE_ALREADY_OCCUPIED
    end
    SEAT --> PER -- : tableSessionId
  end
  PER -> ORD ++ : save(Order{orderCode, DINE_IN, WAITER, tableSessionId,\nstatus = OPEN, UNPAID, totals, idempotencyKey, requestHash})
  ORD -> DB : INSERT INTO orders (UNIQUE idempotency_key;\nmột đơn đang phục vụ / phiên)
  ORD --> PER --
  PER -> ITM ++ : saveAllAndFlush(lines)
  ITM -> DB : INSERT INTO order_items (status = PENDING)
  ITM --> PER --
  PER -> PER : OrderHistory.created()
  PER -> CONF ++ : confirm(order, lines)
  ref over CONF, DB : SD28c – gửi đơn xuống bếp:\nchụp công thức & giá vốn, giữ chỗ nguyên liệu, status = CONFIRMED
  break Thiếu tồn khả dụng / chưa có kho mặc định (7a)
    CONF --> C : 409 INSUFFICIENT_AVAILABLE_STOCK (kèm nguyên liệu thiếu)\n/ INVENTORY_DEFAULT_WAREHOUSE_REQUIRED – rollback toàn bộ
  end
  CONF --> PER --
  PER -> AUD : record(ORDER_CREATED)
  PER -> PUB : publish(ORDER_CREATED)
end
PER --> S -- : OrderResponse
S --> C -- : Result
C --> UI -- : 201 Created, Idempotency-Replayed: false
UI --> U -- : Đơn đã gửi bếp
PUB ->> MQ : (sau commit) SD00-E
MQ ->> KDS : /user/queue/kitchen-orders
KDS -> KDS : hiển thị các món PENDING mới
@enduml
```

---

## SD28b – Tạo đơn mang đi / lưu nháp (UC28, luồng 1a, 4a)

```plantuml
@startuml SD28b_TaoDonMangDi
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD28b – Tạo đơn mang đi / lưu nháp (UC28)

box "Frontend" #F7F7F7
  actor "Thu ngân / Phục vụ" as U
  boundary "Màn hình POS" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "OrderCommandController" as C
  control "OrderCreationService\n(OrderChain)" as S
  control "TakeawayOrderCreationStrategy" as STR
  control "OrderConfirmationOperation" as CONF
  control "OrderAudit" as AUD
  control "OrderEventPublisher" as PUB
  entity "Order" as ORD
  collections "OrderItem[]" as ITM
end box
database "PostgreSQL" as DB

U -> UI ++ : "Đơn mang đi" → tên / SĐT khách, chọn món
UI -> SEC ++ : POST /api/v1/orders {serviceType = TAKEAWAY, sourceChannel = CASHIER,\ncustomerName, customerPhone, items, submissionMode = SUBMIT | DRAFT}\nIdempotency-Key
ref over SEC : SD00-A (ORDER_CREATE; SUBMIT thêm ORDER_UPDATE)
SEC -> C --++ : create(request, key)
C -> S ++ : create(request, key, ip)
ref over S : SD00-B (ORDER_MANAGEMENT + POS_QUICK_ORDER)\nSD00-C (Idempotency-Key)
S -> STR ++ : plan(TAKEAWAY)
STR --> S --
break Đơn mang đi gắn bàn / phiên (5d)
  S --> C : 400 TAKEAWAY_TABLE_NOT_ALLOWED / TAKEAWAY_SESSION_NOT_ALLOWED
end
S -> S : kiểm tra món, chụp giá, tính tổng (như SD28a)
group Giao dịch CSDL
  S -> ORD : save(Order{TAKEAWAY, tableSessionId = null, status = OPEN})
  ORD -> DB : INSERT INTO orders
  S -> ITM : saveAllAndFlush → INSERT INTO order_items
  alt submissionMode = SUBMIT
    S -> CONF ++ : confirm(order, lines)
    ref over CONF : SD28c
    CONF --> S --
    S -> AUD : record(ORDER_CREATED, ORDER_CONFIRMED)
    S -> PUB : publish(ORDER_CREATED) → bếp nhận món
  else submissionMode = DRAFT (4a)
    S -> S : giữ status = OPEN – chưa gửi bếp, chưa giữ kho
    S -> AUD : record(ORDER_CREATED)
    S -> PUB : publish(ORDER_CREATED) → chỉ kênh orders
  end
end
S --> C -- : OrderResponse
C --> UI -- : 201 Created
UI --> U -- : Đơn mang đi (đã gửi bếp hoặc đang nháp)
@enduml
```

---

## SD28c – Gửi đơn xuống bếp: chụp công thức, giữ chỗ nguyên liệu (dùng chung)

Được gọi từ SD28a, SD28b, SD29a, SD29b (gửi bếp đơn nháp) và SD32 (duyệt yêu cầu QR).

```plantuml
@startuml SD28c_GuiBep
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD28c – Gửi đơn xuống bếp: chụp công thức & giá vốn, giữ chỗ nguyên liệu

box "Backend XayPOS" #FFFFFF
  control "Handler gọi\n(Persist / Append / QR)" as H
  control "OrderConfirmationOperation" as CONF
  control "OrderInventoryAllocationOperation" as ALLOC
  control "OrderRecipeSnapshotService" as SNAP
  control "OrderInventoryAllocationAdapter\n(module Inventory)" as INV
  control "LowStockAlertReconciliationService" as ALERT
  control "EntitlementService" as ENT
  entity "Order" as ORD
  collections "OrderItem[]" as ITM
  entity "Recipe + RecipeItem[]" as RCP
  collections "OrderItemRecipeSnapshot[] /\nOrderItemRecipeUsage[] /\nOrderCostSnapshot[]" as OS
  entity "Warehouse (mặc định)" as WH
  collections "InventoryBalance[]" as BAL
  collections "OrderItemInventoryAllocation[] /\nInventoryReservation[]" as RES
end box
database "PostgreSQL" as DB

H -> CONF ++ : confirm(order, acceptedLines)
CONF -> CONF : OrderLifecyclePolicy.requireEditable(order)\nmenu.requireSellable(lines), money.recalculate(order)
CONF -> ALLOC ++ : accept(order, acceptedLines, actor, now)
ALLOC -> SNAP ++ : capture(order, accepted, actor, now)
SNAP -> ENT ++ : getForRestaurant(restaurantId)
ENT --> SNAP -- : tính năng RECIPE_MANAGEMENT / INVENTORY_MANAGEMENT
loop Mỗi dòng món được chấp nhận
  SNAP -> RCP ++ : công thức đang hoạt động của món
  RCP -> DB : SELECT recipes, recipe_items, giá tham chiếu nguyên liệu
  RCP --> SNAP --
  alt Món áp dụng công thức và có công thức
    SNAP -> SNAP : status = CAPTURED, requiredQuantity = định lượng × số lượng
  else Món bán trực tiếp từ kho
    SNAP -> SNAP : directStockSnapshot = true
  else Không có công thức / tắt áp dụng / gói không có tính năng
    SNAP -> SNAP : status = NO_RECIPE | RECIPE_DISABLED | FEATURE_DISABLED
  end
  SNAP -> SNAP : giá vốn tham chiếu = Σ usage × referenceCost\n(thiếu giá → INCOMPLETE, vẫn cho gửi bếp)
end
SNAP -> OS ++ : saveAll(snapshot, usages, costSnapshot)
OS -> DB : INSERT INTO order_item_recipe_snapshots,\norder_item_recipe_usages, order_cost_snapshots (bất biến)
OS --> SNAP --
SNAP --> ALLOC -- : entitlement
ALLOC -> INV ++ : reserve(actor, orderId, decisions, inventoryEnabled)
alt Gói có INVENTORY_MANAGEMENT
  INV -> WH ++ : kho mặc định của nhà hàng
  WH --> INV --
  break Chưa có kho mặc định (7a)
    INV --> H : 409 INVENTORY_DEFAULT_WAREHOUSE_REQUIRED
  end
  INV -> BAL ++ : findAllInWarehousesForUpdate(warehouseId, ingredientIds)
  BAL -> DB : SELECT … FROM inventory_balances FOR UPDATE
  BAL --> INV --
  INV -> INV : available = quantity − reserved_quantity ≥ nhu cầu?
  break Thiếu tồn khả dụng (7a)
    INV --> H : 409 INSUFFICIENT_AVAILABLE_STOCK\n(chi tiết từng nguyên liệu thiếu) – rollback toàn bộ lệnh
  end
  INV -> RES ++ : saveAllAndFlush(allocation{status = RESERVED},\nreservation{quantity})
  RES -> DB : INSERT INTO order_item_inventory_allocations, inventory_reservations
  RES --> INV --
  INV -> BAL : reserved_quantity += nhu cầu → UPDATE inventory_balances
  INV -> ALERT : changed(balances) – cập nhật cảnh báo tồn thấp (SD49)
else Gói không có kho
  INV -> RES : allocation{status = SKIPPED}
end
INV --> ALLOC --
ALLOC --> CONF --
CONF -> ORD ++ : status = CONFIRMED, confirmedAt → saveAndFlush
ORD -> DB : UPDATE orders SET status, version = version + 1
ORD --> CONF --
CONF -> ITM : sentToKitchenAt = now → saveAll
CONF -> CONF : audit.record(ORDER_CONFIRMED)
CONF --> H -- : đơn đã gửi bếp
@enduml
```

---

## SD29a – Gọi thêm món vào đơn đang phục vụ (UC29)

```plantuml
@startuml SD29a_GoiThem
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD29a – Gọi thêm món vào đơn đang phục vụ (UC29)

box "Frontend" #F7F7F7
  actor "Phục vụ / Thu ngân /\nQuản lý" as U
  boundary "Màn hình POS\n(chi tiết đơn)" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "OrderCommandController" as C
  control "OrderCommandService" as CMD
  control "OrderAppendService" as S
  control "AddOrderItemsReplayHandler" as REP
  control "AddOrderItemsPrepareHandler" as PREP
  control "OrderAppendPolicy" as POL
  control "AddOrderItemsPersistHandler" as PER
  control "OrderConfirmationOperation" as CONF
  control "OrderAudit" as AUD
  control "OrderEventPublisher" as PUB
  entity "Order" as ORD
  collections "OrderItem[]" as ITM
  entity "OrderItemSubmission" as SUBM
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở đơn của bàn → "Gọi thêm"
U -> UI : Chọn món, số lượng → "Gửi bếp"
UI -> SEC ++ : POST /api/v1/orders/{orderId}/items\n{expectedVersion, items[], submissionMode = SUBMIT}\nIdempotency-Key
ref over SEC : SD00-A (ORDER_UPDATE)
SEC -> C --++ : addItems(orderId, request, key)
C -> CMD ++ : addItems(orderId, request, key, ip)
CMD -> S ++ : addItems(...)
S -> REP ++ : chain.execute(AddOrderItemsContext)
ref over REP : SD00-B (ORDER_MANAGEMENT + TABLE_MANAGEMENT | POS_QUICK_ORDER)
REP -> ORD ++ : findByIdAndRestaurantId(orderId) FOR UPDATE
ORD -> DB : SELECT … FOR UPDATE
ORD --> REP --
REP -> SUBM ++ : OrderAppendIdempotency – tìm lần gọi thêm cùng key
SUBM --> REP --
alt Đã xử lý cùng nội dung (E7)
  REP --> C : OrderResponse hiện tại (replay)
else Chưa có
  REP -> PREP --++ : next.proceed()
end
PREP -> POL ++ : requireAppendable(order, expectedVersion)
POL --> PREP --
break Lệch phiên bản (E6)
  PREP --> C : 409 CONCURRENT_ORDER_UPDATE
  C --> UI : 409
  UI --> U : "Đơn vừa thay đổi, tải lại"
end
break Đơn đã thanh toán (3a)
  PREP --> C : 409 ORDER_HAS_FINANCIAL_OBLIGATIONS
  UI <-- C : 409
  UI --> U : "Đơn đã thanh toán – hoàn tất rồi tạo đơn mới"
end
break Đơn đã hoàn tất / huỷ
  PREP --> C : 409 INVALID_ORDER_TRANSITION
end
PREP -> PREP : kiểm tra món còn bán, chụp giá (OrderLineFactory),\ntính lại tổng (OrderMoneyCalculator)
PREP -> PER --++ : next.proceed()
group Giao dịch CSDL
  PER -> ITM ++ : saveAllAndFlush(dòng mới, status = PENDING)
  ITM -> DB : INSERT INTO order_items
  ITM --> PER --
  PER -> SUBM : save(OrderItemSubmission{key, requestHash, itemIds})
  PER -> CONF ++ : confirm / accept(order, dòng mới)
  ref over CONF : SD28c – chỉ áp dụng cho các dòng mới
  CONF --> PER --
  PER -> ORD : tổng tiền mới, OrderServingStatusPolicy.aggregate()\n(ví dụ SERVED → PREPARING), version + 1
  ORD -> DB : UPDATE orders
  PER -> AUD : record(ORDER_ITEMS_ADDED)
  PER -> PUB : publish(ORDER_ITEMS_ADDED)
end
PER --> CMD -- : OrderResponse
CMD --> C -- : OrderResponse
C --> UI -- : 200 OK
ref over PUB, UI : SD00-E – bếp nhận các món mới
UI --> U -- : Đơn cập nhật, tổng tiền mới
@enduml
```

---

## SD29b – Sửa món chưa nấu / sửa đơn nháp / gửi bếp đơn nháp (UC29, luồng 2a–2c)

```plantuml
@startuml SD29b_SuaDon
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD29b – Sửa món chưa nấu / sửa đơn nháp / gửi bếp đơn nháp (UC29)

box "Frontend" #F7F7F7
  actor "Phục vụ / Thu ngân /\nQuản lý" as U
  boundary "Chi tiết đơn" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "OrderCommandController" as C
  control "OrderCommandService" as S
  control "OrderItemUpdateService\n(UpdateOrderItem chain)" as UPD
  control "OrderLifecyclePolicy" as LIFE
  control "OrderConfirmationOperation" as CONF
  control "OrderAudit" as AUD
  control "OrderEventPublisher" as PUB
  entity "Order" as ORD
  entity "OrderItem" as ITM
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở chi tiết đơn
alt Sửa số lượng / ghi chú một món (2a)
  UI -> SEC ++ : PATCH /api/v1/orders/{orderId}/items/{orderItemId}\n{expectedVersion, quantity, note}
  ref over SEC : SD00-A (ORDER_UPDATE)
  SEC -> C --++ : updateItem(...)
  C -> S ++ : updateItem(...)
  S -> UPD ++ : Guard → Prepare → Persist
  group Giao dịch CSDL
    UPD -> ORD : findByIdAndRestaurantId FOR UPDATE
    UPD -> LIFE : requireVersion(order, expectedVersion), requireUnpaid(order)
    UPD -> ITM ++ : findByIdAndRestaurantIdAndOrderId
    ITM --> UPD --
    UPD -> LIFE : requirePending(line)
    break Món đã bắt đầu nấu (2a-a)
      UPD --> C : 409 ORDER_ITEM_NOT_EDITABLE
      C --> UI : 409
      UI --> U : "Món đang được chế biến, không sửa được"
    end
    opt Món đã gửi bếp và đổi số lượng
      UPD -> UPD : nhả giữ chỗ cũ, giữ chỗ theo số lượng mới (SD28c)
    end
    UPD -> ITM : quantity, note, lineTotal → UPDATE order_items
    UPD -> ORD : tính lại tổng, version + 1 → UPDATE orders
    UPD -> AUD : record(ORDER_ITEM_UPDATED)
    UPD -> PUB : publish(ORDER_ITEM_UPDATED)
  end
  UPD --> S --
  S --> C --
  C --> UI -- : 200 OK
else Sửa thông tin đơn nháp (2b)
  UI -> SEC ++ : PATCH /api/v1/orders/{orderId}\n{expectedVersion, guestCount, customerName, customerPhone, note}
  ref over SEC : SD00-A (ORDER_UPDATE)
  SEC -> C --++ : update(...)
  C -> S ++ : update(...)
  group Giao dịch CSDL
    S -> ORD : FOR UPDATE → requireVersion → requireEditable
    break Đơn không còn nháp (2b-a)
      S --> C : 409 ORDER_NOT_EDITABLE
    end
    S -> ORD : cập nhật → UPDATE orders
    S -> AUD : record(ORDER_UPDATED)
  end
  S --> C --
  C --> UI -- : 200 OK
else Gửi bếp đơn nháp (2c)
  UI -> SEC ++ : POST /api/v1/orders/{orderId}/confirm {expectedVersion}
  ref over SEC : SD00-A (ORDER_UPDATE)
  SEC -> C --++ : confirm(...)
  C -> S ++ : confirm(...)
  group Giao dịch CSDL
    S -> ORD : FOR UPDATE → requireVersion → requireEditable
    S -> CONF ++ : confirm(order, các dòng PENDING)
    ref over CONF : SD28c
    CONF --> S --
    S -> PUB : publish(ORDER_CONFIRMED)
  end
  S --> C --
  C --> UI -- : 200 OK
end
UI --> U -- : Đơn đã cập nhật
@enduml
```

---

## SD30 – Huỷ món / huỷ đơn (UC30)

```plantuml
@startuml SD30_HuyMonHuyDon
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD30 – Huỷ món / huỷ đơn (UC30)

box "Frontend" #F7F7F7
  actor "Quản lý / Chủ\n(Phục vụ, Thu ngân: món nháp)" as U
  boundary "Chi tiết đơn" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "OrderCommandController" as C
  control "OrderCommandService" as S
  control "OrderLifecyclePolicy" as LIFE
  control "OrderInventoryAllocationOperation" as ALLOC
  control "OrderAudit" as AUD
  control "OrderEventPublisher" as PUB
  entity "Order" as ORD
  collections "OrderItem[]" as ITM
  collections "InventoryReservation[] /\nInventoryBalance[]" as INV
end box
database "PostgreSQL" as DB
box "Frontend" #F7F7F7
  boundary "Màn hình bếp" as KDS
end box

alt Huỷ một món (luồng chính)
  U -> UI ++ : Chọn món → "Huỷ món", nhập lý do
  UI -> SEC ++ : POST /api/v1/orders/{orderId}/items/{orderItemId}/cancel\n{expectedVersion, reason}
  ref over SEC : SD00-A (ORDER_UPDATE hoặc ORDER_CANCEL)
  SEC -> C --++ : cancelItem(...)
  C -> S ++ : cancelItem(...)
  ref over S : SD00-B (ORDER_MANAGEMENT)
  group Giao dịch CSDL
    S -> ORD ++ : findByIdAndRestaurantId FOR UPDATE
    ORD --> S --
    S -> LIFE ++ : requireVersion, requireLineCancellationState(order)
    LIFE --> S --
    break Đơn đã thanh toán (3b)
      S --> C : 409 ORDER_HAS_FINANCIAL_OBLIGATIONS
    end
    S -> LIFE ++ : requireLineCancellationPermission(order, actor)
    LIFE -> LIFE : đơn chưa gửi bếp → cần ORDER_UPDATE;\nđã gửi bếp → cần ORDER_CANCEL
    LIFE --> S --
    break Thiếu quyền tương ứng (2)
      S --> C : 403 FORBIDDEN
    end
    S -> ITM ++ : findById → requirePending(line)
    ITM --> S --
    break Món đã nấu / đã xong (3a)
      S --> C : 409 ORDER_ITEM_NOT_EDITABLE
      C --> UI : 409
      UI --> U : "Món đã được chế biến"
    end
    S -> ALLOC ++ : release(order, [line])
    ALLOC -> INV : reservation → RELEASED; balance.reserved_quantity −= …
    INV -> DB : UPDATE inventory_reservations, inventory_balances,\norder_item_inventory_allocations
    ALLOC --> S --
    S -> ITM : status = CANCELLED, cancelReason → UPDATE order_items
    S -> ORD : tính lại tổng, version + 1 → UPDATE orders
    S -> AUD : record(ORDER_ITEM_CANCELLED)
    S -> PUB : publish(ORDER_ITEM_CANCELLED)
  end
  S --> C --
  C --> UI -- : 200 OrderResponse
else Huỷ cả đơn (1a)
  U -> UI : "Huỷ đơn", nhập lý do
  UI -> SEC ++ : POST /api/v1/orders/{orderId}/cancel {expectedVersion, reason}
  ref over SEC : SD00-A (ORDER_CANCEL)
  SEC -> C --++ : cancel(...)
  C -> S ++ : cancel(...)
  group Giao dịch CSDL
    S -> ORD : FOR UPDATE → requireVersion
    S -> LIFE ++ : requireCancellable(order, lines)
    LIFE --> S --
    break Đơn không ở OPEN / CONFIRMED (1a-a)
      S --> C : 409 INVALID_ORDER_TRANSITION
    end
    break Có món đã nấu / đã xong
      S --> C : 409 ORDER_ITEM_NOT_EDITABLE
    end
    break Đã thanh toán
      S --> C : 409 ORDER_HAS_FINANCIAL_OBLIGATIONS
    end
    S -> ALLOC : release(order, mọi dòng PENDING) → nhả giữ chỗ kho
    S -> ITM : status = CANCELLED (mọi dòng) → UPDATE order_items
    S -> ORD : status = CANCELLED, cancelledAt, reason → UPDATE orders
    S -> AUD : record(ORDER_CANCELLED)
    S -> PUB : publish(ORDER_CANCELLED)
  end
  S --> C --
  C --> UI -- : 200 OrderResponse
end
ref over PUB, KDS : SD00-E
KDS -> KDS : món bị huỷ biến mất khỏi hàng chờ
UI --> U -- : Đơn cập nhật
@enduml
```

---

## SD31 – Tra cứu đơn hàng (UC31)

```plantuml
@startuml SD31_TraCuuDon
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD31 – Tra cứu đơn hàng (UC31)

box "Frontend" #F7F7F7
  actor "Nhân viên nhà hàng" as U
  boundary "Màn hình Đơn hàng" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "OrderQueryController" as C
  control "OrderQueryService" as Q
  control "OrderRecipeSnapshotController /\nOrderRecipeSnapshotQueryService" as RS
  control "OrderCostSnapshotController /\nOrderCostSnapshotQueryService" as CS
  control "InventoryAllocationController /\nInventoryAllocationQueryService" as AL
  entity "Order" as ORD
  collections "OrderItem[]" as ITM
  collections "Snapshot / Allocation" as SNP
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Đơn hàng", chọn bộ lọc (trạng thái, thanh toán,\nloại phục vụ, bàn, khoảng thời gian, mã đơn)
UI -> SEC ++ : GET /api/v1/orders?status&paymentStatus&serviceType&from&to&q&page
ref over SEC : SD00-A (ORDER_VIEW)
SEC -> C --++ : search(filter)
C -> Q ++ : search(filter)
ref over Q : SD00-B (ORDER_MANAGEMENT)
Q -> ORD ++ : tìm theo bộ lọc (phân trang)
ORD -> DB : SELECT … FROM orders WHERE restaurant_id = ? AND …
ORD --> Q --
Q --> C -- : Page<OrderSummaryResponse>
C --> UI -- : 200 OK
U -> UI : Chọn một đơn
UI -> SEC ++ : GET /api/v1/orders/{orderId}
SEC -> C --++ : detail(orderId)
C -> Q ++ : detail(orderId)
Q -> ORD : findByIdAndRestaurantId
break Đơn của nhà hàng khác / không tồn tại (E8)
  Q --> C : 404 ORDER_NOT_FOUND
end
Q -> ITM : findAllByRestaurantIdAndOrderIdOrderByLineNumberAsc
ITM -> DB : SELECT … FROM order_items
Q --> C -- : OrderResponse{món, trạng thái món, tiền, thanh toán, version}
C --> UI -- : 200 OK
opt Từ sơ đồ bàn (1a)
  UI -> SEC : GET /api/v1/table-sessions/{sessionId}/active-order
end
opt Có RECIPE_VIEW (3a)
  UI -> SEC ++ : GET …/orders/{orderId}/items/{itemId}/recipe-snapshot
  SEC -> RS --++ : snapshot công thức đã chụp
  RS -> SNP : SELECT order_item_recipe_snapshots, usages
  RS --> UI -- : 200 OK
end
opt Có REPORT_DETAIL_VIEW (3b)
  UI -> SEC ++ : GET …/items/{itemId}/cost-snapshot
  SEC -> CS --++ : snapshot giá vốn
  CS -> SNP : SELECT order_cost_snapshots
  CS --> UI -- : 200 OK
end
opt Có INVENTORY_VIEW (3c)
  UI -> SEC ++ : GET /api/v1/inventory/orders/{orderId}/items/{itemId}/allocation
  SEC -> AL --++ : tình trạng giữ chỗ / trừ kho
  AL -> SNP : SELECT order_item_inventory_allocations
  AL --> UI -- : 200 OK (RESERVED / CONSUMED / RELEASED / SKIPPED)
end
UI --> U -- : Chi tiết đơn
@enduml
```

---

## SD32 – Duyệt yêu cầu gọi món QR (UC32)

Hỗ trợ **duyệt một phần**: nhân viên có thể loại một số món (ví dụ món vừa hết) kèm lý do mà khách sẽ thấy.

```plantuml
@startuml SD32_DuyetQR
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 170
hide footbox
autonumber "<b>0."
title SD32 – Duyệt yêu cầu gọi món QR (UC32)

box "Frontend" #F7F7F7
  actor "Phục vụ / Thu ngân /\nQuản lý" as U
  boundary "Danh sách\nyêu cầu QR" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "QrStaffRequestController" as C
  control "QrStaffQueryService" as Q
  control "QrReviewContextService" as RV
  control "QrStaffDecisionService" as S
  control "QrApprovalReplayHandler" as REP
  control "QrApprovalReviewHandler" as REVH
  control "QrApprovalPrepareHandler" as PREP
  control "QrApprovalPersistHandler" as PER
  control "OrderQrApprovalOperation\n(module Order)" as OQA
  control "QrRequestAudit" as AUD
  control "QrRequestEventPublisher" as PUB
  entity "QrOrderRequest" as REQ
  collections "QrOrderRequestItem[]" as RI
  entity "TableSession / Order" as ORD
end box
database "PostgreSQL" as DB
queue "STOMP Broker /ws" as MQ

MQ ->> UI : /user/queue/qr-order-requests – "Có yêu cầu gọi món mới"
U -> UI ++ : Mở danh sách yêu cầu QR
UI -> SEC ++ : GET /api/v1/qr-order-requests?status=PENDING&tableId
ref over SEC : SD00-A (ORDER_VIEW)
SEC -> C --++ : search(filter)
C -> Q ++ : search(filter)
Q -> REQ : SELECT … FROM qr_order_requests
Q --> C -- : Page<QrStaffRequestSummary>
C --> UI -- : 200 OK
U -> UI : Chọn một yêu cầu
UI -> SEC ++ : GET /api/v1/qr-order-requests/{requestId}
SEC -> C --++ : detail(requestId)
C -> Q ++ : detail(requestId)
Q -> RI : các dòng món, tạm tính
Q -> RV ++ : inspect(request) – phiên / đơn sẽ gắn vào
RV -> ORD : phiên OPEN của bàn, đơn đang phục vụ
RV --> Q -- : reviewContext + reviewContextHash (SHA-256)
Q --> C -- : QrStaffRequestDetail{version, items, target, reviewContextHash}
C --> UI -- : 200 OK
UI --> U : Bàn / khách mang đi, món, số lượng, ghi chú, tạm tính
U -> UI : (tuỳ chọn) bỏ chọn món hết hàng + lý do → "Duyệt"
UI -> SEC ++ : POST /api/v1/qr-order-requests/{requestId}/approve\n{expectedRequestVersion, expectedReviewContextHash,\ntargetSessionId?, excludedItems[{requestItemId, reason}]}
ref over SEC : SD00-A (ORDER_CREATE + ORDER_UPDATE; mở phiên mới thêm TABLE_OPEN)
SEC -> C --++ : approve(requestId, body)
C -> S ++ : approve(requestId, body, ip)
S -> REQ ++ : access.lockApprove(requestId) FOR UPDATE
REQ -> DB : SELECT … FOR UPDATE
REQ --> S --
S -> REP ++ : chain.execute(QrApprovalContext)
alt Yêu cầu đã APPROVED trước đó (gửi lặp)
  REP --> C : QrApprovalResponse cũ (replay)
else Chưa duyệt
  REP -> REVH --++ : next.proceed()
end
REVH -> RV ++ : require(request, expectedVersion, expectedReviewContextHash)
RV --> REVH --
break Đã được người khác duyệt / từ chối (5a)
  REVH --> C : 409 INVALID_QR_REQUEST_TRANSITION /\nCONCURRENT_QR_REQUEST_UPDATE
end
break Hết hạn (5b)
  REVH --> C : 409 QR_ORDER_REQUEST_EXPIRED
end
break Phiên / đơn của bàn đã thay đổi kể từ lúc xem (5c)
  REVH --> C : 409 QR_REVIEW_CONTEXT_CHANGED / QR_REQUEST_SESSION_CHANGED
  C --> UI : 409
  UI --> U : "Bàn vừa thay đổi, hãy xem lại yêu cầu"
end
break Bàn đang thanh toán (5d)
  REVH --> C : 409 QR_ORDER_CHECKOUT_IN_PROGRESS
end
REVH -> PREP --++ : next.proceed()
PREP -> PREP : QrApprovalLinePolicy.decide(lines, excludedItems)\n→ included / excluded
break Loại hết mọi món
  PREP --> C : 400 VALIDATION_ERROR (phải giữ ít nhất một món – dùng "Từ chối")
end
PREP -> PREP : QrApprovalTargetPolicy.require() – gói còn QR_TABLE_ORDER / QR_STATIC_ORDER,\nQR bàn chưa bị tạo lại, món còn bán
PREP -> OQA ++ : prepare(target, includedLines)
OQA --> PREP -- : kế hoạch tạo đơn mới / gọi thêm
PREP -> PER --++ : next.proceed()
group Giao dịch CSDL
  PER -> OQA ++ : persist(plan)
  alt QR tại bàn
    OQA -> ORD : mở phiên nếu chưa có (SD25) → tạo đơn DINE_IN / QR_TABLE\nhoặc gọi thêm vào đơn đang phục vụ của phiên
  else QR mang đi
    OQA -> ORD : tạo đơn TAKEAWAY / QR_STATIC độc lập
  end
  ref over OQA : SD28c – gửi bếp các món được duyệt
  break Thiếu tồn nguyên liệu (6a)
    OQA --> C : 409 INSUFFICIENT_AVAILABLE_STOCK –\nrollback, yêu cầu vẫn PENDING
  end
  OQA --> PER -- : ApprovedOrder{orderId, orderCode, createdOrderItemIds}
  PER -> RI : dòng được duyệt → approvedOrderItemId;\ndòng bị loại → rejectedAt, rejectionReason
  RI -> DB : UPDATE qr_order_request_items
  PER -> REQ : status = APPROVED, approvedOrderId, approvedAmount,\napprovedBy, approvedAt → saveAndFlush
  REQ -> DB : UPDATE qr_order_requests
  PER -> AUD : recordApproval(QR_ORDER_REQUEST_APPROVED)
  PER -> PUB : publish(QR_ORDER_REQUEST_APPROVED) + ORDER_CREATED / ORDER_ITEMS_ADDED
end
PER --> S -- : QrApprovalResponse
S --> C -- : QrApprovalResponse
C --> UI -- : 200 OK
ref over PUB, MQ : SD00-E – bếp nhận món; các máy POS cập nhật danh sách yêu cầu
UI --> U -- : "Đã duyệt – đơn {orderCode}"
note over REQ : Khách thấy "Đã xác nhận" (+ món bị loại kèm lý do) ở SD44
@enduml
```

---

## SD33 – Từ chối yêu cầu gọi món QR (UC33)

```plantuml
@startuml SD33_TuChoiQR
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD33 – Từ chối yêu cầu gọi món QR (UC33)

box "Frontend" #F7F7F7
  actor "Phục vụ / Thu ngân /\nQuản lý" as U
  boundary "Chi tiết yêu cầu QR" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "QrStaffRequestController" as C
  control "QrStaffDecisionService" as S
  control "QrRequestAudit" as AUD
  control "QrRequestEventPublisher" as PUB
  entity "QrOrderRequest" as REQ
end box
database "PostgreSQL" as DB

U -> UI ++ : Xem chi tiết yêu cầu (như SD32 bước 6–11) → "Từ chối"
U -> UI : Nhập lý do (bắt buộc) → xác nhận
UI -> SEC ++ : POST /api/v1/qr-order-requests/{requestId}/reject\n{expectedRequestVersion, reason}
ref over SEC : SD00-A (ORDER_UPDATE)
SEC -> C --++ : reject(requestId, body)
C -> C : @Valid (reason không rỗng, ≤ 1000 ký tự)
break Thiếu lý do (2a)
  C --> UI : 400 VALIDATION_ERROR
end
C -> S ++ : reject(requestId, body, ip)
group Giao dịch CSDL
  S -> REQ ++ : access.lockReject(requestId) FOR UPDATE
  REQ -> DB : SELECT … FOR UPDATE
  REQ --> S --
  alt Đã REJECTED với cùng nội dung (gửi lặp)
    S --> C : kết quả hiện tại
  else Không còn PENDING / lệch version (3a)
    S --> C : 409 INVALID_QR_REQUEST_TRANSITION / CONCURRENT_QR_REQUEST_UPDATE
    C --> UI : 409
    UI --> U : "Yêu cầu đã được người khác xử lý"
  else PENDING
    S -> REQ : status = REJECTED, rejectedBy, rejectedAt, rejectionReason\n→ saveAndFlush
    REQ -> DB : UPDATE qr_order_requests
    S -> AUD : record(QR_ORDER_REQUEST_REJECTED)
    S -> PUB : publish(QR_ORDER_REQUEST_REJECTED)
  end
end
S --> C -- : QrStaffRequestSummary
C --> UI -- : 200 OK
ref over PUB : SD00-E – các máy POS bỏ yêu cầu khỏi danh sách chờ
UI --> U -- : Yêu cầu chuyển "Đã từ chối"
note over REQ : Không tạo đơn, không giữ kho.\nKhách thấy "Bị từ chối: <lý do>" ở SD44
@enduml
```

---

## SD34 – Xác nhận đã phục vụ (UC34)

```plantuml
@startuml SD34_DaPhucVu
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD34 – Xác nhận đã phục vụ (UC34)

box "Frontend" #F7F7F7
  actor "Phục vụ / Thu ngân /\nBếp / Quản lý" as U
  boundary "Màn hình POS /\nPhục vụ" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "OrderCommandController" as C
  control "OrderItemTransitionService" as S1
  control "OrderBulkItemTransitionService" as S2
  control "OrderItemTransitionPolicy /\nOrderBulkItemTransitionPolicy" as POL
  control "OrderServingStatusPolicy" as AGG
  control "OrderAudit" as AUD
  control "OrderEventPublisher" as PUB
  entity "Order" as ORD
  collections "OrderItem[]" as ITM
end box
database "PostgreSQL" as DB
queue "STOMP Broker /ws" as MQ

MQ ->> UI : /user/queue/orders – món đã xong (từ SD38)
U -> UI ++ : Mang món ra cho khách
alt Một món (luồng chính)
  U -> UI : Chọn món → "Đã phục vụ"
  UI -> SEC ++ : POST /api/v1/orders/{orderId}/items/{itemId}/mark-served\n{expectedOrderVersion}
  ref over SEC : SD00-A (ORDER_MARK_SERVED)
  SEC -> C --++ : markServed(orderId, itemId, request)
  C -> S1 ++ : transition(orderId, itemId, READY → SERVED)
  ref over S1 : SD00-B (ORDER_MANAGEMENT)
  group Giao dịch CSDL
    S1 -> ORD ++ : findByIdAndRestaurantId FOR UPDATE
    ORD --> S1 --
    S1 -> POL : requireSubmitted(order), requireVersion
    S1 -> ITM ++ : findByIdAndRestaurantIdAndOrderId
    ITM --> S1 --
    S1 -> POL ++ : requireTransition(current, READY, SERVED)
    POL --> S1 --
    alt current = SERVED (gửi lặp, 3b)
      S1 --> C : đơn hiện tại – không ghi lịch sử mới
    else current ≠ READY (3a)
      S1 --> C : 409 INVALID_ORDER_ITEM_TRANSITION
      C --> UI : 409
    else READY
      S1 -> ITM : status = SERVED, servedAt → save
      S1 -> S1 : OrderHistory.transitioned(READY → SERVED)
      S1 -> AGG ++ : aggregate(lines)
      AGG --> S1 -- : mọi món còn sống đã SERVED → order.status = SERVED
      S1 -> ORD : saveAndFlush (version + 1)
      S1 -> AUD : record(ORDER_ITEM_SERVED)
      S1 -> PUB : publish(ORDER_ITEM_SERVED)
    end
  end
  S1 --> C --
  C --> UI -- : 200 OrderResponse
else Phục vụ tất cả (2a)
  U -> UI : "Phục vụ tất cả"
  UI -> SEC ++ : POST /api/v1/orders/{orderId}/mark-served {expectedOrderVersion}
  ref over SEC : SD00-A (ORDER_MARK_SERVED)
  SEC -> C --++ : markAllServed(orderId, request)
  C -> S2 ++ : markServed(orderId, expectedOrderVersion)
  group Giao dịch CSDL
    S2 -> ORD : FOR UPDATE → requireVersion
    S2 -> POL : servedItems(lines) – mọi món chưa huỷ, chưa SERVED
    break Đơn không còn món nào
      S2 --> C : 409 EMPTY_ORDER
    end
    opt Có món còn PENDING
      S2 -> S2 : trừ kho cho món PENDING (như SD37)
    end
    S2 -> ITM : status = SERVED (nguyên tử) → UPDATE order_items
    S2 -> ORD : status = SERVED → UPDATE orders
    S2 -> AUD : record(ORDER_ITEMS_MARKED_SERVED)
    S2 -> PUB : publish(ORDER_ITEMS_MARKED_SERVED)
  end
  S2 --> C --
  C --> UI -- : 200 OrderResponse
end
ref over PUB, MQ : SD00-E
UI --> U -- : Món / đơn hiển thị "Đã phục vụ"
@enduml
```

---

## SD35 – Hoàn tất đơn hàng (UC35)

```plantuml
@startuml SD35_HoanTatDon
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD35 – Hoàn tất đơn hàng (UC35)

box "Frontend" #F7F7F7
  actor "Phục vụ / Thu ngân /\nQuản lý" as U
  boundary "Chi tiết đơn" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "OrderCommandController" as C
  control "OrderCompletionService" as S
  control "OrderCompletionPolicy" as POL
  control "OrderInventoryAllocationOperation" as INV
  control "OrderSessionClosureAdapter\n→ TableSessionClosureOperation" as CLOSE
  control "OrderAudit" as AUD
  control "OrderEventPublisher" as PUB
  entity "Order" as ORD
  collections "OrderItem[]" as ITM
  entity "TableSession" as SES
end box
database "PostgreSQL" as DB

U -> UI ++ : Sau khi thanh toán (SD39) → "Hoàn tất đơn"
UI -> SEC ++ : POST /api/v1/orders/{orderId}/complete {expectedVersion}
ref over SEC : SD00-A (ORDER_COMPLETE; đơn tại bàn thêm TABLE_CLOSE)
SEC -> C --++ : complete(orderId, request)
C -> S ++ : complete(orderId, request, ip)
ref over S : SD00-B (ORDER_MANAGEMENT)
group Giao dịch CSDL
  S -> ORD ++ : access.lock(orderId) FOR UPDATE
  ORD -> DB : SELECT … FOR UPDATE
  ORD --> S --
  alt Đơn đã COMPLETED và phiên đã CLOSED (2c)
    S --> C : đơn hiện tại (no-op)
  end
  S -> S : lifecycle.requireVersion(order, expectedVersion)
  S -> ITM ++ : findAllByRestaurantIdAndOrderIdOrderByLineNumberAsc
  ITM --> S --
  S -> POL ++ : requireCompletable(order, lines)
  POL --> S --
  break Chưa thanh toán đủ (2a)
    S --> C : 409 ORDER_NOT_PAID
    C --> UI : 409
    UI --> U : "Đơn chưa được thanh toán"
  end
  break Còn món chưa phục vụ (2b)
    S --> C : 409 ORDER_NOT_READY_FOR_COMPLETION
  end
  S -> INV : validate(lines) – không còn nguyên liệu RESERVED bị bỏ quên
  S -> ORD : status = COMPLETED, completedAt → saveAndFlush
  ORD -> DB : UPDATE orders
  opt Đơn tại bàn (DINE_IN)
    S -> POL : requireTableSession(order), requireOpenSession
    S -> CLOSE ++ : close(order.tableSessionId)
    CLOSE -> SES ++ : FOR UPDATE → mọi đơn của phiên đã hoàn tất / huỷ?
    SES --> CLOSE --
    CLOSE -> SES : status = CLOSED, closedAt → UPDATE table_sessions
    CLOSE -> CLOSE : QrLifecycleService.invalidateTable() – huỷ yêu cầu QR chờ
    CLOSE -> AUD : record(TABLE_SESSION_CLOSED)
    CLOSE --> S --
  end
  S -> AUD : record(ORDER_COMPLETED)
  S -> PUB : publish(ORDER_COMPLETED)
end
S --> C -- : OrderResponse
C --> UI -- : 200 OK
ref over PUB : SD00-E
UI --> U -- : Đơn "Hoàn tất"; bàn trở về trống
@enduml
```
