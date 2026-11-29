# XayPOS – Sequence Diagram

Mỗi sơ đồ tuần tự (SD) mô tả **luồng chính và các luồng ngoại lệ** của một use case trong [docs/usecase](../usecase/00-tong-quan.md). Số SD trùng số UC (SD13 ↔ UC13); UC có nhiều thao tác được tách thành SD13a, SD13b… Các bước được đánh số tự động; nhãn trong ngoặc như `(3a)`, `(E6)` trỏ về luồng thay thế / ngoại lệ cùng số trong đặc tả UC.

Tên lớp Controller / Service / Policy / Entity, endpoint, mã lỗi và mã nhật ký lấy đúng từ mã nguồn backend (`src/main/java/com/possaas`). Tên phương thức truy vấn của Repository được viết gọn theo ý nghĩa (ví dụ `findByIdAndRestaurantId(id) FOR UPDATE`) để sơ đồ dễ đọc.

| File | Nội dung |
|---|---|
| [00-quy-uoc.md](00-quy-uoc.md) | Quy ước lifeline, ký hiệu, các đoạn dùng chung SD00-A → SD00-E |
| [01-xac-thuc-tai-khoan.md](01-xac-thuc-tai-khoan.md) | SD01–SD04 |
| [02-nha-hang-nhan-su.md](02-nha-hang-nhan-su.md) | SD05–SD10 |
| [03-goi-dich-vu.md](03-goi-dich-vu.md) | SD11–SD16 |
| [04-thuc-don-cong-thuc.md](04-thuc-don-cong-thuc.md) | SD17–SD21 |
| [05-ban-phien-ban.md](05-ban-phien-ban.md) | SD22–SD27 |
| [06-don-hang.md](06-don-hang.md) | SD28–SD35 |
| [07-bep.md](07-bep.md) | SD36–SD38 |
| [08-thanh-toan.md](08-thanh-toan.md) | SD39–SD41 |
| [09-goi-mon-qr.md](09-goi-mon-qr.md) | SD42–SD44 |
| [10-kho.md](10-kho.md) | SD45–SD50 |
| [11-bao-cao-thu-chi.md](11-bao-cao-thu-chi.md) | SD51–SD56 |
| [12-quan-tri-he-thong.md](12-quan-tri-he-thong.md) | SD57–SD63 |

**Cách xem / xuất ảnh.** Mỗi khối `plantuml` là một sơ đồ độc lập: dán vào https://www.plantuml.com/plantuml, hoặc mở bằng extension PlantUML của VS Code / IntelliJ, rồi xuất PNG / SVG. Sơ đồ tuần tự không cần cài Graphviz. Tất cả 84 sơ đồ đã được kiểm tra render không lỗi bằng PlantUML 1.2024.7 và đều nằm trong giới hạn 4096 px mặc định; riêng SD13 dài nên được chia thành 2 trang (`newpage`) – công cụ xuất sẽ tạo 2 ảnh.

---

## 1. Các loại lifeline

Sơ đồ dùng mô hình **Boundary – Control – Entity (BCE)** kết hợp các lifeline hạ tầng:

