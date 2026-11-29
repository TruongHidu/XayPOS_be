# Sequence diagram – Nhóm 2: Nhà hàng & nhân sự (SD05–SD10)

Quy ước lifeline và các đoạn `ref` SD00-A…E: xem [00-quy-uoc.md](00-quy-uoc.md).

---

## SD05 – Xem / cập nhật hồ sơ nhà hàng (UC05)

```plantuml
@startuml SD05_HoSoNhaHang
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD05 – Xem / cập nhật hồ sơ nhà hàng (UC05)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng /\nQuản lý" as U
  boundary "Trang\nThông tin nhà hàng" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "RestaurantProfileController" as C
  control "RestaurantProfileQueryService" as Q
  control "RestaurantProfileCommandService" as S
  control "AuditService" as AUD
  entity "Restaurant" as RES
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Thông tin nhà hàng"
UI -> SEC ++ : GET /api/v1/restaurants/me
ref over SEC : SD00-A (RESTAURANT_PROFILE_VIEW)
SEC -> C --++ : get()
C -> Q ++ : get()
Q -> RES ++ : findById(tenant.restaurantId)
RES -> DB ++ : SELECT … FROM restaurants WHERE id = ?
DB --> RES --
RES --> Q --
Q --> C -- : RestaurantProfileResponse
C --> UI -- : 200 OK
UI --> U : Hiển thị hồ sơ hiện tại
U -> UI : Sửa tên, tên pháp lý, SĐT, địa chỉ, múi giờ, tiền tệ → "Lưu"
UI -> SEC ++ : PATCH /api/v1/restaurants/me {các trường cần sửa}
ref over SEC : SD00-A (RESTAURANT_PROFILE_UPDATE)
SEC -> C --++ : update(request)
C -> S ++ : update(request)
S -> S : chuẩn hoá chuỗi (trim), kiểm tra có trường thay đổi
break Không có trường nào thay đổi (4a)
  S --> C : 400 EMPTY_UPDATE_REQUEST
end
S -> S : ZoneId.of(timezone), Currency.getInstance(currency)
break Sai múi giờ / tiền tệ (4b)
  S --> C : 400 INVALID_TIMEZONE / INVALID_CURRENCY_CODE
  C --> UI : 400
  UI --> U : Đánh dấu trường lỗi
end
group Giao dịch CSDL
  S -> RES ++ : findByIdForUpdate(restaurantId)
  RES -> DB ++ : SELECT … FOR UPDATE
  DB --> RES --
  RES --> S -- : Restaurant (khoá hàng, hai người sửa cùng lúc sẽ xếp hàng)
  S -> RES ++ : saveAndFlush(restaurant đã cập nhật)
  RES -> DB ++ : UPDATE restaurants SET …
  DB --> RES --
  RES --> S --
  S -> AUD ++ : record(RESTAURANT_PROFILE_UPDATED, before, after)
  AUD -> DB : INSERT INTO audit_logs
  AUD --> S --
end
S --> C -- : RestaurantProfileResponse
C --> UI -- : 200 OK
UI --> U -- : "Đã lưu" + dữ liệu mới
@enduml
```

---

## SD06 – Cấu hình tài khoản nhận chuyển khoản (UC06)

