# Sequence diagram – Nhóm 11: Báo cáo & sổ thu chi (SD51–SD56)

Quy ước lifeline và các đoạn `ref` SD00-A…E: xem [00-quy-uoc.md](00-quy-uoc.md).

Các truy vấn báo cáo dùng JDBC chỉ-đọc trên các bảng `payments`, `orders`, `order_items`, `order_cost_snapshots`, `cashbook_expenses`; lifeline `collections` biểu diễn tập bản ghi được tổng hợp.

---

## SD51 – Xem báo cáo trong ngày (UC51)

```plantuml
@startuml SD51_BaoCaoNgay
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD51 – Xem báo cáo trong ngày (UC51)

box "Frontend" #F7F7F7
  actor "Thu ngân / Quản lý /\nChủ nhà hàng" as U
  boundary "Báo cáo hôm nay" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "ReportController" as C
  control "ReportAccessService" as ACC
  control "ReportQueryContext" as CTX
  control "ReportRangePolicy" as RANGE
  control "ReportOverviewQueryService" as Q
  entity "Restaurant" as RES
  collections "Payment[] (SUCCESS)" as PAY
  collections "Order[]" as ORD
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Báo cáo hôm nay" (hoặc chọn ngày)
UI -> SEC ++ : GET /api/v1/reports/daily?date=yyyy-MM-dd
ref over SEC : SD00-A (REPORT_DAILY_VIEW)
SEC -> C --++ : daily(date)
C -> ACC ++ : requireDaily(actor)
ref over ACC : SD00-B (DAILY_REVENUE)
ACC --> C --
C -> CTX ++ : of(restaurantId)
CTX -> RES : SELECT timezone, currency_code
CTX --> C -- : ZoneId, currency
C -> RANGE ++ : day(date, zone) → [00:00, 24:00) theo giờ nhà hàng
RANGE --> C --
break Ngày không hợp lệ / ngoài phạm vi (2a)
  C --> UI : 400 INVALID_REPORT_DATE_RANGE
end
C -> Q ++ : daily(context, range)
Q -> PAY ++ : Σ amount theo phương thức (CASH / TRANSFER)\nWHERE status = 'SUCCESS' AND paid_at ∈ range
PAY -> DB : SELECT … FROM payments GROUP BY payment_method
PAY --> Q --
Q -> ORD ++ : số đơn hoàn tất / huỷ trong ngày
ORD -> DB : SELECT count(*) FILTER (…) FROM orders
ORD --> Q --
Q --> C -- : DailyReportResponse{tổng thu, theo phương thức,\nsố đơn hoàn tất, số đơn huỷ}
C --> UI -- : 200 OK
UI --> U -- : Số liệu chốt ca
@enduml
```

---

## SD52 – Xem báo cáo chi tiết (UC52)

