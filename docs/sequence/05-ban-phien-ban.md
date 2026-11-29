# Sequence diagram – Nhóm 5: Bàn & phiên bàn (SD22–SD27)

Quy ước lifeline và các đoạn `ref` SD00-A…E: xem [00-quy-uoc.md](00-quy-uoc.md).

---

## SD22 – Quản lý khu vực (UC22)

```plantuml
@startuml SD22_KhuVuc
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD22 – Quản lý khu vực: thêm / sửa / bật-tắt / xoá (UC22)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Màn hình\nKhu vực" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "TableAreaController" as C
  control "TableAreaCommandService" as S
  control "TableAccessService" as ACC
  control "TableValidationPolicy" as VAL
  control "TableAudit" as AUD
  entity "TableArea" as AREA
  collections "RestaurantTable[]" as TBL
  collections "TableSession[]" as SES
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Bàn → Khu vực"
UI -> SEC ++ : GET /api/v1/table-areas
ref over SEC : SD00-A (TABLE_VIEW)
SEC --> UI -- : 200 Page<TableAreaResponse>
alt Thêm khu vực
  U -> UI : "Thêm khu vực" → tên, mô tả, thứ tự → "Lưu"
  UI -> SEC ++ : POST /api/v1/table-areas {name, description, displayOrder}
  ref over SEC : SD00-A (TABLE_CREATE)
  SEC -> C --++ : create(request)
  C -> S ++ : create(request)
  S -> ACC : require(actor)
  ref over ACC : SD00-B (TABLE_MANAGEMENT)
  S -> VAL : required(name), displayOrder ≥ 0
  group Giao dịch CSDL
    S -> AREA ++ : saveAndFlush(TableArea{name, active = true})
    AREA -> DB : INSERT INTO table_areas (UNIQUE tên / nhà hàng)
    AREA --> S --
    break Trùng tên (3a)
      S --> C : 409 TABLE_AREA_NAME_EXISTS
      C --> UI : 409
      UI --> U : "Tên khu vực đã tồn tại"
    end
    S -> AUD : record(TABLE_AREA_CREATED)
  end
  S --> C -- : TableAreaResponse
  C --> UI -- : 201 Created
else Sửa (2a)
  UI -> SEC ++ : PATCH /api/v1/table-areas/{areaId} {fields, expectedVersion}
  ref over SEC : SD00-A (TABLE_UPDATE)
  SEC -> C --++ : update(areaId, request)
  C -> S ++ : update(areaId, request)
  group Giao dịch CSDL
    S -> AREA : access.area(areaId) FOR UPDATE → lifecycle.requireVersion
    break Lệch phiên bản (E6)
      S --> C : 409 CONCURRENT_TABLE_UPDATE
    end
    S -> VAL : requireChanges
    S -> AREA : saveAndFlush → UPDATE table_areas
    S -> AUD : record(TABLE_AREA_UPDATED)
  end
  S --> C --
  C --> UI -- : 200 OK
else Tắt khu vực (2b)
  UI -> SEC ++ : PATCH /api/v1/table-areas/{areaId}/status {active = false, expectedVersion}
  ref over SEC : SD00-A (TABLE_UPDATE)
  SEC -> C --++ : status(areaId, request)
  C -> S ++ : status(areaId, request)
  group Giao dịch CSDL
    S -> SES ++ : hasOpenSessionsInArea(areaId)
    SES -> DB : SELECT 1 FROM table_sessions s JOIN restaurant_tables t\nWHERE t.area_id = ? AND s.status = 'OPEN'
    SES --> S --
    break Còn phiên bàn đang mở (2b-a)
      S --> C : 409 TABLE_AREA_HAS_OPEN_SESSIONS
    end
    S -> AREA : active = false → UPDATE table_areas
    S -> AUD : record(TABLE_AREA_DISABLED)
  end
  S --> C --
  C --> UI -- : 200 OK
else Xoá (2c)
  UI -> SEC ++ : DELETE /api/v1/table-areas/{areaId} {expectedVersion}
  ref over SEC : SD00-A (TABLE_UPDATE)
  SEC -> C --++ : delete(areaId, request)
  C -> S ++ : delete(areaId, request)
  group Giao dịch CSDL
    S -> TBL ++ : existsByRestaurantIdAndAreaIdAndDeletedAtIsNull(areaId)
    TBL -> DB : SELECT 1 FROM restaurant_tables
    TBL --> S --
    break Khu vực còn bàn (2c-a)
      S --> C : 409 TABLE_AREA_NOT_EMPTY
    end
    S -> AREA : deletedAt = now → UPDATE table_areas (xoá mềm)
    S -> AUD : record(TABLE_AREA_DELETED)
  end
  S --> C --
  C --> UI -- : 204 No Content
end
UI --> U -- : Cập nhật danh sách khu vực
@enduml
```