```plantuml
@startuml SD06_TaiKhoanNhanCK
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD06 – Cấu hình tài khoản nhận chuyển khoản (UC06)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng /\nQuản lý" as U
  boundary "Mục Tài khoản\nnhận chuyển khoản" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "RestaurantTransferAccountController" as C
  control "RestaurantTransferAccountQueryService" as Q
  control "RestaurantTransferAccountCommandService" as S
  control "AuditService" as AUD
  entity "Restaurant\n(TransferAccount nhúng)" as RES
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Tài khoản nhận chuyển khoản"
UI -> SEC ++ : GET /api/v1/restaurants/me/transfer-account
ref over SEC : SD00-A (RESTAURANT_PROFILE_VIEW)
SEC -> C --++ : get()
C -> Q ++ : get()
Q -> RES ++ : findById(restaurantId)
RES -> DB ++ : SELECT transfer_bank_bin, transfer_account_number,\ntransfer_account_name FROM restaurants
DB --> RES --
RES --> Q --
Q --> C -- : TransferAccountResponse (số TK đã che) / rỗng
C --> UI -- : 200 OK
UI --> U : Hiển thị cấu hình hiện tại
alt Lưu cấu hình
  U -> UI : Chọn ngân hàng, nhập số TK, tên chủ TK → "Lưu"
  UI -> SEC ++ : PUT /api/v1/restaurants/me/transfer-account\n{bankBin, accountNumber, accountName}
  ref over SEC : SD00-A (RESTAURANT_PROFILE_UPDATE)
  SEC -> C --++ : update(request)
  C -> C : @Valid (BIN 6 số, số TK chỉ gồm chữ số, tên không dấu)
  break Thông tin không hợp lệ (4a)
    C --> UI : 400 INVALID_TRANSFER_ACCOUNT / VALIDATION_ERROR
  end
  C -> S ++ : update(request)
  group Giao dịch CSDL
    S -> RES ++ : findByIdForUpdate(restaurantId)
    RES -> DB ++ : SELECT … FOR UPDATE
    DB --> RES --
    RES --> S --
    S -> RES ++ : saveAndFlush(transferAccount mới)
    RES -> DB : UPDATE restaurants SET transfer_*
    RES --> S --
    S -> AUD : record(RESTAURANT_TRANSFER_ACCOUNT_UPDATED,\nbefore/after: số TK đã che)
  end
  S --> C -- : TransferAccountResponse
  C --> UI -- : 200 OK
  UI --> U : "Đã lưu tài khoản nhận tiền"
else Xoá cấu hình (3a)
  U -> UI : "Xoá cấu hình" → xác nhận
  UI -> SEC ++ : DELETE /api/v1/restaurants/me/transfer-account
  ref over SEC : SD00-A (RESTAURANT_PROFILE_UPDATE)
  SEC -> C --++ : clear()
  C -> S ++ : clear()
  group Giao dịch CSDL
    S -> RES : findByIdForUpdate → set transfer_* = NULL → saveAndFlush
    RES -> DB : UPDATE restaurants
    S -> AUD : record(RESTAURANT_TRANSFER_ACCOUNT_CLEARED)
  end
  S --> C --
  C --> UI -- : 204 No Content
  UI --> U -- : "Đã xoá. Thanh toán chuyển khoản sẽ không hiện QR"
end
@enduml
```

---

## SD07 – Quản lý link & QR thực đơn chung (UC07)

