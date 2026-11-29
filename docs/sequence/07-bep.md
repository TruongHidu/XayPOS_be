# Sequence diagram – Nhóm 7: Màn hình bếp – KDS (SD36–SD38)

Quy ước lifeline và các đoạn `ref` SD00-A…E: xem [00-quy-uoc.md](00-quy-uoc.md).

---

## SD36 – Xem hàng chờ bếp & nhận món mới realtime (UC36)

```plantuml
@startuml SD36_HangChoBep
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD36 – Xem hàng chờ bếp & nhận món mới realtime (UC36)

box "Frontend" #F7F7F7
  actor "Nhân viên bếp" as U
  boundary "Màn hình bếp\n(KDS)" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "KitchenQueueController" as C
  control "KitchenQueueQueryService" as Q
  control "RealtimeHandshakeGuard" as HS
  control "RealtimeInboundInterceptor" as IN
  control "RealtimeAccess" as ACC
  control "RealtimeSessions" as RS
  collections "OrderItem[] + Order" as ITM
end box
database "PostgreSQL" as DB
queue "STOMP Broker /ws" as MQ

U -> UI ++ : Mở màn hình bếp
UI -> SEC ++ : GET /api/v1/kitchen/items?status=PENDING,COOKING,READY&page
ref over SEC : SD00-A (KITCHEN_VIEW)
SEC -> C --++ : search(filter)
C -> Q ++ : search(filter)
ref over Q : SD00-B (KITCHEN_DISPLAY)
Q -> ITM ++ : món của các đơn đã gửi bếp, chưa phục vụ
ITM -> DB : SELECT oi.*, o.order_code, bàn FROM order_items oi JOIN orders o\nWHERE oi.status IN (…) ORDER BY sent_to_kitchen_at
ITM --> Q --
Q --> C -- : Page<KitchenQueueItemResponse{món, số lượng, ghi chú,\nbàn / mã đơn, thời điểm gửi, trạng thái}>
C --> UI -- : 200 OK
UI --> U : Hàng chờ theo thứ tự gửi bếp
== Kết nối realtime (include) ==
UI -> HS ++ : WebSocket CONNECT /ws (Authorization: Bearer)
HS -> HS : xác thực JWT, tài khoản & nhà hàng đang hoạt động
break Token không hợp lệ
  HS --> UI : từ chối handshake
end
HS -> RS : đăng ký phiên (userId, restaurantId)
HS --> UI -- : CONNECTED
UI -> IN ++ : SUBSCRIBE /user/queue/kitchen-orders
IN -> ACC ++ : canSubscribe(user, KITCHEN)
ACC --> IN -- : KITCHEN_VIEW + KITCHEN_DISPLAY
break Không đủ quyền / tính năng
  IN --> UI : ERROR frame (RealtimeRejected)
end
IN --> UI -- : đã đăng ký
loop Khi có đơn mới, gọi thêm, huỷ món, duyệt QR… (SD00-E)
  MQ ->> UI : MESSAGE {type, orderId, version}
  UI -> SEC ++ : GET /api/v1/kitchen/items (tải lại hàng chờ)
  SEC --> UI -- : 200 OK
  UI --> U : Hàng chờ cập nhật (âm báo món mới)
end
opt Mất kết nối realtime (4a)
  UI -> UI : tự kết nối lại (backoff) rồi tải lại toàn bộ hàng chờ
end
opt Bếp báo hết nguyên liệu cho một món (4b)
  U -> UI : Đánh dấu món "Tạm hết" → SD19 (cần MENU_AVAILABILITY_UPDATE)
end
UI --> U -- : 
@enduml
```

---

## SD37 – Bắt đầu chế biến (UC37)

