# Sequence diagram – Nhóm 12: Quản trị nền tảng SaaS (SD57–SD63)

Quy ước lifeline và các đoạn `ref` SD00-A…E: xem [00-quy-uoc.md](00-quy-uoc.md).

Mọi API của nhóm này có điều kiện `@adminSecurity.isSystemSuperAdmin(authentication) and hasAuthority(...)`: tài khoản `SUPER_ADMIN` **hệ thống** (không thuộc nhà hàng) và có quyền tương ứng. Bước kiểm tra này được ghi là `SD00-A (ADMIN + <quyền>)`.

---

## SD57 – Xem bảng điều khiển & doanh thu hệ thống (UC57)

```plantuml
@startuml SD57_Dashboard
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD57 – Xem bảng điều khiển & doanh thu hệ thống (UC57)

box "Frontend" #F7F7F7
  actor "Quản trị viên\nhệ thống" as A
  boundary "Trang Dashboard" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain\n+ AdminSecurity" as SEC
  control "AdminDashboardController" as C
  control "AdminDashboardQueryService" as Q
  control "JpaRestaurantStatisticsQuery" as RQ
  control "JpaSubscriptionStatisticsQuery" as SQ
  control "JpaCatalogStatisticsQuery" as CQ
  control "AdminRevenueQueryService" as RV
  control "JdbcRevenueStatisticsQuery" as JQ
  collections "Restaurant[]" as RES
  collections "RestaurantSubscription[]" as SUB
  collections "PackagePlan[] / Feature[]" as PKG
end box
database "PostgreSQL" as DB

A -> UI ++ : Đăng nhập → mở "Dashboard"
UI -> SEC ++ : GET /api/v1/admin/dashboard/summary
ref over SEC : SD00-A (ADMIN + ADMIN_DASHBOARD_VIEW)
SEC -> C --++ : summary()
C -> Q ++ : getSummary(now)
par Thống kê nhà hàng
  Q -> RQ ++ : theo trạng thái, nhà hàng mới 30 ngày
  RQ -> RES : SELECT status, count(*) … GROUP BY status
  RQ --> Q --
else Thống kê subscription
  Q -> SQ ++ : đang hoạt động / sắp hết hạn / đã hết hạn theo gói
  SQ -> SUB : SELECT package, status, count(*) …
  SQ --> Q --
else Danh mục
  Q -> CQ ++ : số gói, số tính năng đang bán
  CQ -> PKG : SELECT count(*) …
  CQ --> Q --
end
Q --> C -- : AdminDashboardSummaryResponse
C --> UI -- : 200 OK
UI --> A : Các thẻ số liệu
A -> UI : Chọn số tháng cho biểu đồ doanh thu
UI -> SEC ++ : GET /api/v1/admin/dashboard/revenue?months=12
SEC -> C --++ : revenue(months)
break months ngoài 3–24 (3a)
  C --> UI : 400 VALIDATION_ERROR
end
C -> RV ++ : revenue(months)
RV -> JQ ++ : revenueByMonth(from, to, Asia/Ho_Chi_Minh)
JQ -> DB : SELECT date_trunc('month', activated_at AT TIME ZONE …),\nsum(price_amount), online (từ đơn mua) / admin gán\nFROM restaurant_subscriptions GROUP BY 1
JQ --> RV --
RV --> C -- : AdminRevenueResponse (điền 0 cho tháng trống)
C --> UI -- : 200 OK
UI --> A -- : Biểu đồ doanh thu nền tảng theo tháng
@enduml
```

---

## SD58 – Quản lý nhà hàng (UC58)