```plantuml
@startuml SD07_LinkThucDonChung
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD07 – Quản lý link & QR thực đơn chung (UC07)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng /\nQuản lý" as U
  boundary "Mục Link thực đơn" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "RestaurantMenuLinkController" as C
  control "RestaurantMenuLinkQueryService" as Q
  control "RestaurantMenuLinkCommandService" as S
  control "PublicLinkTokenGenerator" as TOK
  control "QrCodeRenderer /\nQrCardRenderer" as QR
  control "QrLifecycleService" as QRL
  control "AuditService" as AUD
  entity "Restaurant" as RES
  collections "QrOrderRequest[]" as REQ
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Link thực đơn"
UI -> SEC ++ : GET /api/v1/restaurants/me/menu-link
ref over SEC : SD00-A (RESTAURANT_PROFILE_UPDATE)
SEC -> C --++ : get()
C -> Q ++ : get()
Q -> RES ++ : findById(restaurantId)
RES -> DB : SELECT public_menu_token
RES --> Q --
Q --> C -- : MenuLinkResponse{url | null}
C --> UI -- : 200 OK
alt Chưa có link
  UI --> U : Hiển thị nút "Khởi tạo"
  U -> UI : Nhấn "Khởi tạo"
  UI -> SEC ++ : POST /api/v1/restaurants/me/menu-link
  SEC -> C --++ : initialize()
  C -> S ++ : initialize()
  group Giao dịch CSDL
    S -> RES ++ : findByIdForUpdate(restaurantId)
    RES --> S --
    S -> TOK ++ : generate()
    TOK --> S -- : token ngẫu nhiên (SecureRandom, base64url)
    S -> RES ++ : saveAndFlush(publicMenuToken = token)
    RES -> DB : UPDATE restaurants (UNIQUE token)
    RES --> S --
    break Trùng token (rất hiếm)
      S --> C : 409 PUBLIC_MENU_TOKEN_CONFLICT
    end
    S -> AUD : record(RESTAURANT_MENU_LINK_INITIALIZED)
  end
  S --> C -- : MenuLinkResponse{url}
  C --> UI -- : 200 OK
else Đã có link
  UI --> U : Hiển thị URL
end
opt Tải ảnh QR / thẻ QR để in
  U -> UI : Chọn "Tải ảnh QR" hoặc "Tải thẻ QR"
  UI -> SEC ++ : GET /api/v1/restaurants/me/menu-link/qr/image?format=png|svg\nhoặc /qr/card
  SEC -> C --++ : qrImage() / qrCard()
  C -> Q ++ : qrImage(format) / qrCard()
  break Chưa khởi tạo link (4b)
    Q --> C : 409 PUBLIC_MENU_LINK_NOT_INITIALIZED
  end
  Q -> QR ++ : render(url, format) / renderCard(url, tên nhà hàng)
  QR --> Q -- : byte[] ảnh
  Q --> C -- : QrImage
  C --> UI -- : 200 OK (image/png | image/svg+xml)
  UI --> U : Tải file về để in
end
opt Tạo lại link (4a)
  U -> UI : "Tạo lại link" → xác nhận
  UI -> SEC ++ : POST /api/v1/restaurants/me/menu-link/rotate {expectedToken}
  SEC -> C --++ : rotate(request)
  C -> S ++ : rotate(expectedToken, ip)
  group Giao dịch CSDL
    S -> RES ++ : findByIdForUpdate(restaurantId)
    RES --> S --
    break Token hiện tại ≠ expectedToken – người khác vừa tạo lại (E6)
      S --> C : 409 CONCURRENT_MENU_LINK_UPDATE
    end
    S -> TOK : generate() → token mới
    S -> RES : saveAndFlush(publicMenuToken = token mới)
    RES -> DB : UPDATE restaurants
    S -> QRL ++ : invalidateRestaurantCredential(restaurantId)
    QRL -> REQ ++ : huỷ các yêu cầu mang đi PENDING gắn token cũ
    REQ -> DB : UPDATE qr_order_requests SET status = 'CANCELLED'
    REQ --> QRL --
    QRL --> S --
    S -> AUD : record(RESTAURANT_MENU_LINK_ROTATED)
  end
  S --> C -- : MenuLinkResponse{url mới}
  C --> UI -- : 200 OK
  UI --> U -- : "Link cũ đã ngừng hoạt động, hãy in lại QR"
end
@enduml
```

---

## SD08a – Thêm nhân viên (UC08)

```plantuml
@startuml SD08a_ThemNhanVien
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD08a – Thêm nhân viên (UC08)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng /\nQuản lý" as U
  boundary "Màn hình\nNhân viên" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "StaffController" as C
  control "StaffQueryService" as Q
  control "StaffCommandService" as S
  control "StaffAccessService" as ACC
  control "StaffManagementPolicy" as POL
  control "StaffCapacityPolicy" as CAP
  control "AuditService" as AUD
  entity "User" as USR
  entity "Role" as ROLE
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Nhân viên"
UI -> SEC ++ : GET /api/v1/staff?role&status&q&page
ref over SEC : SD00-A (STAFF_VIEW)
SEC -> C --++ : search(filter)
C -> Q ++ : search(filter)
ref over Q : SD00-B (STAFF_MANAGEMENT)
Q -> USR ++ : tìm nhân viên của nhà hàng (phân trang)
USR -> DB : SELECT users JOIN roles WHERE restaurant_id = ?
USR --> Q --
Q --> C -- : Page<StaffResponse>
C --> UI -- : 200 OK
UI -> SEC ++ : GET /api/v1/staff/roles
SEC -> C --++ : roles()
C -> Q ++ : roles() → StaffManagementPolicy.assignableRoles(actor)
Q --> C -- : OWNER: MANAGER, WAITER, CASHIER, KITCHEN\nMANAGER: WAITER, CASHIER, KITCHEN
C --> UI -- : 200 OK
UI --> U : Danh sách nhân viên + nút "Thêm"
U -> UI : Nhập họ tên, email, SĐT, vai trò, mật khẩu khởi tạo → "Lưu"
UI -> SEC ++ : POST /api/v1/staff {name, email, phone, roleCode, initialPassword}
ref over SEC : SD00-A (STAFF_CREATE)
SEC -> C --++ : create(request)
C -> C : @Valid (email, mật khẩu ≥ 8 ký tự)
C -> S ++ : create(request)
S -> ACC ++ : requireAccess(actor) + assignableRole(actor, roleCode)
ref over ACC : SD00-B (STAFF_MANAGEMENT)
ACC -> POL ++ : requireAssignable(actor, roleCode)
POL --> ACC --
break Vai trò không được phép gán (3c)
  ACC --> C : 400 STAFF_ROLE_NOT_ALLOWED
end
ACC -> ROLE ++ : findSystemRole(roleCode)
ROLE --> ACC --
ACC --> S -- : Role
group Giao dịch CSDL
  S -> CAP ++ : requireCapacity(restaurantId, entitlement)
  CAP -> USR ++ : countActiveStaff(restaurantId) (khoá nhà hàng)
  USR -> DB ++ : SELECT count(*) FROM users\nWHERE restaurant_id = ? AND is_active AND role ≠ OWNER
  DB --> USR --
  USR --> CAP --
  break count ≥ entitlement.maxStaff (3b)
    CAP --> C : 409 STAFF_LIMIT_REACHED
    C --> UI : 409
    UI --> U : "Đã đạt giới hạn nhân viên của gói, hãy nâng cấp"
  end
  CAP --> S --
  S -> USR ++ : existsByEmail(email)
  USR -> DB : SELECT 1 FROM users WHERE email = ?
  USR --> S --
  break Email đã tồn tại (3a)
    S --> C : 409 EMAIL_EXISTS
  end
  S -> S : passwords.encode(initialPassword)
  S -> USR ++ : saveAndFlush(User{restaurantId, roleId, name, email,\nphone, passwordHash, isActive = true})
  USR -> DB ++ : INSERT INTO users
  DB --> USR --
  USR --> S --
  S -> AUD : record(STAFF_CREATED)
end
S --> C -- : StaffResponse
C --> UI -- : 201 Created
UI --> U -- : Nhân viên mới xuất hiện trong danh sách
@enduml
```