```plantuml
@startuml SD37_BatDauNau
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD37 – Bắt đầu chế biến & trừ kho theo công thức (UC37)

box "Frontend" #F7F7F7
  actor "Nhân viên bếp" as U
  boundary "Màn hình bếp" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "OrderCommandController" as C
  control "OrderItemTransitionService" as S
  control "OrderItemTransitionPolicy" as POL
  control "OrderInventoryAllocationOperation" as ALLOC
  control "OrderInventoryAllocationAdapter\n(module Inventory)" as INV
  control "LowStockAlertReconciliationService" as ALERT
  control "OrderServingStatusPolicy" as AGG
  control "OrderAudit" as AUD
  control "OrderEventPublisher" as PUB
  entity "Restaurant" as RES
  entity "Order" as ORD
  entity "OrderItem" as ITM
  collections "OrderItemInventoryAllocation[] /\nInventoryReservation[]" as AL
  collections "InventoryBalance[]" as BAL
  collections "InventoryTransaction[]" as TX
end box
database "PostgreSQL" as DB

U -> UI ++ : Chọn món → "Bắt đầu nấu"
UI -> SEC ++ : POST /api/v1/orders/{orderId}/items/{itemId}/start-cooking\n{expectedOrderVersion}
ref over SEC : SD00-A (KITCHEN_START_COOKING)
SEC -> C --++ : startCooking(orderId, itemId, request)
C -> S ++ : transition(orderId, itemId, PENDING → COOKING)
S -> S : features.requireFeature(KITCHEN_DISPLAY) (SD00-B)
group Giao dịch CSDL
  S -> RES : restaurants.findByIdForUpdate(restaurantId)
  S -> ORD ++ : findByIdAndRestaurantId FOR UPDATE
  ORD --> S --
  S -> POL : requireSubmitted(order), lifecycle.requireVersion
  break Lệch phiên bản (E6)
    S --> C : 409 CONCURRENT_ORDER_UPDATE
  end
  S -> ITM ++ : findByIdAndRestaurantIdAndOrderId
  ITM --> S --
  S -> POL ++ : requireTransition(current, PENDING, COOKING)
  POL --> S --
  alt current = COOKING (gửi lặp)
    S --> C : đơn hiện tại – không ghi gì
  else Món đã huỷ / đã xong (2a)
    S --> C : 409 INVALID_ORDER_ITEM_TRANSITION
    C --> UI : 409
    UI --> U : "Món đã bị huỷ hoặc đã xong"
  else PENDING
    S -> ALLOC ++ : consume(order, [itemId])
    ALLOC -> INV ++ : consume(actor, orderId, itemIds)
    INV -> AL ++ : findAllForUpdate(itemIds) – allocation RESERVED
    AL --> INV --
    opt Allocation RESERVED (gói có kho)
      INV -> BAL ++ : findAllInWarehousesForUpdate(...)
      BAL --> INV --
      INV -> BAL : quantity −= dùng, reserved_quantity −= dùng\n→ UPDATE inventory_balances
      INV -> TX ++ : append(RECIPE_USE | DIRECT_USE, −quantity, nguồn = ORDER_ITEM)
      TX -> DB : INSERT INTO inventory_transactions (append-only)
      TX --> INV --
      INV -> AL : allocation CONSUMED, reservation CONSUMED → UPDATE
      INV -> ALERT ++ : changed(balances)
      ALERT -> ALERT : tồn khả dụng < ngưỡng? → mở / cập nhật LowStockAlert
      ref over ALERT : SD49 – cảnh báo sắp hết hàng (realtime inventory-alerts)
      ALERT --> INV --
    end
    INV --> ALLOC --
    ALLOC --> S --
    S -> ITM : status = COOKING, cookingStartedAt → save
    S -> S : OrderHistory.transitioned(PENDING → COOKING)
    S -> AGG ++ : aggregate(lines)
    AGG --> S -- : order.status = PREPARING
    S -> ORD : saveAndFlush (version + 1)
    S -> AUD : record(ORDER_ITEM_COOKING)
    S -> PUB : publish(ORDER_ITEM_COOKING)
  end
end
S --> C -- : OrderResponse
C --> UI -- : 200 OK
ref over PUB, UI : SD00-E – POS thấy món "Đang nấu"
UI --> U -- : Món chuyển cột "Đang nấu" (không còn huỷ được)
@enduml
```

---

## SD38 – Báo món đã xong (UC38)