```plantuml
@startuml SD58_QuanLyNhaHang
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD58 – Quản lý nhà hàng: xem / khoá-mở / mức sử dụng / ghi chú (UC58)

box "Frontend" #F7F7F7
  actor "Quản trị viên\nhệ thống" as A
  boundary "Trang Nhà hàng" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain\n+ AdminSecurity" as SEC
  control "AdminRestaurantController" as C
  control "RestaurantAdminQueryService" as Q
  control "RestaurantAdminCommandService" as S
  control "RefreshTokenRestaurantSessionRevoker" as REV
  control "AdminRestaurantUsageController /\nAdminRestaurantUsageService" as USG
  control "AdminRestaurantNoteController /\nAdminRestaurantNoteService" as NOTE
  control "AuditService" as AUD
  entity "Restaurant" as RES
  collections "User[] / RestaurantSubscription" as REL
  collections "AuthRefreshToken[]" as TOK
  entity "RestaurantAdminNote" as N
end box
database "PostgreSQL" as DB

A -> UI ++ : Mở "Nhà hàng", tìm theo tên / mã / email, lọc trạng thái
UI -> SEC ++ : GET /api/v1/admin/restaurants?q&status&page
ref over SEC : SD00-A (ADMIN + RESTAURANT_VIEW)
SEC -> C --++ : search(filter)
C -> Q ++ : search(filter)
Q -> RES : SELECT restaurants JOIN chủ nhà hàng, gói hiện tại
Q --> C -- : Page<AdminRestaurantSummary>
C --> UI -- : 200 OK
A -> UI : Chọn nhà hàng
UI -> SEC ++ : GET /api/v1/admin/restaurants/{restaurantId}
SEC -> C --++ : detail(restaurantId)
C -> Q ++ : findDetail(restaurantId)
Q -> RES ++ : findById
RES --> Q --
break Không tồn tại (3a)
  Q --> C : 404 RESTAURANT_NOT_FOUND
end
Q -> REL : chủ nhà hàng, gói đang dùng
Q --> C -- : AdminRestaurantDetail
C --> UI -- : 200 OK
alt Khoá / tạm ngưng nhà hàng (extend)
  A -> UI : "Khoá nhà hàng" → chọn INACTIVE | SUSPENDED, nhập lý do
  UI -> SEC ++ : PATCH /api/v1/admin/restaurants/{restaurantId}/status {status, reason}
  ref over SEC : SD00-A (ADMIN + RESTAURANT_MANAGE)
  SEC -> C --++ : updateStatus(restaurantId, request)
  C -> S ++ : updateStatus(restaurantId, request)
  group Giao dịch CSDL
    S -> RES ++ : findByIdForUpdate
    RES --> S --
    alt Trạng thái không đổi
      S --> C : no-op
    else Khoá
      S -> RES : status = INACTIVE / SUSPENDED → UPDATE restaurants
      S -> REV ++ : revokeAllActiveForRestaurant(restaurantId)
      REV -> TOK : UPDATE auth_refresh_tokens SET revoked_at = now\n(mọi người dùng của nhà hàng)
      REV --> S --
      S -> AUD : record(RESTAURANT_STATUS_CHANGED, reason)
    else Mở khoá (4a)
      S -> RES : status = ACTIVE → UPDATE
      S -> AUD : record(RESTAURANT_STATUS_CHANGED, reason)
    end
  end
  S --> C --
  C --> UI -- : 200 OK
  note right of UI : Nhân viên nhà hàng bị chặn ở SD00-A\n(403 RESTAURANT_INACTIVE), thực đơn QR ngừng hoạt động
else Xem mức sử dụng (4b)
  UI -> SEC ++ : GET /api/v1/admin/restaurants/{restaurantId}/usage
  ref over SEC : SD00-A (ADMIN + RESTAURANT_VIEW)
  SEC -> USG --++ : usage(restaurantId)
  USG -> DB : đếm đơn, nhân viên, bàn, món… 30 ngày gần nhất\nso với giới hạn của gói hiệu lực
  USG --> UI -- : 200 OK
else Ghi chú nội bộ (4c)
  UI -> SEC ++ : GET | POST /api/v1/admin/restaurants/{restaurantId}/notes {content}\n| DELETE …/notes/{noteId}
  ref over SEC : SD00-A (ADMIN + RESTAURANT_VIEW / RESTAURANT_MANAGE)
  SEC -> NOTE --++ : list / add / delete
  NOTE -> N : INSERT | UPDATE deleted_at (xoá mềm)
  break Ghi chú không tồn tại (4c-a)
    NOTE --> UI : 404 NOTE_NOT_FOUND
  end
  NOTE -> AUD : record(ADMIN_RESTAURANT_NOTE_ADDED / _DELETED)
  NOTE --> UI -- : 200 / 201 / 204
end
UI --> A -- : 
@enduml
```

---

## SD59 – Hỗ trợ tài khoản người dùng nhà hàng (UC59)