---

## SD23 – Quản lý bàn (UC23)

```plantuml
@startuml SD23_QuanLyBan
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD23 – Quản lý bàn: xem sơ đồ / thêm / sửa / đổi khu vực / tắt / xoá (UC23)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Sơ đồ bàn" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "RestaurantTableController" as C
  control "RestaurantTableQueryService" as Q
  control "RestaurantTableCommandService" as S
  control "TableAccessService" as ACC
  control "TableLifecyclePolicy" as LIFE
  control "TableQrTokenGenerator" as TOK
  control "TableAudit" as AUD
  entity "RestaurantTable" as TBL
  entity "TableArea" as AREA
  collections "TableSession[]" as SES
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Sơ đồ bàn"
UI -> SEC ++ : GET /api/v1/tables?areaId&status
ref over SEC : SD00-A (TABLE_VIEW)
SEC -> C --++ : search(filter)
C -> Q ++ : search(filter)
ref over Q : SD00-B (TABLE_MANAGEMENT)
Q -> TBL ++ : bàn + khu vực + phiên OPEN (nếu có)
TBL -> DB : SELECT restaurant_tables LEFT JOIN table_sessions (status = 'OPEN')
TBL --> Q --
Q --> C -- : Page<TableResponse{status, occupied, guestCount}>
C --> UI -- : 200 OK
UI --> U : Bàn theo khu vực: trống / đang phục vụ
alt Thêm bàn
  U -> UI : "Thêm bàn" → mã bàn, tên, sức chứa, khu vực → "Lưu"
  UI -> SEC ++ : POST /api/v1/tables {code, name, capacity, areaId, displayOrder}
  ref over SEC : SD00-A (TABLE_CREATE)
  SEC -> C --++ : create(request)
  C -> S ++ : create(request)
  group Giao dịch CSDL
    S -> ACC ++ : assignableArea(areaId)
    ACC -> AREA : SELECT … FOR SHARE
    ACC --> S --
    break Khu vực đã tắt (3b)
      S --> C : 409 TABLE_AREA_INACTIVE
    end
    S -> TOK ++ : generate()
    TOK --> S -- : qrToken (ngẫu nhiên, duy nhất)
    S -> TBL ++ : saveAndFlush(RestaurantTable{code, status = AVAILABLE, qrToken})
    TBL -> DB : INSERT INTO restaurant_tables (UNIQUE mã bàn / nhà hàng)
    TBL --> S --
    break Mã bàn trùng (3a)
      S --> C : 409 TABLE_CODE_EXISTS
      C --> UI : 409
      UI --> U : "Mã bàn đã tồn tại"
    end
    S -> AUD : record(TABLE_CREATED)
  end
  S --> C -- : TableResponse
  C --> UI -- : 201 Created
else Sửa / đổi khu vực (2a)
  UI -> SEC ++ : PATCH /api/v1/tables/{tableId} | PATCH …/{tableId}/area\n{fields | areaId, expectedVersion}
  ref over SEC : SD00-A (TABLE_UPDATE)
  SEC -> C --++ : update(...) / area(...)
  C -> S ++ : update(...) / area(...)
  group Giao dịch CSDL
    S -> TBL : access.table(tableId) FOR UPDATE → requireVersion
    break Lệch phiên bản (E6)
      S --> C : 409 CONCURRENT_TABLE_UPDATE
    end
    S -> TBL : saveAndFlush → UPDATE restaurant_tables
    S -> AUD : record(TABLE_UPDATED / TABLE_AREA_CHANGED)
  end
  S --> C --
  C --> UI -- : 200 OK
else Tắt bàn (2b) hoặc xoá bàn (2c)
  UI -> SEC ++ : PATCH …/{tableId}/status {status = INACTIVE} | DELETE …/{tableId}
  ref over SEC : SD00-A (TABLE_UPDATE)
  SEC -> C --++ : status(...) / delete(...)
  C -> S ++ : status(...) / delete(...)
  group Giao dịch CSDL
    S -> TBL : access.table(tableId) FOR UPDATE
    S -> SES ++ : access.occupied(tableId)
    SES -> DB : SELECT 1 FROM table_sessions WHERE table_id = ? AND status = 'OPEN'
    SES --> S --
    S -> LIFE : requireUnoccupied
    break Bàn đang có phiên mở (2b-a, 2c-a)
      S --> C : 409 TABLE_HAS_OPEN_SESSION
      C --> UI : 409
      UI --> U : "Đóng phiên bàn trước"
    end
    S -> TBL : status = INACTIVE | deletedAt = now → UPDATE
    S -> AUD : record(TABLE_DISABLED / TABLE_DELETED)
  end
  S --> C --
  C --> UI -- : 200 OK / 204 No Content
end
UI --> U -- : Cập nhật sơ đồ bàn
@enduml
```

