# Sequence diagram – Nhóm 3: Gói dịch vụ & mua gói (SD11–SD16)

Quy ước lifeline và các đoạn `ref` SD00-A…E: xem [00-quy-uoc.md](00-quy-uoc.md).

---

## SD11 – Xem bảng giá gói dịch vụ (UC11)

```plantuml
@startuml SD11_BangGia
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD11 – Xem bảng giá gói dịch vụ (UC11)

box "Frontend" #F7F7F7
  actor "Khách vãng lai /\nChủ nhà hàng" as U
  boundary "Trang Bảng giá" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "PackageController" as C
  control "PackageQueryService" as Q
  control "PackageFeatureCatalog" as CAT
  entity "PackagePlan" as PKG
  collections "PackageFeature[] /\nFeature[]" as PF
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở trang "Bảng giá"
UI -> C ++ : GET /api/v1/packages (API công khai, không cần token)
C -> Q ++ : findActivePackages()
Q -> PKG ++ : findAllByActiveTrue()
PKG -> DB ++ : SELECT … FROM packages WHERE is_active ORDER BY price_amount
DB --> PKG --
PKG --> Q -- : List<PackagePlan>
Q -> CAT ++ : featuresOf(packageIds)
CAT -> PF ++ : tính năng đang hoạt động của từng gói
PF -> DB ++ : SELECT package_features JOIN features WHERE features.is_active
DB --> PF --
PF --> CAT --
CAT --> Q -- : Map<packageId, features + limits>
Q --> C -- : List<PackageResponse{code, name, price, currency,\nbillingCycleMonths, maxStaff, features}>
C --> UI -- : 200 OK
UI --> U : Bảng so sánh BASIC / PRO / PREMIUM
U -> UI : Chọn một gói để xem chi tiết
UI -> C ++ : GET /api/v1/packages/{packageCode}
C -> Q ++ : findActivePackage(code)
Q -> PKG ++ : findByCodeAndActiveTrue(code)
PKG -> DB : SELECT
PKG --> Q --
break Không tồn tại / ngừng bán (3a)
  Q --> C : 404 PACKAGE_NOT_FOUND
  C --> UI : 404
  UI --> U : "Gói không còn được bán"
end
Q --> C -- : PackageResponse
C --> UI -- : 200 OK
UI --> U -- : Chi tiết gói + nút "Mua gói"
@enduml
```

---

## SD12 – Xem gói đang dùng, lịch sử & trạng thái onboarding (UC12)

```plantuml
@startuml SD12_GoiDangDung
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD12 – Xem gói đang dùng, lịch sử & onboarding (UC12)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Trang\nGói dịch vụ của tôi" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "SubscriptionController" as C
  control "SubscriptionQueryService" as Q
  control "SubscriptionOnboardingController" as OC
  control "PurchaseQueryService" as PQ
  entity "RestaurantSubscription" as SUB
  entity "SubscriptionPurchase" as PUR
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Gói dịch vụ của tôi"
UI -> SEC ++ : GET /api/v1/subscriptions/current
ref over SEC : SD00-A (SUBSCRIPTION_VIEW)
SEC -> C --++ : current(currentUser)
C -> Q ++ : getCurrent(restaurantId)
Q -> SUB ++ : findEffective(restaurantId, now)
SUB -> DB ++ : SELECT … WHERE status = 'ACTIVE' AND start_at <= now < end_at
DB --> SUB --
SUB --> Q --
alt Có gói hiệu lực
  Q --> C : SubscriptionResponse{package, status, startAt,\nendAt, featureSnapshot}
  C --> UI : 200 OK
  UI --> U : Gói, ngày bắt đầu / hết hạn, tính năng đã chốt
else Chưa có gói (2a)
  Q --> C -- : 403 SUBSCRIPTION_NOT_ACTIVE
  C --> UI -- : 403
  UI --> U : Hiển thị nút "Mua gói"
end
U -> UI : Chọn tab "Lịch sử"
UI -> SEC ++ : GET /api/v1/subscriptions/history?page&size
SEC -> C --++ : history(page)
C -> Q ++ : getHistory(restaurantId, page)
Q -> SUB ++ : findByRestaurantId(…, ORDER BY start_at DESC)
SUB -> DB : SELECT
SUB --> Q --
Q --> C -- : Page<SubscriptionResponse>
C --> UI -- : 200 OK
UI --> U : Danh sách các gói đã dùng
== Trạng thái onboarding (extend) ==
UI -> SEC ++ : GET /api/v1/subscriptions/onboarding
ref over SEC : SD00-A (vai trò OWNER + SUBSCRIPTION_PURCHASE_VIEW)
SEC -> OC --++ : onboarding()
OC -> PQ ++ : onboarding(restaurantId)
PQ -> SUB ++ : subscription hiệu lực / PENDING
SUB --> PQ --
PQ -> PUR ++ : findOpen(restaurantId)
PUR -> DB : SELECT … WHERE status IN\n('PENDING_PAYMENT','PAID','REVIEW_REQUIRED')
PUR --> PQ --
PQ -> PQ : chọn hành động gợi ý
PQ --> OC -- : OPEN_APP | PURCHASE_REQUIRED |\nWAIT_ACTIVATION | VIEW_PURCHASE | CONTACT_SUPPORT
OC --> UI -- : 200 OK
UI --> U -- : Điều hướng theo hành động gợi ý
@enduml
```

