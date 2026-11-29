# Sequence diagram – Nhóm 8: Thanh toán đơn hàng (SD39–SD41)

Quy ước lifeline và các đoạn `ref` SD00-A…E: xem [00-quy-uoc.md](00-quy-uoc.md).

---

## SD39 – Thanh toán đơn hàng (UC39)

```plantuml
@startuml SD39_ThanhToan
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD39 – Thanh toán đơn hàng: tiền mặt / chuyển khoản (UC39)

box "Frontend" #F7F7F7
  actor "Thu ngân / Quản lý /\nChủ nhà hàng" as U
  boundary "Màn hình\nThanh toán" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "PaymentController" as C
  control "PaymentCommandService" as S
  control "PaymentAccessService" as ACC
  control "PaymentIdempotencyService" as IDP
  control "ManualPaymentPolicy" as POL
  control "PaymentSettlementService" as SET
  control "OrderPaymentCommandAdapter\n(module Order)" as OPA
  control "OrderPaymentPolicy" as OPP
  control "PaymentCodeGenerator" as GEN
  control "QrLifecycleService" as QRL
  control "PaymentAudit" as AUD
  entity "Order" as ORD
  entity "Payment" as PAY
  collections "QrOrderRequest[]" as REQ
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở đơn cần thanh toán (include SD31)
UI --> U : Chi tiết món, tổng tiền, version
U -> UI : "Thanh toán" → chọn phương thức
alt Tiền mặt
  U -> UI : Nhập tiền khách đưa
  UI -> UI : tính tiền thừa (phía client)
else Chuyển khoản
  ref over UI : SD40 – hiển thị VietQR cho khách quét
  U -> UI : Kiểm tra tài khoản đã nhận tiền, nhập mã giao dịch
end
U -> UI : "Xác nhận đã thu tiền"
UI -> SEC ++ : POST /api/v1/orders/{orderId}/payments\n{expectedOrderVersion, paymentMethod = CASH | TRANSFER, amount, referenceNo}\nIdempotency-Key
ref over SEC : SD00-A (PAYMENT_CREATE + PAYMENT_CONFIRM)
SEC -> C --++ : create(orderId, request, key)
C -> S ++ : recordManual(orderId, request, key, ip)
S -> ACC ++ : lock(actor)
ref over ACC : SD00-B (PAYMENT_MANAGEMENT)
ACC --> S --
S -> POL ++ : normalize(request)
POL --> S --
break Phương thức không hỗ trợ (4d)
  S --> C : 400 UNSUPPORTED_PAYMENT_METHOD
end
break Chuyển khoản thiếu mã tham chiếu (4d)
  S --> C : 400 TRANSFER_REFERENCE_REQUIRED
end
break Số tiền ≤ 0 / sai định dạng
  S --> C : 400 INVALID_PAYMENT_AMOUNT
end
S -> IDP ++ : key(key), fingerprint(actor, orderId, payload)
IDP --> S --
S -> PAY ++ : findByRestaurantIdAndIdempotencyKey(key)
PAY -> DB : SELECT … FROM payments
PAY --> S --
alt Đã ghi nhận với cùng nội dung (E7)
  S --> C : PaymentResponse cũ
  C --> UI : 200 OK, Idempotency-Replayed: true (không thu hai lần)
else Cùng key, khác nội dung (E7)
  S --> C : 409 PAYMENT_IDEMPOTENCY_KEY_REUSED
else Lần đầu
  group Giao dịch CSDL
    S -> SET ++ : recordManual(PaymentInstruction)
    SET -> OPA ++ : settleFull(orderId, amount, expectedOrderVersion)
    OPA -> ORD ++ : findByIdAndRestaurantId FOR UPDATE
    ORD -> DB : SELECT … FOR UPDATE
    ORD --> OPA --
    OPA -> OPP ++ : requireFullSettlement(order, amount, expectedVersion)
    OPP --> OPA --
    break Đơn nháp / đã huỷ / đã hoàn tất (4b)
      OPA --> C : 409 ORDER_NOT_PAYABLE
    end
    break Đơn đã thanh toán (4c)
      OPA --> C : 409 ORDER_ALREADY_PAID
    end
    break Đơn vừa bị gọi thêm (lệch version) (4e)
      OPA --> C : 409 CONCURRENT_ORDER_UPDATE
      C --> UI : 409
      UI --> U : "Đơn vừa thay đổi, tải lại để thu đúng số tiền"
    end
    break amount ≠ order.totalAmount (4a)
      OPA --> C : 409 PAYMENT_AMOUNT_MISMATCH
    end
    OPA -> ORD : paidAmount = totalAmount, paymentStatus = PAID\n→ saveAndFlush (version + 1)
    ORD -> DB : UPDATE orders
    OPA --> SET -- : OrderPaymentView{tableSessionId, currency}
    SET -> GEN : next() → paymentCode
    SET -> PAY ++ : saveAndFlush(Payment{status = SUCCESS, method, amount,\ncurrency, referenceNo, paidAt, idempotencyKey})
    PAY -> DB : INSERT INTO payments
    PAY --> SET --
    opt Đơn tại bàn
      SET -> QRL ++ : checkoutStarted(tableSessionId)
      QRL -> REQ : huỷ yêu cầu QR PENDING của phiên\n(lý do CHECKOUT_STARTED)
      REQ -> DB : UPDATE qr_order_requests
      QRL --> SET --
    end
    SET -> AUD : recorded(PAYMENT_RECORDED)
    SET --> S -- : Payment
  end
  S --> C -- : PaymentResponse
  C --> UI -- : 201 Created, Idempotency-Replayed: false
end
UI --> U -- : "Đã thu tiền" → in hoá đơn (nếu gói có) → gợi ý "Hoàn tất đơn" (SD35)
note over PAY : Khoản thu được tính vào doanh thu (SD51, SD52)\nvà sổ thu chi (SD54). Trạng thái đơn và phiên bàn không đổi.
@enduml
```