| Ký hiệu PlantUML | Stereotype UML | Ý nghĩa trong XayPOS | Ví dụ |
|---|---|---|---|
| `actor` | Actor | Tác nhân người khởi tạo use case | Chủ nhà hàng, Thu ngân, Thực khách |
| `boundary` | «boundary» | Lớp biên – màn hình / trang giao diện (frontend web, app) mà actor thao tác | Màn hình POS, Trang đăng ký, Màn hình bếp |
| `control` | «control» | Lớp điều khiển phía backend: bộ lọc bảo mật, REST Controller, Service nghiệp vụ, Policy, Job định kỳ | `OrderCommandController`, `OrderCreationService`, `PurchaseActivationJob` |
| `entity` | «entity» | Lớp thực thể (JPA Entity) **kèm Repository** của nó; nhận các lời gọi `find…`, `save…` | `Order`, `Payment`, `RestaurantSubscription` |
| `collections` | «entity» (tập hợp) | Nhiều thể hiện cùng một thực thể được xử lý theo lô | `OrderItem[]`, `InventoryBalance[]`, `RolePermission[]` |
| `database` | «database» | Hệ quản trị CSDL PostgreSQL | `PostgreSQL` |
| `queue` | «queue» | Kênh thông điệp bất đồng bộ – STOMP broker (endpoint `/ws`) đẩy sự kiện realtime vào hàng đợi riêng của từng nhân viên `/user/queue/…` | `STOMP Broker /ws` |
| `participant` + «external» | Hệ thống ngoài | Dịch vụ bên thứ ba không thuộc XayPOS | SePay, Cloudflare Turnstile, SMTP Server, Cloudinary, App ngân hàng |

Các lifeline được nhóm trong khung (box): **Frontend** (actor + boundary), **Backend XayPOS** (control + entity), **Hạ tầng** (database, queue) và **Hệ thống ngoài**.

## 2. Ký hiệu thông điệp và phân đoạn

| Ký hiệu | Ý nghĩa |
|---|---|
| `A -> B` (mũi tên liền, đầu đặc) | Lời gọi đồng bộ (HTTP request, gọi phương thức) |
| `B --> A` (mũi tên nét đứt) | Thông điệp trả về |
| `A ->> B` (đầu mở) | Thông điệp bất đồng bộ (sự kiện realtime, gửi email, webhook) |
| `A -> A` | Tự gọi (xử lý nội bộ, tính toán) |
| Thanh kích hoạt | Khoảng thời gian lifeline đang xử lý |
| `alt / else` | Rẽ nhánh theo điều kiện |
| `opt` | Bước tuỳ chọn, chỉ xảy ra khi điều kiện đúng |
| `loop` | Lặp |
| `break` | Ngoại lệ: thực hiện phần trong khung rồi **kết thúc** use case |
| `par` | Các thông điệp xảy ra song song |
| `group Giao dịch CSDL` | Các bước nằm trong **cùng một transaction** (`@Transactional`) – lỗi ở bất kỳ bước nào thì rollback toàn bộ |
| `ref` | Tham chiếu tới một sơ đồ con dùng chung (SD00-A…E) |

Mã lỗi trên mũi tên trả về (ví dụ `409 TABLE_ALREADY_OCCUPIED`) là mã HTTP và mã lỗi thực tế backend trả về.

## 3. Các đoạn dùng chung

Để mỗi sơ đồ tập trung vào nghiệp vụ, các bước lặp lại ở mọi request được vẽ một lần ở đây và được tham chiếu bằng khung `ref`.

### SD00-A – Xác thực & phân quyền request (ĐK-A, ĐK-P)

Áp dụng cho mọi API nội bộ (có `Authorization: Bearer`). Các bộ lọc chạy theo đúng thứ tự cấu hình trong `SecurityConfig`.