---

## SD13 – Mua / gia hạn gói dịch vụ kèm thanh toán QR (UC13)

```plantuml
@startuml SD13_MuaGoi
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 170
hide footbox
autonumber "<b>0."
title SD13 – Mua / gia hạn gói dịch vụ kèm thanh toán QR chuyển khoản (UC13)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Trang Mua gói /\nChi tiết đơn mua" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "OwnerPurchaseController" as C
  control "PurchaseCommandService" as S
  control "PurchaseEligibilityPolicy" as EL
  control "PurchaseQuoteFactory" as QF
  control "PurchasePaymentAttemptController" as AC
  control "PaymentAttemptCommandService" as AS
  control "SepayPaymentInstructionProvider" as PRV
  control "AuditService" as AUD
  entity "Restaurant" as RES
  entity "RestaurantSubscription" as SUB
  entity "PackagePlan" as PKG
  entity "SubscriptionPurchase" as PUR
  entity "SubscriptionPaymentAttempt" as ATT
end box
database "PostgreSQL" as DB
box "Hệ thống ngoài" #FFF8E7
  participant "App ngân hàng\ncủa chủ nhà hàng" as BANK <<external>>
  participant "SePay" as SEPAY <<external>>
end box

U -> UI ++ : Chọn gói → "Mua gói"
UI -> SEC ++ : POST /api/v1/subscription-purchases {packageCode}\nIdempotency-Key
ref over SEC : SD00-A (vai trò OWNER + SUBSCRIPTION_PURCHASE_CREATE)
break Không phải Chủ nhà hàng (3e)
  SEC --> UI : 403 PURCHASE_PERMISSION_REQUIRED
end
SEC -> C --++ : create(request, key)
C -> S ++ : create(packageCode, key, actor, ip)
break Hệ thống tạm ngừng nhận đơn (3d)
  S --> C : 503 PURCHASE_UNAVAILABLE
end
ref over S, PUR, DB : SD00-C – gửi lại cùng key → trả lại đơn cũ (E7)
group Giao dịch CSDL (REPEATABLE READ, thử lại tối đa 3 lần)
  S -> RES ++ : findByIdForUpdate(restaurantId)
  RES -> DB : SELECT … FOR UPDATE
  RES --> S --
  S -> SUB ++ : findActiveForUpdate(restaurantId)\n+ SubscriptionExpirationService.expireIfDue()
  SUB -> DB : SELECT … FOR UPDATE
  SUB --> S --
  S -> PUR ++ : findOpenForUpdate(restaurantId)
  PUR -> DB : SELECT … WHERE status IN (PENDING_PAYMENT, PAID, REVIEW_REQUIRED)
  PUR --> S --
  S -> EL ++ : assertEligible(subscriptions, openPurchase)
  EL --> S --
  break Đang có gói ACTIVE chưa hết hạn / gói PENDING do admin gán (3a)
    S --> C : 409 SUBSCRIPTION_ALREADY_ACTIVE
    C --> UI : 409
    UI --> U : "Bạn đang có gói còn hạn"
  end
  break Đã có đơn mua đang mở (3b)
    S --> C : 409 OPEN_PURCHASE_EXISTS {purchase hiện tại}
    C --> UI : 409
    UI -> UI : mở đơn hiện tại, tiếp tục từ bước "Thanh toán"
  end
  S -> PKG ++ : findByCodeForUpdate(packageCode)
  PKG -> DB : SELECT … FOR UPDATE (+ tính năng đang hoạt động)
  PKG --> S --
  S -> QF ++ : capture(package, features, now)
  QF -> QF : quote{packageCode, price, VND, billingCycleMonths,\nfeatures, maxStaff, quotedAt, expiresAt = now + 15 phút}
  break Gói ngừng bán / giá 0 / không phải VND (3c)
    QF --> C : 422 PACKAGE_NOT_PURCHASABLE / PACKAGE_INACTIVE
  end
  QF --> S -- : PurchaseQuote (bất biến)
  S -> PUR ++ : saveAndFlush(SubscriptionPurchase{status = PENDING_PAYMENT,\nquote, amount, expiresAt, idempotencyKey})
  PUR -> DB : INSERT INTO subscription_purchases\n(UNIQUE một đơn mở / nhà hàng)
  PUR --> S --
  S -> AUD : record(SUBSCRIPTION_PURCHASE_CREATED)
end
S --> C -- : PurchaseResponse{purchaseId, quote, expiresAt}
C --> UI -- : 201 Created
UI --> U : Chi tiết đơn mua + đồng hồ đếm ngược 15 phút
newpage SD13 (tiếp) – Tạo lượt thanh toán QR & chờ tiền về
U -> UI : Nhấn "Thanh toán"
UI -> SEC ++ : POST /api/v1/subscription-purchases/{purchaseId}/payment-attempts\nIdempotency-Key
SEC -> AC --++ : create(purchaseId, key)
AC -> AS ++ : create(purchaseId, key, actor)
group Giao dịch CSDL
  AS -> RES : findByIdForUpdate(restaurantId)
  AS -> PUR ++ : findForUpdate(purchaseId) + PurchaseExpirationService.expireIfDue()
  PUR --> AS --
  break Đơn đã hết hạn (6b)
    AS --> AC : 409 PURCHASE_PERIOD_EXPIRED
    AC --> UI : 409
    UI --> U : "Đơn đã hết hạn, hãy tạo đơn mới"
  end
  break Đơn đã thanh toán / không thể thanh toán (6c)
    AS --> AC : 409 PURCHASE_ALREADY_PAID / PURCHASE_NOT_PAYABLE
  end
  AS -> ATT ++ : lockPending(purchaseId)
  ATT -> DB : SELECT … WHERE status = 'PENDING' FOR UPDATE
  ATT --> AS --
  alt Đã có lượt thanh toán đang chờ (6a)
    AS --> AC : lượt hiện tại (PAYMENT_ATTEMPT_PENDING) – không sinh mã mới
  else Chưa có
    AS -> PRV ++ : isReady() / prepare(amount, referenceCode)
    break Thiếu cấu hình tài khoản nhận của nền tảng (7a)
      PRV --> AC : 503 PAYMENT_PROVIDER_UNAVAILABLE
    end
    AS -> AS : PaymentReferenceGenerator.next() → mã tham chiếu duy nhất
    PRV -> PRV : dựng VietQR {bankBin, accountNumber, amount,\ncontent = referenceCode} + URL ảnh qr.sepay.vn
    PRV --> AS -- : PaymentInstructions
    AS -> ATT ++ : saveAndFlush(SubscriptionPaymentAttempt{status = PENDING,\nreferenceCode, amount, expiresAt = purchase.expiresAt})
    ATT -> DB : INSERT INTO subscription_payment_attempts\n(UNIQUE một lượt PENDING / đơn)
    ATT --> AS --
    AS -> AUD : record(SUBSCRIPTION_PAYMENT_ATTEMPT_CREATED)
  end
end
AS --> AC -- : PaymentAttemptResponse{qrImageUrl, bank, accountNumber,\namount, transferContent, expiresAt}
AC --> UI -- : 201 Created
UI --> U : Hiển thị QR + thông tin chuyển khoản + thời gian còn lại
opt Đổi ý trước khi chuyển tiền (9b)
  U -> UI : "Huỷ đơn" → SD14
end
U -> BANK ++ : Quét QR, xác nhận chuyển khoản
BANK ->> SEPAY -- : Giao dịch tiền vào tài khoản nền tảng
loop Mỗi vài giây cho đến khi đơn kết thúc
  UI -> SEC ++ : GET /api/v1/subscription-purchases/{purchaseId}/payment-attempts/current
  SEC --> UI -- : trạng thái lượt thanh toán + đơn mua
end
ref over SEPAY, PUR, SUB : SD15 – Đối soát giao dịch → đơn PAID\nSD16a – Kích hoạt gói → đơn ACTIVATED
alt Đơn ACTIVATED (bước 11)
  UI --> U : "Kích hoạt gói thành công" → vào ứng dụng
else Quá 15 phút chưa nhận tiền (9a)
  UI --> U : "Đơn đã hết hạn" (SD16b)
else Giao dịch sai số tiền / nội dung (11a)
  UI --> U -- : "Thanh toán cần kiểm tra, vui lòng liên hệ hỗ trợ" (SD62)
end
@enduml
```