---

## SD08b – Sửa thông tin / vai trò nhân viên (UC08, luồng 2a)

```plantuml
@startuml SD08b_SuaNhanVien
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD08b – Sửa thông tin / vai trò nhân viên (UC08)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng /\nQuản lý" as U
  boundary "Màn hình\nChi tiết nhân viên" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "StaffController" as C
  control "StaffCommandService" as S
  control "StaffAccessService" as ACC
  control "StaffManagementPolicy" as POL
  control "RefreshTokenService" as RTS
  control "AuditService" as AUD
  entity "User" as USR
  collections "UserPermission[]" as OVR
end box
database "PostgreSQL" as DB

U -> UI ++ : Chọn nhân viên → "Sửa"
UI -> SEC ++ : GET /api/v1/staff/{staffId}
ref over SEC : SD00-A (STAFF_VIEW)
SEC --> UI -- : 200 StaffResponse
U -> UI : Sửa họ tên / email / SĐT / vai trò → "Lưu"
UI -> SEC ++ : PATCH /api/v1/staff/{staffId} {name?, email?, phone?, roleCode?}
ref over SEC : SD00-A (STAFF_UPDATE)
SEC -> C --++ : update(staffId, request)
C -> S ++ : update(staffId, request)
S -> ACC ++ : requireAccess(actor) + target(staffId)
ref over ACC : SD00-B (STAFF_MANAGEMENT)
ACC -> USR ++ : findByIdAndRestaurantId(staffId) FOR UPDATE
USR -> DB : SELECT … FOR UPDATE
USR --> ACC --
break Không thuộc nhà hàng (E8)
  ACC --> C : 404 USER_NOT_FOUND
end
ACC --> S -- : User + Role hiện tại
S -> POL ++ : requireTarget(actor, staffId, targetRole)
POL --> S --
break Sửa tài khoản Chủ nhà hàng (3d)
  S --> C : 403 OWNER_ACCOUNT_PROTECTED
end
break Tự sửa chính mình (3d)
  S --> C : 403 STAFF_SELF_MANAGEMENT_NOT_ALLOWED
end
break Quản lý sửa người ngang / cao hơn (3e)
  S --> C : 403 STAFF_TARGET_FORBIDDEN
end
break Không có trường thay đổi
  S --> C : 400 EMPTY_UPDATE_REQUEST
end
group Giao dịch CSDL
  opt Đổi email
    S -> USR ++ : existsByEmailAndIdNot(email, staffId)
    USR --> S --
    break Email đã được dùng
      S --> C : 409 EMAIL_EXISTS
    end
  end
  opt Đổi vai trò
    S -> ACC : assignableRole(actor, newRole)
    S -> OVR ++ : deleteAll(findByIdUserId(staffId))\n(xoá quyền cấp riêng theo vai trò cũ)
    OVR -> DB : DELETE FROM user_permissions WHERE user_id = ?
    OVR --> S --
    S -> RTS ++ : revokeAllActiveForUser(staffId)
    RTS -> DB : UPDATE auth_refresh_tokens SET revoked_at = now
    RTS --> S --
    S -> AUD : record(STAFF_ROLE_CHANGED)
  end
  S -> USR ++ : saveAndFlush(user)
  USR -> DB : UPDATE users SET …
  USR --> S --
  break Vi phạm ràng buộc / ghi đồng thời (E6)
    S --> C : 409 CONCURRENT_STAFF_UPDATE
  end
  S -> AUD : record(STAFF_UPDATED)
end
S --> C -- : StaffResponse
C --> UI -- : 200 OK
UI --> U -- : "Đã cập nhật" (đổi vai trò: nhân viên phải đăng nhập lại)
@enduml
```