```plantuml
@startuml SD52_BaoCaoChiTiet
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD52 – Xem báo cáo chi tiết (UC52)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Trang Báo cáo" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "ReportController" as C
  control "ReportAccessService" as ACC
  control "ReportRangePolicy" as RANGE
  control "ReportBucketPolicy" as BUCKET
  control "ReportOverviewQueryService" as OV
  control "ReportItemQueryService" as IT
  control "ReportOrderQueryService" as OR
  collections "Payment[]" as PAY
  collections "Order[] / OrderItem[]" as ORD
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Báo cáo", chọn khoảng ngày, bộ lọc loại phục vụ / kênh
UI -> SEC ++ : GET /api/v1/reports/summary?from&to&serviceType&channel
ref over SEC : SD00-A (REPORT_DETAIL_VIEW)
SEC -> C --++ : summary(filter)
C -> ACC : requireDetail(actor) (SD00-B: DETAIL_REPORT)
C -> RANGE ++ : resolve(from, to, timezone nhà hàng)
RANGE --> C --
break Khoảng ngày đảo ngược (1a)
  C --> UI : 400 INVALID_REPORT_DATE_RANGE
end
break Khoảng ngày quá dài (1a)
  C --> UI : 400 REPORT_RANGE_TOO_LARGE
end
C -> OV ++ : summary(context, range, filter)
par Tiền thực thu
  OV -> PAY : Σ payments SUCCESS theo paid_at
else Doanh số bán
  OV -> ORD : Σ total_amount đơn COMPLETED theo completed_at,\nsố đơn, giá trị trung bình
end
OV --> C -- : SummaryResponse{collections, sales, orderCount, averageOrderValue}
C --> UI -- : 200 OK
UI --> U : Thẻ tổng quan
U -> UI : Chọn các tab (extend)
alt Doanh thu theo thời gian
  UI -> SEC ++ : GET /api/v1/reports/revenue-series?from&to&granularity=DAY|WEEK|MONTH
  SEC -> C --++ : revenueSeries(...)
  C -> BUCKET ++ : buckets(range, granularity, zone)
  BUCKET --> C --
  C -> OV ++ : revenueSeries(...)
  OV -> PAY : SELECT date_trunc(…, paid_at AT TIME ZONE tz), sum(amount) GROUP BY 1
  OV --> C -- : List<SeriesPoint> (điền 0 cho mốc trống)
  C --> UI -- : 200 OK → biểu đồ đường
else Phương thức thanh toán
  UI -> SEC ++ : GET /api/v1/reports/payment-methods?from&to
  SEC -> C --++ : paymentMethods(...)
  C -> OV ++ : paymentMethods(...)
  OV -> PAY : SELECT payment_method, sum, count GROUP BY payment_method
  OV --> C --
  C --> UI -- : 200 OK → biểu đồ tròn
else Món bán chạy
  UI -> SEC ++ : GET /api/v1/reports/top-items?from&to&sortBy=QUANTITY|REVENUE&limit
  SEC -> C --++ : topItems(...)
  C -> IT ++ : topItems(...)
  IT -> ORD : SELECT item_name, sum(quantity), sum(line_total)\nFROM order_items JOIN orders (COMPLETED) GROUP BY item ORDER BY …
  break Tiêu chí sắp xếp sai
    IT --> C : 400 INVALID_REPORT_SORT
  end
  IT --> C --
  C --> UI -- : 200 OK → bảng xếp hạng
else Danh sách đơn trong kỳ
  UI -> SEC ++ : GET /api/v1/reports/orders?from&to&page
  SEC -> C --++ : orders(...)
  C -> OR ++ : orders(...)
  OR -> ORD : SELECT … phân trang
  OR --> C --
  C --> UI -- : 200 OK
end
UI --> U -- : Biểu đồ / bảng theo tab
@enduml
```

---

## SD53 – Xem báo cáo lãi gộp tham chiếu (UC53)