---

## SD14 – Huỷ đơn mua gói (UC14)

```plantuml
@startuml SD14_HuyDonMuaGoi
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD14 – Huỷ đơn mua gói (UC14)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Chi tiết đơn mua" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "OwnerPurchaseController" as C
  control "PurchaseCommandService" as S
  control "AuditService" as AUD
  entity "Restaurant" as RES
  entity "SubscriptionPurchase" as PUR
  entity "SubscriptionPaymentAttempt" as ATT
end box
database "PostgreSQL" as DB

U -> UI ++ : "Huỷ đơn", nhập lý do (tuỳ chọn), xác nhận
UI -> SEC ++ : POST /api/v1/subscription-purchases/{purchaseId}/cancel\n{reason, expectedVersion}
ref over SEC : SD00-A (vai trò OWNER + SUBSCRIPTION_PURCHASE_CANCEL)
SEC -> C --++ : cancel(purchaseId, request)
C -> S ++ : cancel(purchaseId, request, actor)
group Giao dịch CSDL
  S -> RES : findByIdForUpdate(restaurantId)
  S -> PUR ++ : findForUpdate(purchaseId, restaurantId)
  PUR -> DB ++ : SELECT … FOR UPDATE
  DB --> PUR --
  PUR --> S --
  break Không thuộc nhà hàng (E8)
    S --> C : 404 PURCHASE_NOT_FOUND
  end
  alt Đơn đã CANCELLED (2b)
    S --> C : đơn hiện tại (idempotent, không ghi gì)
  else Đã nhận tiền / đang kích hoạt (2a)
    S --> C : 409 PURCHASE_CANNOT_CANCEL / PURCHASE_ALREADY_PAID
    C --> UI : 409
    UI --> U : "Đơn đã được thanh toán, không thể huỷ"
  else PENDING_PAYMENT
    S -> ATT ++ : lockPending(purchaseId) → endPending(CANCELLED)
    ATT -> DB : UPDATE subscription_payment_attempts SET status = 'CANCELLED'
    ATT --> S --
    S -> PUR ++ : status = CANCELLED, cancelledAt, cancelReason → saveAndFlush
    PUR -> DB : UPDATE subscription_purchases
    PUR --> S --
    S -> AUD : record(SUBSCRIPTION_PURCHASE_CANCELLED)
  end
end
S --> C -- : PurchaseResponse
C --> UI -- : 200 OK
UI --> U -- : "Đã huỷ đơn" – có thể tạo đơn mới
note over PUR : Nếu tiền về sau khi đã huỷ (3a):\nSD15 đưa giao dịch vào REVIEW_REQUIRED\n(PURCHASE_CANCELLED), không tự kích hoạt
@enduml
```

