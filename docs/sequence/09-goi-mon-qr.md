# Sequence diagram – Nhóm 9: Thực khách gọi món qua QR (SD42–SD44)

Quy ước lifeline và các đoạn `ref` SD00-A…E: xem [00-quy-uoc.md](00-quy-uoc.md).

Các API của nhóm này là **API công khai**: không dùng JWT, không qua SD00-A. Thực khách được nhận diện bằng QR token trên đường dẫn và **guest token** (header `X-QR-Guest-Token`) do hệ thống cấp. Gọi món qua QR chỉ mở khi cả gói dịch vụ có tính năng (`QR_TABLE_ORDER` / `QR_STATIC_ORDER`) **và** chủ nhà hàng đang bật công tắc gọi món QR tương ứng.

---

## SD42 – Xem thực đơn qua QR (UC42)

```plantuml
@startuml SD42_ThucDonQR
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD42 – Xem thực đơn qua QR (UC42)

box "Frontend" #F7F7F7
  actor "Thực khách" as G
  boundary "Trang thực đơn\n(trình duyệt điện thoại)" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "PublicQrMenuController /\nPublicRestaurantMenuController" as C
  control "PublicQrMenuQueryService /\nPublicRestaurantMenuQueryService" as Q
  control "PublicTableQrResolver /\nPublicRestaurantMenuResolver" as RSV
  control "PublicQrMenuAccessPolicy /\nPublicMenuAccessPolicy" as POL
  control "EntitlementService" as ENT
  control "PublicMenuReadService" as READ
  control "PublicMenuVisibilityPolicy" as VIS
  control "PublicMenuResponseMapper" as MAP
  entity "RestaurantTable" as TBL
  entity "Restaurant" as RES
  collections "ItemGroup[] / Item[]" as MENU
end box
database "PostgreSQL" as DB

G -> UI ++ : Quét QR bằng camera
alt QR tại bàn
  UI -> C ++ : GET /api/v1/public/menu/tables/{qrToken}
else QR chung / mang đi
  UI -> C : GET /api/v1/public/menu/restaurants/{menuToken}
end
C -> Q ++ : context(token)
Q -> RSV ++ : resolve(token)
RSV -> TBL ++ : findByQrToken(token) (QR bàn)
TBL -> DB : SELECT … FROM restaurant_tables WHERE qr_token = ?
TBL --> RSV --
RSV -> RES ++ : findById(restaurantId) / findByPublicMenuToken(token)
RES -> DB : SELECT … FROM restaurants
RES --> RSV --
RSV --> Q -- : (restaurant, table?)
break Token không tồn tại / QR đã bị tạo lại (2a)
  Q --> C : 404 QR_MENU_NOT_FOUND / PUBLIC_MENU_NOT_FOUND
  C --> UI : 404
  UI --> G : "Mã QR không còn hiệu lực, vui lòng liên hệ nhân viên"
end
Q -> POL ++ : requireAvailable(restaurant, table)
POL -> ENT ++ : findForRestaurant(restaurantId)
ENT --> POL -- : gói hiệu lực + tính năng QR_MENU_VIEW
POL --> Q --
break Bàn tắt / nhà hàng bị khoá / gói hết hạn hoặc không có tính năng (2b)
  Q --> C : QR_MENU_UNAVAILABLE / PUBLIC_MENU_UNAVAILABLE
  C --> UI : lỗi không khả dụng
  UI --> G : "Thực đơn tạm thời không khả dụng"
end
Q --> C -- : PublicQrMenuResponse{tên nhà hàng, bàn, tiền tệ,\nnhóm món, gọi món QR có bật không}
C --> UI -- : 200 OK (Cache-Control: no-store)
UI --> G : Tên quán, số bàn, các nhóm món
G -> UI : Chọn nhóm / tìm kiếm
UI -> C ++ : GET …/{token}/items?groupId&q&page
C -> Q ++ : items(token, filter)
Q -> READ ++ : read(restaurantId, filter)
READ -> MENU ++ : món đang hoạt động thuộc nhóm đang hoạt động
MENU -> DB : SELECT … FROM items JOIN item_groups\nWHERE items.active AND item_groups.active AND item_type = 'MENU_ITEM'
MENU --> READ --
READ -> VIS : lọc món được hiển thị công khai
READ --> Q --
Q -> MAP : toPublic(items) – chỉ tên, ảnh, mô tả, giá, còn / hết\n(không có giá vốn, công thức, tồn kho)
Q --> C -- : Page<PublicMenuItemResponse>
C --> UI -- : 200 OK
UI --> G -- : Danh sách món, món "Tạm hết" bị làm mờ
@enduml
```

---

## SD43 – Gửi yêu cầu gọi món qua QR (UC43)