```plantuml
@startuml SD00A_XacThucPhanQuyen
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD00-A – Xác thực & phân quyền request (ĐK-A, ĐK-P)

box "Frontend" #F7F7F7
  boundary "Giao diện\n(Web / App)" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "JwtAuthenticationFilter" as JWT
  control "JwtTokenService" as JTS
  control "UserAccountStatusFilter" as UAF
  control "TenantRestaurantStatusFilter" as TRF
  control "Method Security\n@PreAuthorize" as PRE
  control "XxxController" as C
  entity "User" as USR
  entity "Restaurant" as RES
end box
database "PostgreSQL" as DB

UI -> JWT ++ : HTTP request\nAuthorization: Bearer <accessToken>
JWT -> JTS ++ : parse(accessToken)
JTS -> JTS : kiểm tra chữ ký HS256, hạn dùng, issuer
JTS --> JWT -- : claims {userId, restaurantId, role, permissions}
break Token thiếu / sai chữ ký / hết hạn
  JWT --> UI : 401 UNAUTHORIZED
end
JWT -> JWT : SecurityContext ← CurrentUser(userId, restaurantId,\nrole, authorities = permissions)
JWT -> UAF --++ : chain.doFilter()
UAF -> USR ++ : findActiveById(userId)
USR -> DB ++ : SELECT is_active FROM users WHERE id = ?
DB --> USR -- : row
USR --> UAF -- : trạng thái tài khoản
break Tài khoản bị khoá / đã xoá
  UAF --> UI : 401 ACCOUNT_INACTIVE
end
UAF -> TRF --++ : chain.doFilter()
opt Người dùng thuộc một nhà hàng (restaurantId ≠ null)
  TRF -> RES ++ : findStatus(restaurantId)
  RES -> DB ++ : SELECT status FROM restaurants WHERE id = ?
  DB --> RES -- : status
  RES --> TRF -- : status
  break status ≠ ACTIVE
    TRF --> UI : 403 RESTAURANT_INACTIVE
  end
end
TRF -> PRE --++ : chain.doFilter()
PRE -> PRE : hasAuthority('<PERMISSION>')
break Thiếu quyền (hoặc quyền bị DENY)
  PRE --> UI : 403 FORBIDDEN
end
PRE -> C --++ : gọi handler của endpoint
C --> UI -- : (tiếp tục ở sơ đồ nghiệp vụ)
@enduml
```

### SD00-B – Kiểm tra gói dịch vụ & tính năng (ĐK-G)

Được gọi ở đầu mỗi service nghiệp vụ thông qua lớp `XxxAccessService` của module (ví dụ `OrderAccessService`, `InventoryAccessService`).

```plantuml
@startuml SD00B_KiemTraGoi
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD00-B – Kiểm tra gói dịch vụ & tính năng (ĐK-G)

box "Backend XayPOS" #FFFFFF
  control "XxxService" as S
  control "XxxAccessService" as ACC
  control "EntitlementService" as ENT
  entity "RestaurantSubscription" as SUB
end box
database "PostgreSQL" as DB

S -> ACC ++ : require(actor, FEATURE)
ACC -> ENT ++ : requireFeature(restaurantId, FEATURE)
ENT -> SUB ++ : findEffective(restaurantId, now)
SUB -> DB ++ : SELECT … FROM restaurant_subscriptions\nWHERE status = 'ACTIVE' AND start_at <= now < end_at
DB --> SUB -- : subscription + feature_snapshot (jsonb)
SUB --> ENT -- : CurrentEntitlement
break Không có gói hiệu lực
  ENT --> S : 403 SUBSCRIPTION_NOT_ACTIVE
end
ENT -> ENT : snapshot.features chứa FEATURE?
break Gói không có tính năng
  ENT --> S : 403 FEATURE_NOT_ENTITLED
end
ENT --> ACC -- : OK (kèm giới hạn: maxStaff, limits)
ACC --> S -- : actor đã được xác nhận tenant + tính năng
@enduml
```

### SD00-C – Chống gửi lặp bằng Idempotency-Key

Dùng cho các lệnh tạo mới có tiền / tồn kho: tạo đơn, gọi thêm, thanh toán, chuyển bàn, phiếu kho, kiểm kê, phiếu chi, mua gói, gửi yêu cầu QR.