---

## SD09 – Khoá / mở khoá tài khoản nhân viên (UC09)

```plantuml
@startuml SD09_KhoaNhanVien
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD09 – Khoá / mở khoá tài khoản nhân viên (UC09)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng /\nQuản lý" as U
  boundary "Màn hình\nNhân viên" as UI
  actor "Nhân viên\nbị khoá" as STF
  boundary "Thiết bị của\nnhân viên" as UI2
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "StaffController" as C
  control "StaffCommandService" as S
  control "StaffManagementPolicy" as POL
  control "StaffCapacityPolicy" as CAP
  control "RefreshTokenService" as RTS
  control "AuditService" as AUD
  entity "User" as USR
end box
database "PostgreSQL" as DB

U -> UI ++ : Chọn nhân viên → "Khoá tài khoản"
UI --> U : Hộp thoại xác nhận
U -> UI : Xác nhận
UI -> SEC ++ : PATCH /api/v1/staff/{staffId}/status {active = false, reason}
ref over SEC : SD00-A (STAFF_DISABLE)
SEC -> C --++ : status(staffId, request)
C -> S ++ : status(staffId, request)
ref over S : SD00-B (STAFF_MANAGEMENT)
S -> USR ++ : findByIdAndRestaurantId(staffId) FOR UPDATE
USR -> DB : SELECT … FOR UPDATE
USR --> S --
S -> POL ++ : requireTarget(actor, staffId, role)
POL --> S --
break Chủ nhà hàng / chính mình / cấp cao hơn (4a)
  S --> C : 403 OWNER_ACCOUNT_PROTECTED /\nSTAFF_SELF_MANAGEMENT_NOT_ALLOWED / STAFF_TARGET_FORBIDDEN
end
group Giao dịch CSDL
  alt Khoá (active = false)
    S -> USR : isActive = false → saveAndFlush
    USR -> DB : UPDATE users SET is_active = false
    S -> RTS ++ : revokeAllActiveForUser(staffId)
    RTS -> DB : UPDATE auth_refresh_tokens SET revoked_at = now\nWHERE user_id = ? AND revoked_at IS NULL
    RTS --> S --
    S -> AUD : record(STAFF_DISABLED)
  else Mở khoá (active = true) (1a)
    S -> CAP ++ : requireCapacity(restaurantId)
    CAP -> DB : SELECT count(*) nhân viên đang hoạt động
    break Vượt maxStaff của gói
      CAP --> C : 409 STAFF_LIMIT_REACHED
    end
    CAP --> S --
    S -> USR : isActive = true → saveAndFlush
    USR -> DB : UPDATE users SET is_active = true
    S -> AUD : record(STAFF_ENABLED)
  end
end
S --> C -- : StaffResponse
C --> UI -- : 200 OK
UI --> U -- : Cập nhật trạng thái trong danh sách
== Lần gọi tiếp theo của nhân viên bị khoá ==
STF -> UI2 ++ : Thao tác bất kỳ
UI2 -> SEC ++ : request kèm access token cũ
SEC -> USR : UserAccountStatusFilter: SELECT is_active
SEC --> UI2 -- : 401 ACCOUNT_INACTIVE
UI2 -> SEC ++ : POST /api/v1/auth/refresh
SEC --> UI2 -- : 401 INVALID_REFRESH_TOKEN (đã bị thu hồi)
UI2 --> STF -- : Đăng xuất, quay về màn hình đăng nhập
@enduml
```