```plantuml
@startuml SD43_GuiYeuCauQR
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 170
hide footbox
autonumber "<b>0."
title SD43 – Gửi yêu cầu gọi món qua QR (UC43)

box "Frontend" #F7F7F7
  actor "Thực khách" as G
  boundary "Trang thực đơn\n+ Giỏ món" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "QrOrderBodyLimitFilter /\nQrOrderNoStoreFilter" as F
  control "PublicQrOrderController" as C
  control "QrGuestAccessService" as ACC
  control "QrRateLimiter" as RL
  control "QrScopePolicy +\nQrPublicOrderingAvailabilityAdapter" as SCOPE
  control "QrGuestSubmissionService" as S
  control "QrCheckout (QrOrderCheckoutQueryAdapter)" as CHK
  control "QrQuoteService" as QUOTE
  control "QrRequestAudit" as AUD
  control "QrRequestEventPublisher" as PUB
  entity "RestaurantTable / Restaurant" as SRC
  entity "QrGuestAuthorization" as GRANT
  entity "QrOrderRequest" as REQ
  collections "QrOrderRequestItem[]" as RI
end box
database "PostgreSQL" as DB
queue "STOMP Broker /ws" as MQ
box "Frontend" #F7F7F7
  boundary "Máy POS\ncủa nhân viên" as POS
end box

G -> UI ++ : Thêm món vào giỏ, chỉnh số lượng, ghi chú (đang ở SD42)
== Nhận mã truy cập khách (include, lần gửi đầu tiên) ==
alt QR tại bàn
  UI -> F ++ : POST /api/v1/public/qr-order/tables/{qrToken}/guest-access
else QR mang đi
  UI -> F : POST /api/v1/public/qr-order/restaurants/{menuToken}/guest-access
end
F -> C --++ : guestAccess(token)
C -> ACC ++ : mintTable(qrToken) / mintRestaurant(menuToken)
ACC -> RL ++ : mint(clientIp)
RL --> ACC --
break Cấp token quá nhiều (4a)
  ACC --> C : 429 QR_RATE_LIMIT_EXCEEDED
end
ACC -> SRC ++ : tableResolver / restaurantResolver.resolve(token)
SRC -> DB : SELECT restaurant_tables / restaurants
SRC --> ACC --
ACC -> SCOPE ++ : validate(scope) – nhà hàng ACTIVE, bàn hoạt động,\ngói có QR_TABLE_ORDER / QR_STATIC_ORDER,\ncông tắc qr_table / qr_takeaway_ordering_enabled = true
SCOPE --> ACC --
break QR không hợp lệ / gọi món QR không mở (4c)
  ACC --> C : 403 QR_ORDER_UNAVAILABLE / 404 QR_MENU_NOT_FOUND
  C --> UI : lỗi
  UI --> G : "Quán chưa mở gọi món qua QR, vui lòng gọi nhân viên"
end
ACC -> ACC : tokens.generate() → guest token ngẫu nhiên
ACC -> GRANT ++ : saveAndFlush(QrGuestAuthorization{entryType, restaurantId,\ntableId, tableAccessEpoch, tokenHash, expiresAt})
GRANT -> DB : INSERT INTO qr_guest_authorizations
GRANT --> ACC --
ACC --> C -- : QrGuestAccessResponse{guestToken, expiresAt}
C --> UI -- : 200 OK (no-store)
UI -> UI : giữ guest token trong bộ nhớ (không đặt trên URL)
== Gửi yêu cầu ==
G -> UI : "Gửi yêu cầu" (mang đi: nhập tên người nhận, SĐT tuỳ chọn)
UI -> F ++ : POST /api/v1/public/qr-order/requests\nX-QR-Guest-Token, Idempotency-Key\n{customerName?, customerPhone?, note, items[{itemId, quantity, note}]}
F -> F : giới hạn thân request 32 KiB
break Nội dung quá lớn (4b)
  F --> UI : 413 QR_REQUEST_BODY_TOO_LARGE
end
F -> C --++ : submit(guestToken, key, body)
C -> S ++ : submit(guestToken, key, body, ip)
S -> ACC ++ : require(guestToken)
ACC -> GRANT ++ : findByTokenHash(hash(guestToken))
GRANT --> ACC --
ACC --> S -- : grant
break Token sai / hết hạn / QR bàn đã bị tạo lại (2a)
  S --> C : 401 QR_GUEST_ACCESS_INVALID
  C --> UI : 401
  UI -> UI : xin lại guest token rồi gửi lại
end
S -> RL ++ : submit(guestId, clientIp)
RL --> S --
break Gửi quá nhiều yêu cầu (4a)
  S --> C : 429 QR_RATE_LIMIT_EXCEEDED
end
S -> REQ ++ : findByRestaurantIdAndIdempotencyKey(key)
REQ --> S --
alt Đã gửi với cùng key (E7)
  S --> C : yêu cầu cũ (không tạo trùng)
else Lần đầu
  group Giao dịch CSDL
    S -> SRC : restaurants.findByIdForUpdate(restaurantId)
    S -> SCOPE ++ : validate(grant) – gói & công tắc QR vẫn còn mở
    SCOPE --> S --
    break Tính năng / công tắc đã tắt (4c)
      S --> C : 403 QR_ORDER_UNAVAILABLE
    end
    S -> CHK ++ : requireAccepting(table session)
    CHK --> S --
    break Bàn đang thanh toán (4e)
      S --> C : 409 QR_ORDER_CHECKOUT_IN_PROGRESS
    end
    S -> QUOTE ++ : quote(restaurantId, items)
    QUOTE -> DB : SELECT món (giá, đơn vị, còn / hết)
    QUOTE --> S -- : dòng báo giá + tạm tính
    break Món ngừng bán / tạm hết (4d)
      S --> C : 409 ITEM_NOT_SELLABLE / ITEM_OUT_OF_STOCK
    end
    S -> REQ ++ : saveAndFlush(QrOrderRequest{status = PENDING, entryType,\ntableId, observedSessionId, customerName, quoteTotal,\nexpiresAt, idempotencyKey})
    REQ -> DB : INSERT INTO qr_order_requests
    REQ --> S --
    S -> RI ++ : saveAllAndFlush(dòng món đã báo giá)
    RI -> DB : INSERT INTO qr_order_request_items
    RI --> S --
    S -> AUD : record(QR_ORDER_REQUEST_CREATED)
    S -> PUB : publish(QR_ORDER_REQUEST_CREATED)
  end
end
S --> C -- : QrPublicResponse{requestId, status = PENDING, tạm tính}
C --> UI -- : 201 Created
PUB ->> MQ : (sau commit) SD00-E
MQ ->> POS : /user/queue/qr-order-requests – "Có yêu cầu gọi món mới"
POS -> POS : nhân viên xử lý ở SD32 (duyệt) / SD33 (từ chối)
UI --> G -- : Chuyển sang màn hình theo dõi (SD44)
note over REQ : Yêu cầu PENDING chưa phải đơn: chưa mở bàn,\nchưa gửi bếp, chưa tính tiền, chưa giữ kho
@enduml
```