---

## SD15 – Đối soát giao dịch chuyển khoản tự động (UC15)

```plantuml
@startuml SD15_DoiSoatSePay
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD15 – Đối soát giao dịch chuyển khoản tự động (UC15)

participant "SePay" as SEPAY <<external>>
box "Backend XayPOS" #FFFFFF
  control "SepayWebhookAuthenticationFilter" as F
  control "SepayWebhookVerifier" as VER
  control "SepayWebhookController" as WC
  control "PaymentInboxService" as INBOX
  control "PaymentReferenceExtractor" as REF
  control "PaymentEventWorkerJob\n<<Scheduled>>" as JOB
  control "PaymentEventProcessor" as PROC
  control "PaymentEventClaimService" as CLAIM
  control "SubscriptionPaymentSettlementService" as SET
  control "SettlementPolicy" as POL
  control "PurchaseActivationService" as ACT
  control "AuditService" as AUD
  entity "SubscriptionPaymentEvent" as EVT
  entity "SubscriptionPaymentAttempt" as ATT
  entity "SubscriptionPurchase" as PUR
end box
database "PostgreSQL" as DB

== Giai đoạn 1: nhận webhook (đồng bộ, trả lời ngay) ==
SEPAY -> F ++ : POST /api/v1/webhooks/subscriptions/sepay\nX-SePay-Timestamp, X-SePay-Signature, raw body
F -> VER ++ : verify(timestamp, signature, rawBody)
VER -> VER : lệch giờ ≤ cho phép;\nso sánh hằng thời gian "sha256=" + HMAC-SHA256(secret, ts + "." + body)
VER --> F -- : VALID / INVALID
break Sai chữ ký / timestamp (2a)
  F --> SEPAY : 401 (không lưu dữ liệu)
end
F -> WC --++ : receive(payload) (authority WEBHOOK)
WC -> INBOX ++ : receive(SepayWebhookPayloadMapper.map(payload))
group Giao dịch CSDL
  INBOX -> EVT ++ : findByProvider…WebhookId / …TransactionId
  EVT -> DB : SELECT
  EVT --> INBOX --
  alt Đã nhận trước đó (2b)
    INBOX -> EVT : deliveryCount += 1, lastReceivedAt = now
  else Giao dịch mới
    INBOX -> REF ++ : extract(content)
    REF --> INBOX -- : referenceCode | không tìm thấy
    INBOX -> EVT ++ : saveAndFlush(SubscriptionPaymentEvent{state = RECEIVED,\namount, direction, content, reference, accountKey})
    EVT -> DB : INSERT INTO subscription_payment_events
    EVT --> INBOX --
    INBOX -> AUD : record(SUBSCRIPTION_PAYMENT_EVENT_RECEIVED)
  end
end
INBOX --> WC --
WC --> SEPAY -- : 200 {success: true}

== Giai đoạn 2: worker xử lý (bất đồng bộ, định kỳ) ==
JOB -> PROC ++ : processBatch()
PROC -> CLAIM ++ : claim(batch)
CLAIM -> EVT : SELECT … WHERE state IN (RECEIVED, RETRY_PENDING)\nAND next_attempt_at <= now FOR UPDATE SKIP LOCKED
CLAIM -> DB : UPDATE state = PROCESSING, lease_until, processing_token
CLAIM --> PROC -- : danh sách eventId
loop Mỗi giao dịch đã nhận
  PROC -> SET ++ : settle(eventId, token)
  group Giao dịch CSDL
    SET -> EVT ++ : findForUpdate(eventId)
    EVT --> SET --
    SET -> ATT ++ : findByReferenceCode(reference)
    ATT --> SET --
    SET -> DB : khoá restaurant → purchase → attempts (đúng thứ tự)
    SET -> PUR ++ : findForUpdate(purchaseId) + expireIfDue()
    PUR --> SET --
    SET -> POL ++ : decide(event, purchase, attempt, subscriptions, now)
    POL -> POL : tiền vào? đúng tài khoản nhận? đúng số tiền?\nđơn PENDING_PAYMENT? trong thời hạn (± lệch giờ)?
    POL --> SET -- : Decision
    alt Khớp (PAID)
      SET -> ATT : status = SUCCESS → endPending
      SET -> PUR : status = PAID, paidAt, paidEventId
      SET -> EVT : state = PROCESSED, purchaseId, attemptId
      SET -> AUD : record(SUBSCRIPTION_PURCHASE_PAID)
    else Không khớp (6a)
      SET -> EVT : state = REVIEW_REQUIRED, reviewReason = AMOUNT_MISMATCH |\nREFERENCE_UNMATCHED | PURCHASE_CANCELLED | PAYMENT_OUTSIDE_WINDOW | …
      opt Lý do gắn với đơn (decision.reviewPurchase)
        SET -> PUR : status = REVIEW_REQUIRED, reviewReason
      end
      SET -> AUD : record(SUBSCRIPTION_PAYMENT_REVIEW_REQUIRED)
    end
  end
  SET --> PROC -- : Result{outcome, purchaseId}
  alt Lỗi tạm thời (7a)
    PROC -> EVT : state = RETRY_PENDING, retryCount += 1,\nnextAttemptAt = now + backoff
  else Kết quả PAID
    PROC -> ACT ++ : activateNow(purchaseId)
    ref over ACT : SD16a – Kích hoạt gói
    ACT --> PROC --
  end
end
PROC --> JOB --
@enduml
```