---

## SD10 – Phân quyền riêng cho nhân viên (UC10)

```plantuml
@startuml SD10_PhanQuyen
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD10 – Phân quyền riêng cho nhân viên (UC10)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Màn hình\nPhân quyền" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "StaffPermissionController" as C
  control "StaffPermissionQueryService" as Q
  control "StaffPermissionCommandService" as S
  control "StaffAccessService" as ACC
  control "TenantPermissionAssignmentPolicy" as POL
  control "PermissionService" as PS
  control "RefreshTokenService" as RTS
  control "AuditService" as AUD
  entity "Permission" as PER
  collections "UserPermission[]" as OVR
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Phân quyền" của một nhân viên
par Tải danh mục quyền
  UI -> SEC ++ : GET /api/v1/staff/permissions
  ref over SEC : SD00-A (STAFF_PERMISSION_MANAGE)
  SEC -> C --++ : catalog()
  C -> Q ++ : catalog()
  Q -> PER ++ : quyền is_active, thuộc module được phép gán
  PER -> DB : SELECT … FROM permissions
  PER --> Q --
  Q --> C -- : danh mục theo module (tên, mô tả tiếng Việt)
  C --> UI -- : 200 OK
else Tải quyền hiện tại của nhân viên
  UI -> SEC ++ : GET /api/v1/staff/{staffId}/permissions
  SEC -> C --++ : get(staffId)
  C -> Q ++ : snapshot(staffId)
  Q -> DB : SELECT role_permissions, user_permissions
  Q --> C -- : {roleGrants, grants, denies, effective}
  C --> UI -- : 200 OK
end
UI --> U : Hiển thị ma trận quyền (theo vai trò / ALLOW / DENY / hiệu lực)
U -> UI : Bật / tắt quyền → "Lưu"
UI -> SEC ++ : PUT /api/v1/staff/{staffId}/permissions {grants[], denies[]}
ref over SEC : SD00-A (STAFF_PERMISSION_MANAGE)
SEC -> C --++ : replace(staffId, request)
C -> S ++ : replace(staffId, request)
S -> ACC ++ : requireAccess(actor) + target(staffId)
ref over ACC : SD00-B (STAFF_PERMISSION)
ACC --> S -- : User đích
S -> POL ++ : normalize(grants), normalize(denies)
POL --> S --
S -> PER ++ : findByCodeIn(grants ∪ denies)
PER -> DB : SELECT … FROM permissions WHERE code IN (…)
PER --> S --
S -> PS ++ : getEffectivePermissionCodes(actor.userId)
PS --> S -- : quyền của người cấp
S -> POL ++ : validate(grants, denies, permissions, quyền người cấp)
POL --> S --
break Một quyền vừa ALLOW vừa DENY (4c)
  S --> C : 400 PERMISSION_EFFECT_CONFLICT
end
break Mã quyền không tồn tại / ngừng dùng (4d)
  S --> C : 400 PERMISSION_NOT_FOUND
end
break Quyền chỉ dành cho chủ / quản trị (4b)
  S --> C : 400 PERMISSION_NOT_ASSIGNABLE
end
break Cấp quyền mà người cấp không có (4a)
  S --> C : 403 PERMISSION_ESCALATION_NOT_ALLOWED
  C --> UI : 403
  UI --> U : "Bạn không thể cấp quyền mà mình không có"
end
group Giao dịch CSDL
  S -> OVR ++ : deleteAll(findByIdUserId(staffId))
  OVR -> DB : DELETE FROM user_permissions WHERE user_id = ?
  OVR --> S --
  S -> OVR ++ : saveAllAndFlush(UserPermission{effect = GRANT | DENY})
  OVR -> DB : INSERT INTO user_permissions (…)
  OVR --> S --
  S -> RTS ++ : revokeAllActiveForUser(staffId)
  RTS -> DB : UPDATE auth_refresh_tokens SET revoked_at = now
  RTS --> S --
  S -> AUD : record(STAFF_PERMISSIONS_UPDATED, before, after)
end
S -> Q ++ : snapshot(staffId)
Q --> S -- : quyền hiệu lực mới = (vai trò ∪ GRANT) − DENY
S --> C -- : StaffPermissionResponse
C --> UI -- : 200 OK
UI --> U -- : "Đã lưu. Nhân viên cần đăng nhập lại để nhận quyền mới"
@enduml
```