```plantuml
@startuml SD59_HoTroTaiKhoan
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD59 – Hỗ trợ tài khoản người dùng nhà hàng (UC59)

box "Frontend" #F7F7F7
  actor "Quản trị viên\nhệ thống" as A
  boundary "Chi tiết nhà hàng →\ntab Người dùng" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain\n+ AdminSecurity" as SEC
  control "AdminRestaurantUserController" as C
  control "AdminRestaurantUserQueryService" as Q
  control "AdminRestaurantUserCommandService" as S
  control "SecureRandomTemporaryPasswordGenerator" as GEN
  control "RefreshTokenService" as RTS
  control "AuditService" as AUD
  entity "User" as USR
  collections "AuthRefreshToken[]" as TOK
end box
database "PostgreSQL" as DB

A -> UI ++ : Mở chi tiết nhà hàng (include SD58) → tab "Người dùng"
UI -> SEC ++ : GET /api/v1/admin/restaurants/{restaurantId}/users?q&page
ref over SEC : SD00-A (ADMIN + RESTAURANT_VIEW)
SEC -> C --++ : search(restaurantId, filter)
C -> Q ++ : search(restaurantId, filter)
Q -> USR : SELECT users JOIN roles WHERE restaurant_id = ?
Q --> C --
C --> UI -- : 200 Page<AdminUserSummary>
A -> UI : Chọn người dùng
alt Cấp mật khẩu tạm (luồng chính)
  A -> UI : "Cấp mật khẩu tạm" → nhập lý do (xác minh yêu cầu hỗ trợ)
  UI -> SEC ++ : POST …/users/{userId}/temporary-password {reason}
  ref over SEC : SD00-A (ADMIN + RESTAURANT_MANAGE)
  SEC -> C --++ : issueTemporaryPassword(restaurantId, userId, request)
  C -> S ++ : issueTemporaryPassword(...)
  group Giao dịch CSDL
    S -> USR ++ : findByIdAndRestaurantId FOR UPDATE
    USR --> S --
    break Người dùng không thuộc nhà hàng (2b)
      S --> C : 404 USER_NOT_FOUND
    end
    S -> GEN ++ : generate() – 12 ký tự ngẫu nhiên (SecureRandom)
    GEN --> S -- : mật khẩu tạm
    S -> USR : passwordHash = BCrypt(mật khẩu tạm) → UPDATE users
    S -> RTS ++ : revokeAllActiveForUser(userId)
    RTS -> TOK : UPDATE auth_refresh_tokens SET revoked_at = now
    RTS --> S --
    S -> AUD : record(ADMIN_USER_PASSWORD_RESET, reason)\n(không ghi mật khẩu vào nhật ký)
  end
  S --> C -- : {temporaryPassword} (trả về một lần)
  C --> UI -- : 200 OK, Cache-Control: no-store
  UI --> A : Hiển thị mật khẩu tạm một lần → chuyển cho người dùng qua kênh an toàn
else Khoá / mở khoá tài khoản (2a)
  A -> UI : "Khoá tài khoản" | "Mở khoá" → nhập lý do
  UI -> SEC ++ : PATCH …/users/{userId}/status {active, reason}
  ref over SEC : SD00-A (ADMIN + RESTAURANT_MANAGE)
  SEC -> C --++ : updateStatus(...)
  C -> S ++ : updateStatus(...)
  group Giao dịch CSDL
    S -> USR : FOR UPDATE → isActive = active → UPDATE users
    opt Khoá
      S -> RTS : revokeAllActiveForUser(userId)
    end
    S -> AUD : record(ADMIN_USER_DISABLED / ADMIN_USER_ENABLED, reason)
  end
  S --> C --
  C --> UI -- : 200 OK
end
UI --> A -- : 
@enduml
```

---

## SD60a – Quản lý gói dịch vụ & gán tính năng (UC60)