```plantuml
@startuml SD53_LaiGop
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD53 – Xem báo cáo lãi gộp tham chiếu (UC53)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Báo cáo → Lãi gộp" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "ReferenceMarginReportController" as C
  control "ReferenceMarginReportAccess" as ACC
  control "ReferenceMarginReportQueryService" as Q
  control "ReferenceMarginPolicy" as POL
  control "OrderCostSnapshotQueryService" as CS
  collections "Order[] (COMPLETED)" as ORD
  collections "OrderCostSnapshot[]" as COST
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Lãi gộp", chọn khoảng ngày
UI -> SEC ++ : GET /api/v1/reports/reference-margin/summary?from&to
ref over SEC : SD00-A (ORDER_VIEW + REPORT_DETAIL_VIEW)
SEC -> C --++ : summary(range)
C -> ACC : require(actor) (SD00-B: DETAIL_REPORT + ORDER_MANAGEMENT)
C -> Q ++ : summary(context, range)
Q -> ORD ++ : đơn COMPLETED trong kỳ
ORD -> DB : SELECT id, total_amount FROM orders
ORD --> Q --
Q -> COST ++ : giá vốn tham chiếu đã chụp lúc gửi bếp
COST -> DB : SELECT order_id, cost_status, reference_cost FROM order_cost_snapshots
COST --> Q --
Q -> POL ++ : tổng hợp(sales, cost)
POL -> POL : lãi gộp = doanh số − giá vốn; tỷ suất = lãi gộp / doanh số;\nđếm đơn COMPLETE / INCOMPLETE / UNAVAILABLE
POL --> Q --
break Dữ liệu giá vốn mâu thuẫn (khác tiền tệ, đơn vị)
  Q --> C : 409 REPORT_COST_DATA_CONFLICT
end
Q --> C -- : MarginSummary{sales, referenceCost, grossMargin, marginRate,\nfullyCostedOrders, incompleteOrders}
C --> UI -- : 200 OK
alt Có đơn thiếu giá nguyên liệu (2a)
  UI --> U : Cảnh báo "Số liệu chưa đầy đủ" + gợi ý cập nhật giá vốn (SD18b, SD20b)
end
U -> UI : Xem biểu đồ theo thời gian và danh sách đơn
UI -> SEC ++ : GET …/reference-margin/series?granularity | …/orders?page
SEC -> C --++ : series(...) / orders(...)
C -> Q ++ : series(...) / orders(...)
Q -> ORD : tổng hợp theo mốc / từng đơn kèm lãi gộp
Q --> C --
C --> UI -- : 200 OK
U -> UI : Chọn một món trong đơn
UI -> SEC ++ : GET /api/v1/orders/{orderId}/items/{itemId}/cost-snapshot
SEC -> CS --++ : snapshot giá vốn của món (từng nguyên liệu)
CS -> COST : SELECT order_cost_snapshots, order_ingredient_cost_snapshots
CS --> UI -- : 200 OK
UI --> U -- : Chi tiết giá vốn từng nguyên liệu
@enduml
```

---

## SD54 – Xem sổ thu chi (UC54)

```plantuml
@startuml SD54_SoThuChi
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD54 – Xem sổ thu chi (UC54)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Sổ thu chi" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "CashbookController" as C
  control "CashbookAccessService" as ACC
  control "CashbookRangePolicy /\nCashbookFilterPolicy" as POL
  control "CashbookQueryService" as Q
  collections "Payment[] (thu)" as PAY
  collections "CashbookExpense[] (chi)" as EXP
  collections "StockDocument[] (phiếu nhập)" as SD
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Sổ thu chi", chọn khoảng ngày, loại (thu / chi), danh mục, phương thức
UI -> SEC ++ : GET /api/v1/cashbook/categories
ref over SEC : SD00-A (CASHBOOK_VIEW)
SEC --> UI -- : danh mục: INGREDIENT_PURCHASE, RENT, SALARY,\nUTILITIES, MAINTENANCE, OTHER
UI -> SEC ++ : GET /api/v1/cashbook/entries?fromDate&toDate&direction&category&method&page
SEC -> C --++ : entries(filter)
C -> ACC ++ : read(actor)
ref over ACC : SD00-B (DETAIL_REPORT)
ACC --> C --
C -> POL ++ : validate(range, filter)
POL --> C --
break Khoảng ngày sai / quá dài / bộ lọc sai
  C --> UI : 400 INVALID_CASHBOOK_DATE_RANGE / CASHBOOK_RANGE_TOO_LARGE /\nINVALID_CASHBOOK_FILTER
end
C -> Q ++ : entries(context, filter)
Q -> PAY : thu = payments SUCCESS (theo paid_at)
Q -> EXP : chi = cashbook_expenses POSTED (theo expense_at)
Q -> DB : UNION ALL … ORDER BY occurred_at DESC (phân trang)
Q --> C -- : Page<CashbookEntryResponse>
C --> UI -- : 200 OK (no-store)
UI -> SEC ++ : GET /api/v1/cashbook/summary + /series?granularity
SEC -> C --++ : summary(...) / series(...)
C -> Q ++ : summary / series
Q -> DB : Σ thu, Σ chi, chênh lệch theo kỳ / theo mốc
Q --> C -- : {totalIncome, totalExpense, netCashFlow} / series
C --> UI -- : 200 OK
UI --> U : Danh sách giao dịch, tổng thu – chi, biểu đồ dòng tiền
opt Xem chi tiết một phiếu chi
  UI -> SEC ++ : GET /api/v1/cashbook/expenses/{expenseId}
  SEC --> UI -- : CashbookExpenseResponse / 404 CASHBOOK_EXPENSE_NOT_FOUND
end
opt Đối chiếu phiếu nhập kho (1a)
  UI -> SEC ++ : GET /api/v1/cashbook/stock-receipts?fromDate&toDate
  ref over SEC : SD00-A (CASHBOOK_VIEW + INVENTORY_VIEW)
  SEC -> C --++ : receipts(...)
  C -> ACC : read + INVENTORY_MANAGEMENT
  C -> Q ++ : receipts(...)
  Q -> SD : phiếu RECEIPT CONFIRMED + tổng giá trị
  Q -> EXP : tổng tiền chi đã liên kết từng phiếu
  Q --> C -- : Page<CashbookStockReceiptResponse>
  C --> UI -- : 200 OK
end
UI --> U -- : 
note over Q : Chênh lệch thu chi không phải lợi nhuận hay số dư quỹ (BR54-1)
@enduml
```