---

## SD44 – Theo dõi trạng thái yêu cầu gọi món (UC44)

```plantuml
@startuml SD44_TheoDoiYeuCau
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD44 – Theo dõi trạng thái yêu cầu gọi món (UC44)

box "Frontend" #F7F7F7
  actor "Thực khách" as G
  boundary "Màn hình\ntheo dõi yêu cầu" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "PublicQrOrderController" as C
  control "QrGuestSubmissionService" as S
  control "QrGuestAccessService" as ACC
  control "QrRequestMapper" as MAP
  entity "QrGuestAuthorization" as GRANT
  entity "QrOrderRequest" as REQ
  collections "QrOrderRequestItem[]" as RI
end box
database "PostgreSQL" as DB

loop Định kỳ vài giây, cho tới khi yêu cầu kết thúc
  UI -> C ++ : GET /api/v1/public/qr-order/requests/{requestId}\nX-QR-Guest-Token
  C -> S ++ : findOwn(guestToken, requestId)
  S -> ACC ++ : identify(guestToken)
  ACC -> GRANT ++ : findByTokenHash(hash(token))
  GRANT --> ACC --
  ACC --> S -- : guestId, restaurantId
  break Token hết hạn (2b)
    S --> C : 401 QR_GUEST_ACCESS_INVALID
    C --> UI : 401
    UI --> G : "Phiên đã hết hạn, vui lòng quét lại QR"
  end
  S -> REQ ++ : findByIdAndRestaurantId(requestId)
  REQ -> DB : SELECT … FROM qr_order_requests
  REQ --> S --
  break Không tồn tại / không thuộc khách này (2a)
    S --> C : 404 QR_ORDER_REQUEST_NOT_FOUND
  end
  S -> RI ++ : findAllByRestaurantIdAndRequestIdOrderByLineNumberAsc
  RI --> S --
  S -> MAP : publicResponse(request, items)
  S --> C -- : QrPublicResponse{status, approvedOrderCode?,\nrejectionReason?, món bị loại + lý do}
  C --> UI -- : 200 OK (no-store)
  alt PENDING
    UI --> G : "Đang chờ nhân viên xác nhận"
  else APPROVED
    UI --> G : "Đã xác nhận – mã đơn {code}"\n(+ món không được phục vụ kèm lý do, nếu duyệt một phần)
  else REJECTED
    UI --> G : "Yêu cầu bị từ chối: {lý do}"
  else CANCELLED (hết hạn / bàn thanh toán / QR bị tạo lại)
    UI --> G : "Yêu cầu đã huỷ"
  end
end
@enduml
```