```plantuml
@startuml SD60a_QuanLyGoi
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD60a – Quản lý gói dịch vụ & gán tính năng vào gói (UC60)

box "Frontend" #F7F7F7
  actor "Quản trị viên\nhệ thống" as A
  boundary "Trang Gói dịch vụ" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain\n+ AdminSecurity" as SEC
  control "AdminPackageController" as C
  control "PackageAdminService" as S
  control "PackageLimitPolicy" as LIM
  control "PackageFeatureAssignmentService" as ASG
  control "AuditService" as AUD
  entity "PackagePlan" as PKG
  entity "Feature" as F
  collections "PackageFeature[]" as PF
end box
database "PostgreSQL" as DB

A -> UI ++ : Mở "Gói dịch vụ"
UI -> SEC ++ : GET /api/v1/admin/packages
ref over SEC : SD00-A (ADMIN + PACKAGE_VIEW)
SEC --> UI -- : 200 danh sách gói (kể cả ngừng bán) + tính năng
alt Thêm gói (luồng chính)
  A -> UI : "Thêm gói" → mã, tên, mô tả, giá, tiền tệ, chu kỳ tháng, maxStaff
  UI -> SEC ++ : POST /api/v1/admin/packages {…}
  ref over SEC : SD00-A (ADMIN + PACKAGE_MANAGE)
  SEC -> C --++ : createPackage(request)
  C -> S ++ : create(request)
  S -> LIM ++ : validate(currency, billingCycleMonths, maxStaff)
  LIM --> S --
  break Tiền tệ / giới hạn sai (3b)
    S --> C : 400 INVALID_CURRENCY_CODE / INVALID_PACKAGE_LIMIT /\nINVALID_STAFF_LIMIT_CONFIG
  end
  group Giao dịch CSDL
    S -> PKG ++ : saveAndFlush(PackagePlan{code, price, active})
    PKG -> DB : INSERT INTO packages (UNIQUE code)
    PKG --> S --
    break Mã gói trùng (3a)
      S --> C : 409 PACKAGE_ALREADY_EXISTS
    end
    S -> AUD : record(PACKAGE_CREATED)
  end
  S --> C -- : PackageResponse
  C --> UI -- : 201 Created
else Sửa gói / ngừng bán (2a)
  UI -> SEC ++ : PUT /api/v1/admin/packages/{packageCode} {…, active}
  ref over SEC : SD00-A (ADMIN + PACKAGE_MANAGE)
  SEC -> C --++ : updatePackage(...)
  C -> S ++ : update(...)
  group Giao dịch CSDL
    S -> PKG : findByCodeForUpdate (khoá bi quan)
    break Không tồn tại
      S --> C : 404 PACKAGE_NOT_FOUND
    end
    S -> PKG : UPDATE packages
    S -> AUD : record(PACKAGE_UPDATED)
  end
  S --> C --
  C --> UI -- : 200 OK
end
opt Gán / gỡ tính năng (bước 4–5, 4a)
  A -> UI : Chọn gói → "Thêm tính năng" (+ giới hạn) / "Gỡ"
  UI -> SEC ++ : POST | DELETE /api/v1/admin/packages/{packageCode}/features/{featureCode}\n{limits?}
  ref over SEC : SD00-A (ADMIN + PACKAGE_MANAGE)
  SEC -> C --++ : addFeature / removeFeature
  C -> S ++ : addFeature / removeFeature
  group Giao dịch CSDL
    S -> PKG : findByCodeForUpdate
    S -> F ++ : findByCode(featureCode)
    F --> S --
    break Tính năng không tồn tại
      S --> C : 404 FEATURE_NOT_FOUND
    end
    S -> ASG ++ : prepare / replace(package, feature, limits)
    ASG -> PF : INSERT | DELETE package_features
    ASG --> S --
    break Đã có trong gói (5a)
      S --> C : 409 PACKAGE_FEATURE_ALREADY_EXISTS
    end
    break Gỡ tính năng không có trong gói (5a)
      S --> C : 404 PACKAGE_FEATURE_NOT_FOUND
    end
    S -> AUD : record(PACKAGE_FEATURE_ADDED / PACKAGE_FEATURE_REMOVED)
  end
  S --> C --
  C --> UI -- : 200 OK
end
UI --> A -- : Danh mục cập nhật
note over PKG : Subscription đã kích hoạt không đổi\n(quyền lợi nằm trong feature snapshot – SD16a)
@enduml
```

---

## SD60b – Quản lý danh mục tính năng (UC60, luồng 1a)

```plantuml
@startuml SD60b_TinhNang
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD60b – Quản lý danh mục tính năng (UC60)

box "Frontend" #F7F7F7
  actor "Quản trị viên\nhệ thống" as A
  boundary "Trang Tính năng" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain\n+ AdminSecurity" as SEC
  control "AdminPackageController" as C
  control "FeatureAdminService" as S
  control "AuditService" as AUD
  entity "Feature" as F
end box
database "PostgreSQL" as DB

A -> UI ++ : Mở "Tính năng"
UI -> SEC ++ : GET /api/v1/admin/features
ref over SEC : SD00-A (ADMIN + PACKAGE_VIEW)
SEC -> C --++ : features()
C -> S ++ : findAll()
S -> F : SELECT … FROM features
S --> C --
C --> UI -- : 200 OK
alt Thêm tính năng
  A -> UI : mã, tên, mô tả
  UI -> SEC ++ : POST /api/v1/admin/features {code, name, description}
  ref over SEC : SD00-A (ADMIN + PACKAGE_MANAGE)
  SEC -> C --++ : createFeature(request)
  C -> S ++ : create(request)
  group Giao dịch CSDL
    S -> F : saveAndFlush → INSERT INTO features (UNIQUE code)
    break Mã trùng (3a)
      S --> C : 409 FEATURE_ALREADY_EXISTS
    end
    S -> AUD : record(FEATURE_CREATED)
  end
  S --> C --
  C --> UI -- : 201 Created
else Sửa / bật-tắt tính năng
  UI -> SEC ++ : PUT /api/v1/admin/features/{featureCode} {name, description, active}
  ref over SEC : SD00-A (ADMIN + PACKAGE_MANAGE)
  SEC -> C --++ : updateFeature(...)
  C -> S ++ : update(...)
  group Giao dịch CSDL
    S -> F : findByCode FOR UPDATE → UPDATE features
    break Không tồn tại
      S --> C : 404 FEATURE_NOT_FOUND
    end
    S -> AUD : record(FEATURE_UPDATED / FEATURE_DISABLED)
  end
  S --> C --
  C --> UI -- : 200 OK
end
UI --> A -- : 
note over F : Tính năng bị tắt không còn xuất hiện ở bảng giá (SD11)\nvà không được chụp vào báo giá mới (SD13)
@enduml
```