---

## SD55 – Ghi khoản chi (UC55)

```plantuml
@startuml SD55_GhiKhoanChi
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD55 – Ghi khoản chi (UC55)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Form Ghi khoản chi" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "CashbookController" as C
  control "CashbookAccessService" as ACC
  control "CashbookExpenseCommandService" as S
  control "CashbookExpenseIdempotency" as IDP
  control "CashbookExpensePolicy" as POL
  control "CashbookStockReceiptAdapter\n(StockReceiptQuery)" as RQ
  control "CashbookExpenseAudit" as AUD
  entity "CashbookCategory" as CAT
  entity "StockDocument (RECEIPT)" as SD
  entity "CashbookExpense" as EXP
end box
database "PostgreSQL" as DB

U -> UI ++ : "Ghi khoản chi" → danh mục, số tiền, phương thức, thời điểm chi,\nngười nhận, số tham chiếu, ghi chú; (tuỳ chọn) chọn phiếu nhập kho
UI -> SEC ++ : POST /api/v1/cashbook/expenses\n{categoryCode, amount, currencyCode?, paymentMethod, expenseAt,\nstockDocumentId?, referenceNo, payeeName, note}\nIdempotency-Key
ref over SEC : SD00-A (CASHBOOK_CREATE; liên kết phiếu nhập thêm INVENTORY_VIEW)
SEC -> C --++ : createExpense(request, key)
C -> ACC ++ : create(actor, request) (SD00-B: DETAIL_REPORT;\nliên kết phiếu nhập thêm INVENTORY_MANAGEMENT)
ACC --> C --
C -> S ++ : create(request, key)
S -> IDP ++ : key(key) + hash(actor, payload chuẩn hoá)
IDP -> EXP : findByRestaurantIdAndIdempotencyKey
alt Đã ghi với cùng nội dung (E7)
  IDP --> C : phiếu cũ (200, Idempotency-Replayed: true; nếu đã huỷ thì trả VOIDED)
else Cùng key khác nội dung (E7)
  IDP --> C : 409 CASHBOOK_IDEMPOTENCY_KEY_REUSED
else Lần đầu
  IDP --> S -- : tiếp tục
end
S -> POL ++ : validate(request, now)
POL --> S --
break Số tiền ≤ 0 / sai định dạng (4a)
  S --> C : 400 INVALID_EXPENSE_AMOUNT
end
break Thời điểm chi ở tương lai (4a)
  S --> C : 400 EXPENSE_DATE_IN_FUTURE
end
group Giao dịch CSDL
  S -> CAT ++ : findByCode(categoryCode)
  CAT --> S --
  break Danh mục không tồn tại / là danh mục thu hệ thống
    S --> C : 404 CASHBOOK_CATEGORY_NOT_FOUND / 400 VALIDATION_ERROR
  end
  opt Có stockDocumentId
    S -> RQ ++ : find(restaurantId, stockDocumentId)
    RQ -> SD : SELECT type, status, currency FROM stock_documents
    RQ --> S --
    break Không cùng nhà hàng / không phải RECEIPT CONFIRMED /\ndanh mục ≠ INGREDIENT_PURCHASE (4b)
      S --> C : 409 INVALID_STOCK_RECEIPT_LINK / 404 STOCK_DOCUMENT_NOT_FOUND
    end
    break Tiền tệ phiếu nhập ≠ tiền tệ phiếu chi (4b)
      S --> C : 409 STOCK_RECEIPT_CURRENCY_MISMATCH
    end
  end
  S -> EXP ++ : saveAndFlush(CashbookExpense{status = POSTED, category, amount,\ncurrency (mặc định của nhà hàng), method, expenseAt, stockDocumentId,\nidempotencyKey, requestHash, createdBy})
  EXP -> DB : INSERT INTO cashbook_expenses
  EXP --> S --
  S -> AUD : record(CASHBOOK_EXPENSE_RECORDED)
end
S --> C -- : CashbookExpenseResponse
C --> UI -- : 201 Created, Idempotency-Replayed: false
UI --> U -- : Khoản chi xuất hiện trong sổ thu chi (SD54)
@enduml
```