---

## SD16a – Tự động kích hoạt gói đã thanh toán (UC16, luồng a)

```plantuml
@startuml SD16a_KichHoatGoi
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD16a – Tự động kích hoạt gói đã thanh toán (UC16)

box "Backend XayPOS" #FFFFFF
  control "PurchaseActivationJob\n<<Scheduled>>" as JOB
  control "PaymentEventProcessor" as PROC
  control "PurchaseActivationService" as ACT
  control "PurchasedSubscriptionActivationService" as PSA
  control "AuditService" as AUD
  entity "SubscriptionPurchase" as PUR
  entity "Restaurant" as RES
  entity "RestaurantSubscription" as SUB
end box
database "PostgreSQL" as DB

alt Kích hoạt ngay sau đối soát
  PROC -> ACT ++ : activateNow(purchaseId)
else Job quét lại các đơn PAID chưa kích hoạt
  JOB -> ACT : activateDueBatch()
  ACT -> PUR : SELECT … WHERE status = 'PAID' AND activation_next_at <= now\nFOR UPDATE SKIP LOCKED (lease activation_token)
end
group Giao dịch CSDL
  ACT -> RES ++ : findByIdForUpdate(restaurantId)
  RES -> DB : SELECT … FOR UPDATE
  RES --> ACT --
  ACT -> PUR ++ : findForUpdate(purchaseId)
  PUR --> ACT --
  ACT -> PSA ++ : activate(purchase.quote, now)
  PSA -> SUB ++ : findActiveForUpdate(restaurantId)
  SUB -> DB : SELECT … FOR UPDATE
  SUB --> PSA --
  break Đã có gói hiệu lực chồng lấn / nhà hàng bị khoá (a2b)
    PSA --> ACT : SUBSCRIPTION_CONFLICT / RESTAURANT_UNAVAILABLE
    ACT -> PUR : status = REVIEW_REQUIRED, reviewReason
    ACT -> AUD : record(SUBSCRIPTION_PURCHASE_REVIEW_REQUIRED)
    note right : Quản trị viên xử lý ở SD62
  end
  PSA -> PSA : startAt = now;\nendAt = startAt (Asia/Ho_Chi_Minh) + billingCycleMonths;\nfeatureSnapshot{schemaVersion 2} ← quote.features, maxStaff
  PSA -> SUB ++ : save(RestaurantSubscription{status = ACTIVE,\nstartAt, endAt, priceAmount, featureSnapshot})
  SUB -> DB : INSERT INTO restaurant_subscriptions\n(UNIQUE một ACTIVE / nhà hàng)
  SUB --> PSA --
  PSA --> ACT -- : subscriptionId
  ACT -> PUR : status = ACTIVATED, activatedAt, subscriptionId
  ACT -> AUD : record(SUBSCRIPTION_PURCHASE_ACTIVATED)
end
alt Lỗi tạm thời (a2a)
  ACT -> PUR : giữ PAID, activationRetryCount += 1,\nactivationNextAt = now + backoff
end
ACT --> PROC -- : hoàn tất
note over SUB : Lần gọi API tiếp theo của nhà hàng thấy gói hiệu lực (SD00-B)
@enduml
```