```plantuml
@startuml SD00C_Idempotency
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD00-C – Chống gửi lặp bằng Idempotency-Key

box "Frontend" #F7F7F7
  boundary "Giao diện" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "XxxController" as C
  control "XxxService" as S
  control "XxxIdempotency" as IDP
  entity "Bản ghi nghiệp vụ\n(Order, Payment…)" as E
end box
database "PostgreSQL" as DB

UI -> C ++ : POST … \nIdempotency-Key: <uuid>
C -> S ++ : command(request, key)
S -> IDP ++ : key(key) + hash(actor, path, payload chuẩn hoá)
IDP --> S -- : fingerprint
S -> E ++ : findByRestaurantIdAndIdempotencyKey(restaurantId, key)
E -> DB ++ : SELECT … WHERE restaurant_id = ? AND idempotency_key = ?
DB --> E -- : bản ghi cũ / rỗng
E --> S -- : Optional<bản ghi>
alt Đã có bản ghi, fingerprint trùng
  S --> C : kết quả cũ (không ghi thêm)
  C --> UI : 200 OK, Idempotency-Replayed: true
else Đã có bản ghi, fingerprint khác
  S --> C : ConflictException
  C --> UI : 409 IDEMPOTENCY_KEY_REUSED
else Chưa có
  S -> S : thực hiện nghiệp vụ, lưu kèm idempotency_key + request_hash\n(UNIQUE (restaurant_id, idempotency_key) chặn request song song)
  S --> C -- : kết quả mới
  C --> UI -- : 201 Created, Idempotency-Replayed: false
end
@enduml
```

### SD00-D – Ghi nhật ký thao tác (audit)

Mọi thao tác ghi được ghi nhật ký **trong cùng transaction** với nghiệp vụ.

```plantuml
@startuml SD00D_GhiNhatKy
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD00-D – Ghi nhật ký thao tác

box "Backend XayPOS" #FFFFFF
  control "XxxService" as S
  control "AuditService" as AUD
  control "AuditDataRedactor" as RED
  entity "AuditLog" as LOG
end box
database "PostgreSQL" as DB

S -> AUD ++ : record(AuditRecordCommand{restaurantId, actorUserId,\nactionCode, entityType, entityId, before, after, ip})
AUD -> RED ++ : redact(before, after)
RED -> RED : che mật khẩu, token, mã xác minh, số tài khoản
RED --> AUD -- : dữ liệu đã che
AUD -> LOG ++ : save(new AuditLog(...))
LOG -> DB ++ : INSERT INTO audit_logs (trigger chặn UPDATE / DELETE)
DB --> LOG --
LOG --> AUD --
AUD --> S --
@enduml
```

### SD00-E – Phát sự kiện realtime sau khi commit

Các thay đổi đơn hàng, yêu cầu QR, bàn và cảnh báo kho được đẩy tới màn hình nhân viên **chỉ sau khi transaction commit thành công**.

```plantuml
@startuml SD00E_Realtime
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD00-E – Phát sự kiện realtime sau khi commit

box "Backend XayPOS" #FFFFFF
  control "XxxService" as S
  control "OrderEventPublisher /\nQrRequestEventPublisher /\nLowStockAlertEventPublisher" as PUB
  control "RealtimeDispatcher" as RD
end box
queue "STOMP Broker /ws" as MQ
box "Frontend" #F7F7F7
  boundary "Màn hình POS /\nPhục vụ" as POS
  boundary "Màn hình bếp\n(KDS)" as KDS
end box

S -> PUB ++ : publish(event{type, restaurantId, orderId, version})
PUB -> PUB : đăng ký TransactionSynchronization.afterCommit()
PUB --> S --
... transaction của S commit thành công ...
PUB -> RD ++ : dispatch(RealtimeEventEnvelope)
RD -> RD : chọn kênh: orders | kitchen-orders | qr-order-requests | inventory-alerts\nRealtimeSessions: các phiên /ws của nhân viên cùng nhà hàng\nRealtimeAccess: lọc theo quyền (ORDER_VIEW, KITCHEN_VIEW, INVENTORY_VIEW) & tính năng
RD ->> MQ -- : convertAndSendToUser(user, "/queue/<kênh>", envelope)
par
  MQ ->> POS : MESSAGE /user/queue/orders, /user/queue/qr-order-requests
  POS -> POS : tải lại dữ liệu qua REST
else
  MQ ->> KDS : MESSAGE /user/queue/kitchen-orders
  KDS -> KDS : tải lại hàng chờ bếp
end
@enduml
```