---

## SD61 – Quản lý subscription của nhà hàng (UC61)

```plantuml
@startuml SD61_SubscriptionAdmin
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD61 – Quản lý subscription của nhà hàng: gán / kích hoạt / đổi gói / huỷ (UC61)

box "Frontend" #F7F7F7
  actor "Quản trị viên\nhệ thống" as A
  boundary "Chi tiết nhà hàng →\ntab Gói dịch vụ" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain\n+ AdminSecurity" as SEC
  control "AdminSubscriptionQueryController" as QC
  control "AdminSubscriptionController" as C
  control "SubscriptionCommandService" as S
  control "SubscriptionExpirationService" as EXP
  control "FeatureSnapshotFactory" as SNAP
  control "AuditService" as AUD
  entity "Restaurant" as RES
  entity "PackagePlan" as PKG
  entity "RestaurantSubscription" as SUB
  entity "SubscriptionPurchase" as PUR
end box
database "PostgreSQL" as DB

A -> UI ++ : Mở tab "Gói dịch vụ" của nhà hàng
UI -> SEC ++ : GET /api/v1/admin/restaurants/{restaurantId}/subscriptions
ref over SEC : SD00-A (ADMIN + SUBSCRIPTION_VIEW)
SEC -> QC --++ : byRestaurant(restaurantId)
QC -> SUB : SELECT … ORDER BY created_at DESC
QC --> UI -- : 200 danh sách subscription
A -> UI : "Gán gói" → chọn gói, thời gian bắt đầu / kết thúc
UI -> SEC ++ : POST /api/v1/admin/restaurants/{restaurantId}/subscriptions\n{packageCode, startAt, endAt, autoRenew, priceAmount, currencyCode}
ref over SEC : SD00-A (ADMIN + SUBSCRIPTION_MANAGE)
SEC -> C --++ : create(restaurantId, request)
C -> S ++ : create(restaurantId, request)
group Giao dịch CSDL
  S -> RES ++ : findByIdForUpdate(restaurantId)
  RES --> S --
  S -> EXP : reconcile – chuyển ACTIVE quá hạn sang EXPIRED
  S -> SUB ++ : còn PENDING?
  SUB --> S --
  break Đã có subscription PENDING (2a)
    S --> C : 409 SUBSCRIPTION_PENDING_EXISTS
  end
  S -> PUR ++ : findOpen(restaurantId)
  PUR --> S --
  break Nhà hàng đang có đơn mua mở (2a)
    S --> C : 409 PURCHASE_IN_PROGRESS
  end
  break startAt ≥ endAt (2b)
    S --> C : 400 INVALID_SUBSCRIPTION_PERIOD
  end
  S -> PKG : findByCode(packageCode) – còn hoạt động?
  S -> SUB : save(RestaurantSubscription{status = PENDING, period, price})
  SUB -> DB : INSERT INTO restaurant_subscriptions\n(UNIQUE một PENDING / nhà hàng)
  S -> AUD : record(SUBSCRIPTION_CREATED)
end
S --> C -- : SubscriptionResponse (PENDING)
C --> UI -- : 201 Created
alt Kích hoạt (bước 3)
  A -> UI : "Kích hoạt"
  UI -> SEC ++ : POST …/subscriptions/{subscriptionId}/activate
  SEC -> C --++ : activate(...)
  C -> S ++ : activate(...)
  group Giao dịch CSDL
    S -> RES : findByIdForUpdate
    S -> SUB : findForUpdate + subscription ACTIVE còn hiệu lực?
    break Chồng lấn gói hiệu lực (3c)
      S --> C : 409 SUBSCRIPTION_OVERLAP / SUBSCRIPTION_ALREADY_ACTIVE
    end
    break Không ở PENDING (3d)
      S --> C : 409 INVALID_SUBSCRIPTION_TRANSITION
    end
    S -> SNAP ++ : create(package) – đọc danh mục hiện tại
    SNAP --> S -- : featureSnapshot{schemaVersion 2, features, maxStaff}
    S -> SUB : status = ACTIVE, activatedAt, featureSnapshot → UPDATE
    S -> AUD : record(SUBSCRIPTION_ACTIVATED)
  end
  S --> C --
  C --> UI -- : 200 OK
else Đổi gói (3a)
  UI -> SEC ++ : POST …/{subscriptionId}/change-package {packageCode, endAt, priceAmount, …}
  SEC -> C --++ : changePackage(...)
  C -> S ++ : changePackage(...)
  group Giao dịch CSDL
    S -> SUB : findForUpdate – ACTIVE?
    break Đổi sang chính gói hiện tại (3d)
      S --> C : 409 SAME_PACKAGE_CHANGE_NOT_ALLOWED
    end
    S -> SNAP : create(gói mới)
    S -> SUB : packageId, featureSnapshot mới → UPDATE
    S -> AUD : record(SUBSCRIPTION_PACKAGE_CHANGED)
  end
  S --> C --
  C --> UI -- : 200 OK
else Huỷ gói (3b)
  UI -> SEC ++ : POST …/{subscriptionId}/cancel
  SEC -> C --++ : cancel(...)
  C -> S ++ : cancel(...)
  group Giao dịch CSDL
    S -> SUB : findForUpdate → status = CANCELLED, cancelledAt → UPDATE
    S -> AUD : record(SUBSCRIPTION_CANCELLED)
  end
  S --> C --
  C --> UI -- : 200 OK
  note right of UI : Nhà hàng mất quyền dùng tính năng ngay\n(SD00-B trả 403 SUBSCRIPTION_NOT_ACTIVE)
end
UI --> A -- : 
@enduml
```