```plantuml
@startuml SD38_BaoMonXong
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD38 – Báo món đã xong (UC38)

box "Frontend" #F7F7F7
  actor "Nhân viên bếp /\nThu ngân / Quản lý" as U
  boundary "Màn hình bếp" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "OrderCommandController" as C
  control "OrderItemTransitionService" as S1
  control "OrderBulkItemTransitionService" as S2
  control "OrderBulkItemTransitionPolicy" as BPOL
  control "OrderInventoryAllocationOperation" as ALLOC
  control "OrderServingStatusPolicy" as AGG
  control "OrderAudit" as AUD
  control "OrderEventPublisher" as PUB
  entity "Order" as ORD
  collections "OrderItem[]" as ITM
end box
database "PostgreSQL" as DB
queue "STOMP Broker /ws" as MQ
box "Frontend" #F7F7F7
  boundary "Màn hình POS /\nPhục vụ" as POS
end box

alt Báo xong một món (luồng chính)
  U -> UI ++ : Chọn món đang nấu → "Xong"
  UI -> SEC ++ : POST /api/v1/orders/{orderId}/items/{itemId}/mark-ready\n{expectedOrderVersion}
  ref over SEC : SD00-A (KITCHEN_MARK_READY)
  SEC -> C --++ : markReady(orderId, itemId, request)
  C -> S1 ++ : transition(orderId, itemId, COOKING → READY)
  group Giao dịch CSDL
    S1 -> ORD : FOR UPDATE → requireSubmitted → requireVersion
    S1 -> ITM : findByIdAndRestaurantIdAndOrderId
    S1 -> S1 : requireTransition(current, COOKING, READY)
    alt current = READY (gửi lặp, 2b)
      S1 --> C : đơn hiện tại – không ghi lịch sử
    else Món đã huỷ / đã phục vụ (2a)
      S1 --> C : 409 INVALID_ORDER_ITEM_TRANSITION
    else COOKING
      S1 -> ITM : status = READY, readyAt → save
      S1 -> AGG ++ : aggregate(lines)
      AGG --> S1 -- : mọi món còn sống đã READY → order.status = READY
      S1 -> ORD : saveAndFlush (version + 1)
      S1 -> AUD : record(ORDER_ITEM_READY)
      S1 -> PUB : publish(ORDER_ITEM_READY)
    end
  end
  S1 --> C --
  C --> UI -- : 200 OrderResponse
else Báo xong cả đơn (1a)
  U -> UI : Chọn đơn → "Xong tất cả"
  UI -> SEC ++ : POST /api/v1/orders/{orderId}/mark-ready {expectedOrderVersion}
  ref over SEC : SD00-A (KITCHEN_MARK_READY)
  SEC -> C --++ : markAllReady(orderId, request)
  C -> S2 ++ : markReady(orderId, expectedOrderVersion)
  group Giao dịch CSDL (nguyên tử)
    S2 -> ORD : FOR UPDATE → requireVersion
    S2 -> ITM : findAllByRestaurantIdAndOrderIdOrderByLineNumberAsc
    S2 -> BPOL ++ : readyItems(lines) – chọn món PENDING / COOKING
    BPOL --> S2 --
    break Có món ở trạng thái không hợp lệ
      S2 --> C : 409 INVALID_ORDER_ITEM_TRANSITION
    end
    opt Có món còn PENDING (bỏ qua bước nấu)
      S2 -> ALLOC : consume(order, món PENDING) – trừ kho như SD37
    end
    S2 -> ITM : status = READY (tất cả) → UPDATE order_items
    S2 -> ORD : status = READY → UPDATE orders
    S2 -> AUD : record(ORDER_ITEMS_MARKED_READY)
    S2 -> PUB : publish(ORDER_ITEMS_MARKED_READY)
  end
  S2 --> C --
  C --> UI -- : 200 OrderResponse
end
PUB ->> MQ : (sau commit) SD00-E
MQ ->> POS : /user/queue/orders – món đã xong
POS -> POS : báo phục vụ mang món ra (SD34)
UI --> U -- : Món chuyển cột "Đã xong"
@enduml
```