---

## SD16b – Hết hạn đơn mua gói & hết hạn subscription (UC16, luồng b, c)

```plantuml
@startuml SD16b_HetHan
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD16b – Hết hạn đơn mua gói & hết hạn subscription (UC16)

box "Backend XayPOS" #FFFFFF
  control "PurchaseExpirationJob\n<<Scheduled>>" as PJOB
  control "PurchaseExpirationService" as PEX
  control "SubscriptionExpirationJob\n<<Scheduled>>" as SJOB
  control "SubscriptionExpirationService" as SEX
  control "AuditService" as AUD
  collections "SubscriptionPurchase[]" as PUR
  collections "SubscriptionPaymentAttempt[]" as ATT
  collections "RestaurantSubscription[]" as SUB
end box
database "PostgreSQL" as DB
box "Frontend" #F7F7F7
  boundary "Giao diện\nnhà hàng" as UI
end box

== (b) Đơn mua quá 15 phút chưa thanh toán ==
PJOB -> PEX ++ : expireDueBatch()
PEX -> PUR ++ : SELECT … WHERE status = 'PENDING_PAYMENT'\nAND expires_at <= now FOR UPDATE SKIP LOCKED
PUR --> PEX --
loop Mỗi đơn quá hạn
  group Giao dịch CSDL
    PEX -> PEX : expireIfDue(purchase, now)
    PEX -> ATT : status = EXPIRED (lượt PENDING của đơn)
    PEX -> PUR : status = EXPIRED
    PEX -> AUD : record(SUBSCRIPTION_PURCHASE_EXPIRED)
  end
end
PEX --> PJOB --
== (c) Subscription đến ngày hết hạn ==
SJOB -> SEX ++ : expireDueBatch()
SEX -> SUB ++ : SELECT … WHERE status = 'ACTIVE'\nAND end_at <= now FOR UPDATE SKIP LOCKED
SUB --> SEX --
loop Mỗi subscription đến hạn
  group Giao dịch CSDL
    SEX -> SUB : status = EXPIRED
    SUB -> DB : UPDATE restaurant_subscriptions
    SEX -> AUD : record(SUBSCRIPTION_EXPIRED)
  end
end
SEX --> SJOB --
UI -> UI : request nghiệp vụ tiếp theo
note right of UI : SD00-B trả 403 SUBSCRIPTION_NOT_ACTIVE\ncho tới khi mua gói mới (SD13)
@enduml
```