---

## SD62a – Xử lý giao dịch chuyển khoản cần duyệt (UC62, luồng chính, 3a, 3b)

```plantuml
@startuml SD62a_DuyetGiaoDich
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD62a – Xử lý giao dịch chuyển khoản cần duyệt (UC62)

box "Frontend" #F7F7F7
  actor "Quản trị viên\nhệ thống" as A
  boundary "Trang Giao dịch\nchuyển khoản" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain\n+ AdminSecurity" as SEC
  control "AdminPaymentEventController" as C
  control "AdminPaymentEventQueryService" as Q
  control "AdminPaymentEventReviewService" as S
  control "ManualPaymentAcceptancePolicy" as POL
  control "PurchaseActivationService" as ACT
  control "AuditService" as AUD
  entity "SubscriptionPaymentEvent" as EVT
  entity "SubscriptionPurchase" as PUR
  entity "SubscriptionPaymentAttempt" as ATT
end box
database "PostgreSQL" as DB

UI -> SEC ++ : GET /api/v1/admin/payment-reviews/counts
ref over SEC : SD00-A (ADMIN + SUBSCRIPTION_PAYMENT_REVIEW)
SEC -> C --++ : counts()
C -> Q ++ : reviewCounts()
Q -> DB : đếm giao dịch / đơn REVIEW_REQUIRED
Q --> C --
C --> UI -- : 200 {events, purchases} → huy hiệu sidebar
A -> UI ++ : Mở "Giao dịch chuyển khoản", lọc state = REVIEW_REQUIRED
UI -> SEC ++ : GET /api/v1/admin/payment-events?state&reviewReason&restaurantId&q&page
SEC -> C --++ : search(filter)
C -> Q ++ : search(filter)
Q -> EVT : SELECT … FROM subscription_payment_events
Q --> C --
C --> UI -- : 200 OK
A -> UI : Chọn giao dịch
UI -> SEC ++ : GET /api/v1/admin/payment-events/{eventId}
SEC --> UI -- : số tiền, nội dung, thời điểm, lý do cần duyệt, đơn liên quan
A -> A : Xác minh với chủ nhà hàng
alt Chấp nhận thủ công (luồng chính)
  A -> UI : "Chấp nhận" → ghi chú, chọn đơn mua (nếu giao dịch chưa gắn đơn)
  UI -> SEC ++ : POST /api/v1/admin/payment-events/{eventId}/accept {note, purchaseId?}
  SEC -> C --++ : accept(eventId, request)
  C -> S ++ : accept(eventId, request, admin)
  group Giao dịch CSDL (khoá theo thứ tự restaurant → purchase → attempt → event)
    S -> EVT ++ : findForUpdate(eventId)
    EVT --> S --
    S -> PUR ++ : findForUpdate(purchaseId)
    PUR --> S --
    S -> POL ++ : check(event, purchase)
    POL --> S --
    break Giao dịch không ở REVIEW_REQUIRED (4a)
      S --> C : 409 PAYMENT_EVENT_NOT_IN_REVIEW
    end
    break Không phải tiền vào (4a)
      S --> C : 409 PAYMENT_EVENT_NOT_INCOMING
    end
    break Giao dịch đã gắn đơn khác (4a)
      S --> C : 409 PAYMENT_EVENT_LINKED_ELSEWHERE
    end
    break Đơn đã có tiền (4b)
      S --> C : 409 PURCHASE_ALREADY_PAID
    end
    S -> ATT : lượt PENDING → SUCCESS
    S -> PUR : status = PAID, paidAt, paidEventId → UPDATE
    S -> EVT : state = CLOSED, reviewedBy, reviewNote, purchaseId → UPDATE
    S -> AUD : record(SUBSCRIPTION_PAYMENT_MANUALLY_ACCEPTED)
  end
  S -> ACT ++ : activateNow(purchaseId)
  ref over ACT : SD16a – kích hoạt gói
  ACT --> S --
  S --> C --
  C --> UI -- : 200 OK
else Thử lại (3a)
  A -> UI : "Thử lại"
  UI -> SEC ++ : POST …/payment-events/{eventId}/retry
  SEC -> C --++ : retry(eventId)
  C -> S ++ : retry(eventId)
  S -> EVT : state = RETRY_PENDING, nextAttemptAt = now → UPDATE
  S -> AUD : record(SUBSCRIPTION_PAYMENT_REVIEW_RETRIED)
  S --> C --
  C --> UI -- : 200 OK
  note right of UI : Worker xử lý lại ở SD15 (giai đoạn 2)
else Đóng giao dịch (3b)
  A -> UI : "Đóng" → ghi chú (≥ 10 ký tự), mã bằng chứng (≥ 3 ký tự)
  UI -> SEC ++ : POST …/payment-events/{eventId}/close {note, resolutionReference}
  SEC -> C --++ : close(eventId, request)
  C -> S ++ : close(eventId, request)
  S -> EVT : state = CLOSED, reviewNote, resolutionReference → UPDATE
  S -> AUD : record(SUBSCRIPTION_PAYMENT_REVIEW_CLOSED)
  S --> C --
  C --> UI -- : 200 OK
end
UI --> A -- : 
@enduml
```