---

## SD40 – Hiển thị QR chuyển khoản VietQR cho đơn (UC40)

```plantuml
@startuml SD40_VietQR
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD40 – Hiển thị QR chuyển khoản VietQR cho đơn (UC40)

box "Frontend" #F7F7F7
  actor "Thu ngân" as U
  boundary "Màn hình\nThanh toán" as UI
  actor "Khách hàng" as K
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "OrderTransferQrController" as C
  control "OrderTransferQrQueryService" as Q
  control "PayableOrderQueryAdapter\n(module Order)" as ORDQ
  control "RestaurantReceivingAccountAdapter" as ACC
  control "TransferQrPolicy" as POL
  control "VietQrPayloadBuilder" as VQ
  control "QrCodeRenderer" as QR
  entity "Order" as ORD
  entity "Restaurant\n(TransferAccount)" as RES
end box
database "PostgreSQL" as DB
participant "App ngân hàng\ncủa khách" as BANK <<external>>

U -> UI ++ : Chọn phương thức "Chuyển khoản" (trong SD39)
UI -> SEC ++ : GET /api/v1/orders/{orderId}/transfer-qr
ref over SEC : SD00-A (PAYMENT_CREATE)
SEC -> C --++ : get(orderId)
C -> Q ++ : get(orderId)
Q -> Q : access.read(actor) (SD00-B: PAYMENT_MANAGEMENT)
Q -> ORDQ ++ : requirePayable(orderId)
ORDQ -> ORD : SELECT order_code, total_amount, currency, version
ORDQ --> Q -- : PayableOrder
break Đơn không thể thanh toán
  Q --> C : 409 ORDER_NOT_PAYABLE / ORDER_ALREADY_PAID
end
Q -> ACC ++ : find(restaurantId)
ACC -> RES : SELECT transfer_bank_bin, transfer_account_number, transfer_account_name
ACC --> Q -- : tài khoản nhận | rỗng
break Chưa cấu hình tài khoản nhận (2a)
  Q --> C : TRANSFER_ACCOUNT_NOT_CONFIGURED
  C --> UI : lỗi
  UI --> U : "Chưa có tài khoản nhận – thu tiền mặt hoặc nhờ chủ cấu hình (SD06)"
end
break Tiền tệ không phải VND (2b)
  Q --> C : 422 TRANSFER_QR_CURRENCY_UNSUPPORTED
end
Q -> POL : amountInDong(total), transferContent(orderCode)
Q -> VQ ++ : accountTransfer(bankBin, accountNumber, amount, content)
VQ -> VQ : dựng chuỗi EMVCo/NAPAS (ID 38 VietQR,\nsố tiền, nội dung, CRC16)
VQ --> Q -- : payload
Q --> C -- : TransferQrResponse{bank, accountNumber, accountName,\namount, content, payload, orderVersion}
C --> UI -- : 200 OK
UI -> SEC ++ : GET /api/v1/orders/{orderId}/transfer-qr/image?format=png
SEC -> C --++ : image(orderId, format)
C -> Q ++ : image(orderId, format)
Q -> QR ++ : png(payload) / svg(payload)
QR --> Q -- : byte[]
Q --> C --
C --> UI -- : 200 image/png
UI --> K : Hiển thị QR cho khách quét
K -> BANK ++ : Quét QR (số tiền & nội dung điền sẵn), xác nhận chuyển
BANK --> K -- : Chuyển thành công
U -> U : Kiểm tra biến động số dư trên app ngân hàng của quán
UI --> U -- : Quay lại SD39 – nhập mã giao dịch, "Xác nhận đã thu tiền"
@enduml
```