---

## SD24 – Quản lý mã QR bàn (UC24)

```plantuml
@startuml SD24_QrBan
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD24 – Quản lý mã QR bàn: xem / tải ảnh / tạo lại (UC24)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Chi tiết bàn → Mã QR" as UI
  actor "Thực khách" as G
  boundary "Thực đơn QR" as QUI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "RestaurantTableController" as C
  control "RestaurantTableQueryService" as Q
  control "RestaurantTableCommandService" as S
  control "QrCodeRenderer /\nQrCardRenderer" as QR
  control "TableQrTokenGenerator" as TOK
  control "QrLifecycleService" as QRL
  control "TableAudit" as AUD
  entity "RestaurantTable" as TBL
  collections "QrOrderRequest[] /\nQrGuestAuthorization[]" as REQ
end box
database "PostgreSQL" as DB

U -> UI ++ : Chọn bàn → "Mã QR"
UI -> SEC ++ : GET /api/v1/tables/{tableId}/qr
ref over SEC : SD00-A (TABLE_UPDATE)
SEC -> C --++ : qr(tableId)
C -> Q ++ : qr(tableId)
Q -> TBL : SELECT qr_token
Q --> C -- : {url = PUBLIC_MENU_BASE_URL/t/{qrToken}}
C --> UI -- : 200 OK
opt Tải ảnh QR / thẻ QR
  U -> UI : "Tải ảnh QR" (PNG/SVG) hoặc "Tải thẻ QR"
  UI -> SEC ++ : GET /api/v1/tables/{tableId}/qr/image?format | /qr/card
  SEC -> C --++ : qrImage(...) / qrCard(...)
  C -> Q ++ : qrImage / qrCard
  Q -> QR ++ : render(url) / renderCard(url, tên nhà hàng, mã bàn)
  QR --> Q -- : byte[]
  Q --> C --
  C --> UI -- : 200 OK (image/png | image/svg+xml)
  UI --> U : Tải file để in, dán lên bàn
end
opt Tạo lại QR (3a – QR bị sao chép / lộ)
  U -> UI : "Tạo lại QR" → xác nhận
  UI -> SEC ++ : POST /api/v1/tables/{tableId}/qr/rotate {expectedVersion}
  ref over SEC : SD00-A (TABLE_UPDATE)
  SEC -> C --++ : rotateQr(tableId, request)
  C -> S ++ : rotateQr(tableId, request)
  group Giao dịch CSDL
    S -> TBL ++ : access.table(tableId) FOR UPDATE → requireVersion
    TBL --> S --
    S -> TOK ++ : rotate(table)
    TOK --> S -- : qrToken mới, tăng qr_access_epoch
    S -> TBL : saveAndFlush → UPDATE restaurant_tables
    S -> QRL ++ : invalidateTable(tableId)
    QRL -> REQ : huỷ yêu cầu QR PENDING và quyền truy cập khách\ngắn với token cũ → UPDATE qr_order_requests, qr_guest_authorizations
    QRL --> S --
    S -> AUD : record(TABLE_QR_ROTATED)
  end
  S --> C -- : TableQrResponse{url mới}
  C --> UI -- : 200 OK
  UI --> U -- : "In lại QR mới cho bàn"
end
== Khách quét QR cũ ==
G -> QUI ++ : Quét QR cũ
QUI -> C : GET /api/v1/public/menu/tables/{qrToken cũ}
QUI --> G -- : 404 QR_MENU_NOT_FOUND – "QR không còn hiệu lực"
@enduml
```