---

## SD62b – Xử lý đơn mua gói cần duyệt (UC62, luồng 2a)

```plantuml
@startuml SD62b_DuyetDonMua
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD62b – Xử lý đơn mua gói cần duyệt: đóng đơn / kích hoạt lại (UC62)

box "Frontend" #F7F7F7
  actor "Quản trị viên\nhệ thống" as A
  boundary "Trang Đơn mua gói" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain\n+ AdminSecurity" as SEC
  control "AdminPurchaseController" as C
  control "AdminPurchaseQueryService" as Q
  control "AdminPurchaseReviewService" as S
  control "PurchaseActivationService" as ACT
  control "AuditService" as AUD
  entity "SubscriptionPurchase" as PUR
  collections "SubscriptionPaymentAttempt[] /\nSubscriptionPaymentEvent[]" as REL
end box
database "PostgreSQL" as DB

A -> UI ++ : Mở "Đơn mua gói", lọc theo trạng thái / nhà hàng
UI -> SEC ++ : GET /api/v1/admin/subscription-purchases?status&restaurantId&q&page
ref over SEC : SD00-A (ADMIN + SUBSCRIPTION_VIEW)
SEC -> C --++ : search(filter)
C -> Q ++ : search(filter)
Q -> PUR : SELECT … FROM subscription_purchases
Q --> C --
C --> UI -- : 200 OK
A -> UI : Chọn đơn
UI -> SEC ++ : GET /api/v1/admin/subscription-purchases/{purchaseId}
SEC -> C --++ : detail(purchaseId)
C -> Q ++ : detail(purchaseId)
Q -> REL : các lần tạo QR + giao dịch liên quan
Q --> C --
C --> UI -- : 200 OK
alt Đóng đơn REVIEW_REQUIRED
  A -> UI : "Đóng đơn" → ghi chú (hoàn tiền xử lý ngoài hệ thống)
  UI -> SEC ++ : POST …/subscription-purchases/{purchaseId}/close {note}
  ref over SEC : SD00-A (ADMIN + SUBSCRIPTION_PAYMENT_REVIEW)
  SEC -> C --++ : close(purchaseId, request)
  C -> S ++ : close(purchaseId, request)
  group Giao dịch CSDL
    S -> PUR ++ : findForUpdate
    PUR --> S --
    break Đơn không ở REVIEW_REQUIRED (4b)
      S --> C : 409 PURCHASE_NOT_IN_REVIEW
    end
    S -> PUR : status = CLOSED, closedAt, note → UPDATE (giải phóng slot đơn mở)
    S -> AUD : record(SUBSCRIPTION_PURCHASE_CLOSED)
  end
  S --> C --
  C --> UI -- : 200 OK
else Kích hoạt lại đơn đã nhận tiền nhưng bị chặn
  A -> UI : "Kích hoạt lại" (sau khi gỡ xung đột gói / mở khoá nhà hàng)
  UI -> SEC ++ : POST …/subscription-purchases/{purchaseId}/resume-activation
  ref over SEC : SD00-A (ADMIN + SUBSCRIPTION_PAYMENT_REVIEW)
  SEC -> C --++ : resumeActivation(purchaseId)
  C -> S ++ : resumeActivation(purchaseId)
  group Giao dịch CSDL
    S -> PUR : findForUpdate – có paidAt, đang REVIEW_REQUIRED?
    break Không thể kích hoạt lại (4b)
      S --> C : 409 PURCHASE_NOT_RESUMABLE
    end
    S -> PUR : status = PAID, activationNextAt = now → UPDATE
    S -> AUD : record(SUBSCRIPTION_PURCHASE_ACTIVATION_RESUMED)
  end
  S -> ACT ++ : activateNow(purchaseId)
  ref over ACT : SD16a
  ACT --> S --
  S --> C --
  C --> UI -- : 200 OK
end
UI --> A -- : 
@enduml
```