---

## SD41 – Xem lịch sử thanh toán của đơn (UC41)

```plantuml
@startuml SD41_LichSuThanhToan
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD41 – Xem lịch sử thanh toán của đơn (UC41)

box "Frontend" #F7F7F7
  actor "Thu ngân / Quản lý /\nChủ nhà hàng" as U
  boundary "Chi tiết đơn →\ntab Thanh toán" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "PaymentController" as C
  control "PaymentQueryService" as Q
  control "PaymentResponseMapper" as MAP
  entity "Order" as ORD
  collections "Payment[]" as PAY
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở chi tiết đơn → tab "Thanh toán"
UI -> SEC ++ : GET /api/v1/orders/{orderId}/payments?page=0&size=20
ref over SEC : SD00-A (PAYMENT_VIEW)
SEC -> C --++ : list(orderId, page)
C -> Q ++ : list(orderId, page)
ref over Q : SD00-B (PAYMENT_MANAGEMENT)
Q -> ORD ++ : findByIdAndRestaurantId(orderId)
ORD --> Q --
break Đơn không tồn tại / nhà hàng khác (E8)
  Q --> C : 404 ORDER_NOT_FOUND
end
Q -> PAY ++ : findByRestaurantIdAndOrderId(…, page)
PAY -> DB : SELECT … FROM payments ORDER BY created_at DESC
PAY --> Q --
Q -> MAP : toResponse(payments)
Q --> C -- : Page<PaymentResponse>
C --> UI -- : 200 OK
UI --> U : Danh sách: phương thức, số tiền, mã tham chiếu, người thu, thời điểm
U -> UI : Chọn một lần thanh toán
UI -> SEC ++ : GET /api/v1/orders/{orderId}/payments/{paymentId}
SEC -> C --++ : detail(orderId, paymentId)
C -> Q ++ : detail(orderId, paymentId)
Q -> PAY : findByIdAndRestaurantIdAndOrderId
break Không thuộc đơn / nhà hàng (3a)
  Q --> C : 404 PAYMENT_NOT_FOUND
end
Q --> C -- : PaymentResponse
C --> UI -- : 200 OK
UI --> U -- : Chi tiết lần thanh toán
@enduml
```