---

## SD56 – Huỷ khoản chi (UC56)

```plantuml
@startuml SD56_HuyKhoanChi
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD56 – Huỷ khoản chi (UC56)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Chi tiết phiếu chi" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "CashbookController" as C
  control "CashbookAccessService" as ACC
  control "CashbookExpenseCommandService" as S
  control "CashbookExpenseAudit" as AUD
  entity "CashbookExpense" as EXP
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở phiếu chi trong sổ thu chi (include SD54) → "Huỷ phiếu chi"
U -> UI : Nhập lý do → xác nhận
UI -> SEC ++ : POST /api/v1/cashbook/expenses/{expenseId}/void {expectedVersion, reason}
ref over SEC : SD00-A (CASHBOOK_VOID)
SEC -> C --++ : voidExpense(expenseId, request)
C -> ACC : voidExpense(actor) (SD00-B: DETAIL_REPORT)
C -> S ++ : voidExpense(expenseId, request)
group Giao dịch CSDL
  S -> EXP ++ : findByIdAndRestaurantId(expenseId) FOR UPDATE
  EXP -> DB : SELECT … FOR UPDATE
  EXP --> S --
  break Không tồn tại / nhà hàng khác (E8)
    S --> C : 404 CASHBOOK_EXPENSE_NOT_FOUND
  end
  alt Đã VOIDED (3a)
    S --> C : phiếu hiện tại (idempotent)
  else version ≠ expectedVersion (E6)
    S --> C : 409 CONCURRENT_CASHBOOK_UPDATE
    C --> UI : 409
    UI --> U : "Phiếu vừa thay đổi, tải lại"
  else POSTED
    S -> EXP : status = VOIDED, voidedAt, voidedBy, voidReason → saveAndFlush
    EXP -> DB : UPDATE cashbook_expenses (trigger chỉ cho POSTED → VOIDED)
    S -> AUD : record(CASHBOOK_EXPENSE_VOIDED)
  end
end
S --> C -- : CashbookExpenseResponse
C --> UI -- : 200 OK
UI --> U -- : Phiếu "Đã huỷ" – vẫn hiển thị để đối chiếu, không tính vào tổng chi
@enduml
```