---

## SD63 – Xem nhật ký hệ thống (UC63)

```plantuml
@startuml SD63_NhatKy
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD63 – Xem nhật ký hệ thống (UC63)

box "Frontend" #F7F7F7
  actor "Quản trị viên\nhệ thống" as A
  boundary "Trang Nhật ký" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain\n+ AdminSecurity" as SEC
  control "AdminAuditController" as C
  control "AuditQueryService" as Q
  control "AuditLogQueryRepositoryImpl" as REPO
  control "AuditLogResponseMapper" as MAP
  collections "AuditLog[]" as LOG
end box
database "PostgreSQL" as DB

A -> UI ++ : Mở "Nhật ký hệ thống"
A -> UI : Lọc: phạm vi (hệ thống / nhà hàng), nhà hàng, người thực hiện,\nloại hành động, loại đối tượng, khoảng thời gian
UI -> SEC ++ : GET /api/v1/admin/audit-logs?scope&restaurantId&actorUserId\n&actionCode&entityType&from&to&page
ref over SEC : SD00-A (ADMIN + AUDIT_VIEW)
SEC -> C --++ : search(criteria)
C -> C : @Valid AuditLogCriteria
break Bộ lọc sai / khoảng thời gian đảo ngược (2a)
  C --> UI : 400 VALIDATION_ERROR
end
C -> Q ++ : search(AuditLogCriteria, AuditScope)
Q -> REPO ++ : search(criteria, pageable)
REPO -> LOG ++ : truy vấn động theo các điều kiện có mặt
LOG -> DB : SELECT … FROM audit_logs WHERE … ORDER BY created_at DESC, id DESC
DB --> LOG
LOG --> REPO --
REPO --> Q -- : Page<AuditLogQueryRow>
Q -> MAP : toResponse(rows) – dữ liệu trước / sau đã được che khi ghi
Q --> C -- : AuditLogPageResponse
C --> UI -- : 200 OK
UI --> A : Danh sách nhật ký (mới nhất trước)
A -> UI : Mở một bản ghi
UI --> A -- : Chi tiết: ai, làm gì, đối tượng nào, lúc nào, IP, dữ liệu trước / sau
note over LOG : Nhật ký chỉ-thêm: trigger CSDL chặn UPDATE / DELETE (BR63-1)
@enduml
```