---

## SD25 – Mở bàn (UC25)

```plantuml
@startuml SD25_MoBan
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD25 – Mở bàn (UC25)

box "Frontend" #F7F7F7
  actor "Nhân viên phục vụ /\nQuản lý / Chủ" as U
  boundary "Sơ đồ bàn" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "RestaurantTableController" as C
  control "TableSessionCommandService" as S
  control "TableSessionOpeningOperation" as OPEN
  control "TableSessionOpeningPolicy" as POL
  control "TableAccessService" as ACC
  control "TableAudit" as AUD
  entity "RestaurantTable" as TBL
  entity "TableArea" as AREA
  entity "TableSession" as SES
end box
database "PostgreSQL" as DB

U -> UI ++ : Chọn bàn trống (include: xem sơ đồ bàn)
U -> UI : "Mở bàn" → số khách, ghi chú
UI -> SEC ++ : POST /api/v1/tables/{tableId}/sessions\n{guestCount, note, expectedVersion}
ref over SEC : SD00-A (TABLE_OPEN)
SEC -> C --++ : openSession(tableId, request)
C -> S ++ : open(tableId, request)
ref over S : SD00-B (TABLE_MANAGEMENT)
S -> OPEN ++ : open(actor, tableId, request)
group Giao dịch CSDL
  OPEN -> TBL ++ : access.table(tableId) FOR UPDATE
  TBL -> DB : SELECT … FOR UPDATE
  TBL --> OPEN --
  break Bàn đã xoá / bị tắt (3b)
    OPEN --> C : 409 TABLE_DELETED / TABLE_INACTIVE
  end
  opt Bàn thuộc khu vực
    OPEN -> AREA ++ : access.area(areaId)
    AREA --> OPEN --
    break Khu vực bị tắt (3b)
      OPEN --> C : 409 TABLE_AREA_INACTIVE
    end
  end
  OPEN -> SES ++ : access.occupied(tableId)
  SES -> DB : SELECT 1 FROM table_sessions WHERE table_id = ? AND status = 'OPEN'
  SES --> OPEN --
  OPEN -> POL : requireOpenable(table, occupied)
  break Bàn đã có phiên mở (3a)
    OPEN --> C : 409 TABLE_ALREADY_OCCUPIED
    C --> UI : 409
    UI --> U : "Bàn vừa được người khác mở"
  end
  OPEN -> SES ++ : saveAndFlush(TableSession{tableId, sessionCode,\nstatus = OPEN, guestCount, note, openedBy, openedAt})
  SES -> DB : INSERT INTO table_sessions\n(UNIQUE một phiên OPEN / bàn)
  SES --> OPEN --
  OPEN -> AUD : record(TABLE_SESSION_OPENED)
end
OPEN --> S -- : TableSession
S --> C -- : TableSessionResponse
C --> UI -- : 201 Created
note right of UI : Thiết bị khác thấy bàn "Đang phục vụ" khi tải lại sơ đồ bàn\n(phiên bàn không có kênh realtime riêng)
UI --> U -- : Bàn "Đang phục vụ" → chuyển sang gọi món (SD28)
@enduml
```

---

## SD26 – Chuyển bàn (UC26)

```plantuml
@startuml SD26_ChuyenBan
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD26 – Chuyển bàn (UC26)

box "Frontend" #F7F7F7
  actor "Phục vụ / Quản lý /\nChủ nhà hàng" as U
  boundary "Sơ đồ bàn" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "TableSessionController" as C
  control "TableSessionTransferService" as S
  control "TableSessionTransferIdempotency" as IDP
  control "TableSessionTransferPolicy" as POL
  control "TableAccessService" as ACC
  control "QrLifecycleService" as QRL
  control "TableAudit" as AUD
  entity "TableSession" as SES
  entity "RestaurantTable\n(nguồn / đích)" as TBL
  entity "TableSessionTransfer" as TR
end box
database "PostgreSQL" as DB

U -> UI ++ : Chọn bàn đang phục vụ → "Chuyển bàn"
UI -> SEC ++ : GET /api/v1/tables?status=AVAILABLE
SEC --> UI -- : danh sách bàn trống
U -> UI : Chọn bàn đích, nhập lý do (tuỳ chọn) → xác nhận
UI -> SEC ++ : POST /api/v1/table-sessions/{sessionId}/transfer\n{targetTableId, expectedVersion, reason}\nIdempotency-Key
ref over SEC : SD00-A (TABLE_TRANSFER)
SEC -> C --++ : transfer(sessionId, request, key)
C -> S ++ : transfer(sessionId, request, key, ip)
ref over S : SD00-B (TABLE_MANAGEMENT)
S -> POL : normalize(reason), requirePermission(actor)
S -> IDP ++ : key + hash(actor, sessionId, targetTableId, expectedVersion, reason)
IDP -> TR : findByRestaurantIdAndIdempotencyKey
alt Đã xử lý với cùng nội dung (E7)
  IDP --> S : replay → trả phiên hiện tại
else Cùng key, khác nội dung (E7)
  IDP --> C : 409 IDEMPOTENCY_KEY_REUSED
else Chưa có
  IDP --> S -- : tiếp tục
end
group Giao dịch CSDL
  S -> SES ++ : access.session(sessionId) FOR UPDATE
  SES --> S --
  S -> POL : requireSession(OPEN, version = expectedVersion)
  break Phiên đã đóng / huỷ (4c)
    S --> C : 409 TABLE_SESSION_NOT_OPEN
  end
  break Lệch phiên bản phiên (E6)
    S --> C : 409 CONCURRENT_TABLE_UPDATE
  end
  S -> TBL ++ : access.table(source), access.table(targetTableId) FOR UPDATE
  TBL --> S --
  S -> POL : requireTarget(source, target, area)
  break Bàn đích trùng bàn hiện tại (4a)
    S --> C : 400 SAME_TABLE_TRANSFER_NOT_ALLOWED
  end
  break Bàn đích tắt / xoá / khu vực tắt
    S --> C : 409 TABLE_INACTIVE / TABLE_DELETED / TABLE_AREA_INACTIVE
  end
  S -> SES ++ : findAllByRestaurantIdAndTableIdAndStatus(target, OPEN)
  SES --> S --
  break Bàn đích đang có khách (4b)
    S --> C : 409 TABLE_ALREADY_OCCUPIED
    C --> UI : 409
    UI --> U : "Bàn đích vừa có khách"
  end
  S -> SES : tableId = target → saveAndFlush (version + 1)
  SES -> DB : UPDATE table_sessions SET table_id
  S -> TR ++ : saveAndFlush(TableSessionTransfer{from, to, reason,\nidempotencyKey, transferredBy})
  TR -> DB : INSERT INTO table_session_transfers (append-only)
  TR --> S --
  S -> QRL : invalidateTable(sourceTableId)\n(huỷ yêu cầu QR chờ của bàn nguồn)
  S -> AUD : record(TABLE_SESSION_TRANSFERRED)
end
S --> C -- : TableSessionResponse (đơn, món, thanh toán giữ nguyên)
C --> UI -- : 200 OK, Idempotency-Replayed: false
note right of UI : Thiết bị khác thấy bàn nguồn trống, bàn đích bận\nkhi tải lại sơ đồ bàn
opt Xem lịch sử chuyển bàn (extend)
  UI -> SEC ++ : GET /api/v1/table-sessions/{sessionId}/transfers
  ref over SEC : SD00-A (TABLE_VIEW)
  SEC --> UI -- : 200 danh sách lần chuyển
end
UI --> U -- : Sơ đồ bàn cập nhật
@enduml
```

---

## SD27 – Đóng / huỷ phiên bàn (UC27)

```plantuml
@startuml SD27_DongHuyPhien
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD27 – Đóng / huỷ phiên bàn (UC27)

box "Frontend" #F7F7F7
  actor "Phục vụ / Thu ngân /\nQuản lý / Chủ" as U
  boundary "Sơ đồ bàn" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "TableSessionController" as C
  control "TableSessionClosureService" as CLS
  control "TableSessionClosureOperation" as OP
  control "TableSessionCommandService" as CMD
  control "OrderSessionUsageAdapter" as USE
  control "QrLifecycleService" as QRL
  control "TableAudit" as AUD
  entity "TableSession" as SES
  collections "Order[] của phiên" as ORD
end box
database "PostgreSQL" as DB

U -> UI ++ : Chọn bàn đang phục vụ
alt Đóng bàn (luồng chính)
  U -> UI : "Đóng bàn"
  UI -> SEC ++ : POST /api/v1/table-sessions/{sessionId}/close {expectedVersion}
  ref over SEC : SD00-A (TABLE_CLOSE)
  SEC -> C --++ : close(sessionId, request)
  C -> CLS ++ : close(sessionId, request)
  ref over CLS : SD00-B (TABLE_MANAGEMENT)
  group Giao dịch CSDL
    CLS -> SES ++ : access.session(sessionId) FOR UPDATE
    SES --> CLS --
    CLS -> CLS : requireVersion, requireOpenOrClosed
    alt Phiên đã CLOSED (gửi lặp)
      CLS --> C : phiên hiện tại (no-op)
    else Phiên OPEN
      CLS -> OP ++ : close(session)
      OP -> ORD ++ : readiness.requireClosable(sessionId)
      ORD -> DB : SELECT status, payment_status FROM orders WHERE table_session_id = ?
      ORD --> OP --
      break Còn đơn đang phục vụ / chưa thanh toán (2a)
        OP --> C : 409 TABLE_SESSION_NOT_READY_TO_CLOSE
        C --> UI : 409
        UI --> U : "Bàn còn đơn chưa hoàn tất"
      end
      OP -> SES : status = CLOSED, closedAt, closedBy → saveAndFlush
      SES -> DB : UPDATE table_sessions
      OP -> QRL : invalidateTable(tableId) (huỷ yêu cầu QR chờ)
      OP -> AUD : record(TABLE_SESSION_CLOSED)
      OP --> CLS --
    end
  end
  CLS --> C -- : TableSessionResponse
  C --> UI -- : 200 OK
else Huỷ phiên mở nhầm (1a)
  U -> UI : "Huỷ phiên" → nhập lý do
  UI -> SEC ++ : POST /api/v1/table-sessions/{sessionId}/cancel {reason, expectedVersion}
  ref over SEC : SD00-A (TABLE_CLOSE)
  SEC -> C --++ : cancel(sessionId, request)
  C -> CMD ++ : cancel(sessionId, request)
  group Giao dịch CSDL
    CMD -> SES : access.session FOR UPDATE → requireVersion → requireOpen
    CMD -> USE ++ : requireCancellable(sessionId)
    USE -> ORD : SELECT 1 FROM orders WHERE table_session_id = ?
    USE --> CMD --
    break Phiên đã phát sinh đơn (1a-a)
      CMD --> C : 409 TABLE_SESSION_IN_USE
      C --> UI : 409
      UI --> U : "Huỷ đơn của bàn trước"
    end
    CMD -> SES : status = CANCELLED, cancelReason → saveAndFlush
    CMD -> QRL : invalidateTable(tableId)
    CMD -> AUD : record(TABLE_SESSION_CANCELLED)
  end
  CMD --> C --
  C --> UI -- : 200 OK
end
note right of UI : Thiết bị khác thấy bàn trống khi tải lại sơ đồ bàn
UI --> U -- : Bàn hiển thị "Trống"
note over U : Thông thường phiên được đóng tự động\nkhi hoàn tất đơn tại bàn (SD35)
@enduml
```
