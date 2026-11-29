# Sequence diagram – Nhóm 4: Thực đơn & công thức (SD17–SD21)

Quy ước lifeline và các đoạn `ref` SD00-A…E: xem [00-quy-uoc.md](00-quy-uoc.md).

---

## SD17a – Thêm nhóm món (UC17)

```plantuml
@startuml SD17a_ThemNhomMon
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD17a – Thêm nhóm món (UC17)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Màn hình\nNhóm món" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "MenuGroupController" as C
  control "MenuGroupQueryService" as Q
  control "MenuGroupCommandService" as S
  control "MenuAccessService" as ACC
  control "MenuAudit" as AUD
  entity "ItemGroup" as GRP
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Thực đơn → Nhóm món"
UI -> SEC ++ : GET /api/v1/menu/groups?q&active&page
ref over SEC : SD00-A (MENU_VIEW)
SEC -> C --++ : search(filter)
C -> Q ++ : search(filter)
ref over Q : SD00-B (MENU_MANAGEMENT)
Q -> GRP ++ : tìm nhóm của nhà hàng
GRP -> DB : SELECT … FROM item_groups WHERE restaurant_id = ? AND deleted_at IS NULL
GRP --> Q --
Q --> C -- : Page<MenuGroupResponse>
C --> UI -- : 200 OK
UI --> U : Danh sách nhóm món
U -> UI : "Thêm nhóm" → nhập tên, mô tả, thứ tự hiển thị → "Lưu"
UI -> SEC ++ : POST /api/v1/menu/groups {name, description, displayOrder}
ref over SEC : SD00-A (MENU_CREATE)
SEC -> C --++ : create(request)
C -> C : @Valid
C -> S ++ : create(request)
S -> ACC ++ : require(actor)
ref over ACC : SD00-B (MENU_MANAGEMENT)
ACC --> S --
group Giao dịch CSDL
  S -> GRP ++ : existsByRestaurantIdAndNameIgnoreCase(name)
  GRP -> DB : SELECT 1
  GRP --> S --
  break Trùng tên (3a)
    S --> C : 409 MENU_GROUP_NAME_EXISTS
    C --> UI : 409
    UI --> U : "Tên nhóm đã tồn tại"
  end
  S -> GRP ++ : saveAndFlush(ItemGroup{restaurantId, name, displayOrder, active = true})
  GRP -> DB : INSERT INTO item_groups (UNIQUE tên trong nhà hàng)
  GRP --> S --
  S -> AUD : record(MENU_GROUP_CREATED)
end
S --> C -- : MenuGroupResponse
C --> UI -- : 201 Created
UI --> U -- : Nhóm mới trong danh sách
@enduml
```

---

## SD17b – Sửa / bật-tắt / xoá nhóm món (UC17, luồng 2a–2c)

```plantuml
@startuml SD17b_SuaXoaNhomMon
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD17b – Sửa / bật-tắt / xoá nhóm món (UC17)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Màn hình\nNhóm món" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "MenuGroupController" as C
  control "MenuGroupCommandService" as S
  control "MenuAudit" as AUD
  entity "ItemGroup" as GRP
  collections "Item[]" as ITM
end box
database "PostgreSQL" as DB

U -> UI ++ : Chọn một nhóm món
alt Sửa thông tin (2a)
  U -> UI : Sửa tên / mô tả / thứ tự → "Lưu"
  UI -> SEC ++ : PATCH /api/v1/menu/groups/{id} {fields, expectedVersion}
  ref over SEC : SD00-A (MENU_UPDATE)
  SEC -> C --++ : update(id, request)
  C -> S ++ : update(id, request)
  ref over S : SD00-B (MENU_MANAGEMENT)
  group Giao dịch CSDL
    S -> GRP ++ : findByIdAndRestaurantId(id) FOR UPDATE
    GRP --> S --
    break Không tìm thấy (E8)
      S --> C : 404 MENU_GROUP_NOT_FOUND
    end
    break version ≠ expectedVersion (E6)
      S --> C : 409 CONCURRENT_MENU_UPDATE
    end
    break Tên mới trùng nhóm khác (3a)
      S --> C : 409 MENU_GROUP_NAME_EXISTS
    end
    S -> GRP : saveAndFlush → UPDATE item_groups
    S -> AUD : record(MENU_GROUP_UPDATED)
  end
  S --> C -- : MenuGroupResponse
  C --> UI -- : 200 OK
else Bật / tắt (2b)
  U -> UI : Gạt công tắc "Hoạt động"
  UI -> SEC ++ : PATCH /api/v1/menu/groups/{id}/status {active, expectedVersion}
  ref over SEC : SD00-A (MENU_UPDATE)
  SEC -> C --++ : status(id, request)
  C -> S ++ : status(id, request)
  group Giao dịch CSDL
    S -> GRP : findByIdAndRestaurantId FOR UPDATE → kiểm tra version
    alt Trạng thái không đổi
      S -> S : không ghi, không ghi nhật ký (no-op)
    else Đổi trạng thái
      S -> GRP : active = true/false → UPDATE item_groups
      S -> AUD : record(MENU_GROUP_ENABLED / MENU_GROUP_DISABLED)
    end
  end
  S --> C -- : MenuGroupResponse
  C --> UI -- : 200 OK
  note right of UI : Nhóm bị tắt ẩn mọi món của nó khỏi POS\nvà thực đơn QR (không sửa dữ liệu món)
else Xoá (2c)
  U -> UI : "Xoá nhóm" → xác nhận
  UI -> SEC ++ : DELETE /api/v1/menu/groups/{id}?expectedVersion=…
  ref over SEC : SD00-A (MENU_DELETE)
  SEC -> C --++ : delete(id, expectedVersion)
  C -> S ++ : delete(id, expectedVersion)
  group Giao dịch CSDL
    S -> GRP : findByIdAndRestaurantId FOR UPDATE → kiểm tra version
    S -> ITM ++ : existsLiveItemInGroup(id)
    ITM -> DB : SELECT 1 FROM items WHERE group_id = ? AND deleted_at IS NULL
    ITM --> S --
    break Nhóm còn món (2c-a)
      S --> C : 409 MENU_GROUP_NOT_EMPTY
      C --> UI : 409
      UI --> U : "Chuyển hết món sang nhóm khác trước khi xoá"
    end
    S -> GRP : deletedAt = now → UPDATE item_groups (xoá mềm)
    S -> AUD : record(MENU_GROUP_DELETED)
  end
  S --> C --
  C --> UI -- : 204 No Content
end
UI --> U -- : Cập nhật danh sách
@enduml
```

---

## SD18a – Thêm món ăn (UC18)

```plantuml
@startuml SD18a_ThemMon
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD18a – Thêm món ăn (UC18)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Form\nThêm món" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "MenuImageController" as IC
  control "MenuImageService" as IS
  control "MenuItemController" as C
  control "MenuItemCommandService" as S
  control "MenuItemValidationPolicy" as VAL
  control "MenuStockTrackingPolicy" as STP
  control "ItemCreationStrategyRegistry\n→ MenuItemCreationStrategy" as STR
  control "MenuAudit" as AUD
  entity "ItemGroup" as GRP
  entity "Item\n(type = MENU_ITEM)" as ITM
end box
database "PostgreSQL" as DB
participant "Cloudinary" as CLD <<external>>

U -> UI ++ : "Thêm món" → nhập nhóm, SKU, tên, đơn vị, mô tả,\ngiá bán, giá vốn, áp dụng công thức?, trừ kho trực tiếp?
opt Chọn ảnh món (extend)
  U -> UI : Chọn file ảnh
  UI -> SEC ++ : POST /api/v1/menu/images (multipart/form-data)
  ref over SEC : SD00-A (MENU_CREATE hoặc MENU_UPDATE)
  SEC -> IC --++ : upload(file)
  IC -> IS ++ : upload(restaurantId, file)
  IS -> IS : kiểm tra kích thước, chữ ký tệp (JPEG/PNG/WebP)
  break Sai định dạng / quá lớn (3a)
    IS --> IC : 400 INVALID_IMAGE / 413 IMAGE_TOO_LARGE
    IC --> UI : lỗi
    UI --> U : "Ảnh không hợp lệ"
  end
  IS -> CLD ++ : upload(bytes, folder = restaurants/{restaurantId}/menu)
  CLD --> IS -- : secure_url
  IS --> IC -- : MenuImageResponse{url}
  IC --> UI -- : 201 Created
  UI -> UI : hiển thị ảnh xem trước, giữ imageUrl
end
U -> UI : "Lưu"
UI -> SEC ++ : POST /api/v1/menu/items {groupId, sku, name, baseUnit, description,\nimageUrl, salePrice, costPrice, costConfigured, recipeEnabled, trackInventory}
ref over SEC : SD00-A (MENU_CREATE)
SEC -> C --++ : create(request)
C -> S ++ : create(request)
ref over S : SD00-B (MENU_MANAGEMENT; trackInventory cần thêm INVENTORY_MANAGEMENT)
S -> VAL ++ : validate(request)
VAL -> VAL : giá ≥ 0, ≤ 12 chữ số nguyên / 2 thập phân;\ncostConfigured ⇒ phải có costPrice
VAL --> S --
break Đánh dấu đã cấu hình giá vốn nhưng thiếu giá (5c)
  S --> C : 400 COST_PRICE_REQUIRED
end
S -> STP ++ : requireCompatible(recipeEnabled, trackInventory)
STP --> S --
break Vừa áp dụng công thức vừa trừ kho trực tiếp (5d)
  S --> C : 409 INVENTORY_TRACKING_MODE_CONFLICT
end
group Giao dịch CSDL
  opt Có groupId
    S -> GRP ++ : findByIdAndRestaurantId(groupId)
    GRP --> S --
    break Nhóm đã tắt (5b)
      S --> C : 409 MENU_GROUP_INACTIVE
    end
  end
  S -> STR ++ : create(ItemCreationContext)
  STR -> ITM ++ : saveAndFlush(Item{type = MENU_ITEM, active = true,\navailability = AVAILABLE, …})
  ITM -> DB : INSERT INTO items (UNIQUE (restaurant_id, sku))
  break SKU trùng (5a)
    ITM --> S : 409 SKU_EXISTS
    S --> C : 409 SKU_EXISTS
    C --> UI : 409
    UI --> U : "SKU đã tồn tại"
  end
  ITM --> STR --
  STR --> S -- : Item
  S -> AUD : record(MENU_ITEM_CREATED)
end
S --> C -- : MenuItemResponse
C --> UI -- : 201 Created
UI --> U -- : Món mới trong danh sách
@enduml
```

---

## SD18b – Sửa / chuyển nhóm / bật-tắt / xoá món (UC18, luồng 2a–2d)

```plantuml
@startuml SD18b_SuaXoaMon
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD18b – Sửa / chuyển nhóm / bật-tắt / xoá món (UC18)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Chi tiết món" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "MenuItemController" as C
  control "MenuItemCommandService" as S
  control "MenuItemLifecyclePolicy" as LIFE
  control "MenuItemValidationPolicy" as VAL
  control "MenuAudit" as AUD
  entity "Item" as ITM
  entity "ItemGroup" as GRP
  entity "Recipe" as RCP
end box
database "PostgreSQL" as DB

U -> UI ++ : Chọn món
UI -> SEC ++ : GET /api/v1/menu/items/{id}
ref over SEC : SD00-A (MENU_VIEW)
SEC --> UI -- : 200 MenuItemResponse{…, version}
alt Sửa thông tin / giá (2a)
  U -> UI : Sửa → "Lưu"
  UI -> SEC ++ : PATCH /api/v1/menu/items/{id} {fields, expectedVersion}
  ref over SEC : SD00-A (MENU_UPDATE)
  SEC -> C --++ : update(id, request)
  C -> S ++ : update(id, request)
  ref over S : SD00-B (MENU_MANAGEMENT)
  group Giao dịch CSDL
    S -> ITM ++ : findByIdAndRestaurantId(id) FOR UPDATE
    ITM --> S --
    S -> LIFE : requireVersion(item, expectedVersion)
    break Lệch phiên bản (E6)
      S --> C : 409 CONCURRENT_MENU_UPDATE
    end
    S -> VAL : validate thay đổi (giá, giá vốn, cách trừ kho)
    break Đổi đơn vị khi đang dùng trong công thức / kho
      S --> C : 409 MENU_ITEM_UNIT_IN_USE
    end
    S -> ITM : saveAndFlush → UPDATE items
    S -> AUD : record(MENU_ITEM_UPDATED)
  end
  S --> C -- : MenuItemResponse
  C --> UI -- : 200 OK
  note right of UI : Đơn đã tạo giữ nguyên giá cũ\n(giá được chụp vào order_items)
else Chuyển nhóm (2b)
  U -> UI : Chọn nhóm đích
  UI -> SEC ++ : PUT /api/v1/menu/items/{id}/group {groupId, expectedVersion}
  ref over SEC : SD00-A (MENU_UPDATE)
  SEC -> C --++ : group(id, request)
  C -> S ++ : group(id, request)
  group Giao dịch CSDL
    S -> ITM : findByIdAndRestaurantId FOR UPDATE
    S -> GRP ++ : findByIdAndRestaurantId(groupId) FOR SHARE
    GRP --> S --
    break Nhóm đích đã tắt / đã xoá
      S --> C : 409 MENU_GROUP_INACTIVE / 404 MENU_GROUP_NOT_FOUND
    end
    S -> ITM : groupId = mới → UPDATE items
    S -> AUD : record(MENU_ITEM_GROUP_CHANGED)
  end
  S --> C --
  C --> UI -- : 200 OK
else Bật / tắt món (2c)
  UI -> SEC ++ : PATCH /api/v1/menu/items/{id}/status {active, expectedVersion}
  ref over SEC : SD00-A (MENU_UPDATE)
  SEC -> C --++ : status(id, request)
  C -> S ++ : status(id, request)
  S -> ITM : active = true/false → UPDATE items
  S -> AUD : record(MENU_ITEM_ENABLED / MENU_ITEM_DISABLED)
  S --> C --
  C --> UI -- : 200 OK
else Xoá món (2d)
  U -> UI : "Xoá" → xác nhận
  UI -> SEC ++ : DELETE /api/v1/menu/items/{id}?expectedVersion=…
  ref over SEC : SD00-A (MENU_DELETE)
  SEC -> C --++ : delete(id, expectedVersion)
  C -> S ++ : delete(id, expectedVersion)
  group Giao dịch CSDL
    S -> ITM : findByIdAndRestaurantId FOR UPDATE
    S -> RCP ++ : existsActiveByMenuItemId(id)
    RCP -> DB : SELECT 1 FROM recipes WHERE menu_item_id = ? AND is_active
    RCP --> S --
    break Món đang có công thức hoạt động (2d-a)
      S --> C : 409 MENU_ITEM_HAS_ACTIVE_RECIPE
      C --> UI : 409
      UI --> U : "Ngừng công thức trước khi xoá (SD21b)"
    end
    S -> ITM : deletedAt = now → UPDATE items (xoá mềm, lịch sử đơn giữ nguyên)
    S -> AUD : record(MENU_ITEM_DELETED)
  end
  S --> C --
  C --> UI -- : 204 No Content
end
UI --> U -- : Cập nhật danh sách món
@enduml
```

---

## SD19 – Cập nhật tình trạng còn / hết món (UC19)

```plantuml
@startuml SD19_ConHetMon
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD19 – Cập nhật tình trạng còn / hết món (UC19)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng / Quản lý /\nnhân viên được cấp quyền" as U
  boundary "Danh sách món\n(POS / Bếp)" as UI
  boundary "Thực đơn QR\ncủa khách" as QRUI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "MenuItemController" as C
  control "MenuItemCommandService" as S
  control "MenuItemLifecyclePolicy" as LIFE
  control "MenuAudit" as AUD
  entity "Item" as ITM
end box
database "PostgreSQL" as DB

U -> UI ++ : Chọn món → gạt "Còn hàng" / "Tạm hết"
UI -> SEC ++ : PATCH /api/v1/menu/items/{id}/availability\n{availabilityStatus = OUT_OF_STOCK | AVAILABLE, expectedVersion}
ref over SEC : SD00-A (MENU_AVAILABILITY_UPDATE)
SEC -> C --++ : availability(id, request)
C -> S ++ : availability(id, request)
ref over S : SD00-B (MENU_MANAGEMENT)
group Giao dịch CSDL
  S -> ITM ++ : findByIdAndRestaurantId(id) FOR UPDATE
  ITM -> DB : SELECT … FOR UPDATE
  ITM --> S --
  break Không tìm thấy / đã xoá (E8)
    S --> C : 404 MENU_ITEM_NOT_FOUND
  end
  S -> LIFE ++ : requireVersion + requireAvailabilityChangeAllowed
  LIFE --> S --
  break Lệch phiên bản (E6)
    S --> C : 409 CONCURRENT_MENU_UPDATE
  end
  alt Trạng thái không đổi
    S -> S : không ghi (no-op), giữ version
  else Đổi trạng thái
    S -> ITM : availabilityStatus = mới → UPDATE items SET availability_status
    S -> AUD : record(MENU_ITEM_AVAILABILITY_CHANGED)
  end
end
S --> C -- : MenuItemResponse
C --> UI -- : 200 OK
UI --> U -- : Món hiển thị "Tạm hết" / "Còn hàng"
QRUI -> QRUI : lần tải thực đơn kế tiếp: món "Tạm hết" không đặt được
note over S : Tạo đơn / duyệt QR có món OUT_OF_STOCK\n→ 409 ITEM_OUT_OF_STOCK (3a)
@enduml
```

---

## SD20a – Thêm nguyên liệu (UC20)

```plantuml
@startuml SD20a_ThemNguyenLieu
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD20a – Thêm nguyên liệu (UC20)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Màn hình\nNguyên liệu" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "IngredientController" as C
  control "IngredientQueryService" as Q
  control "IngredientCommandService" as S
  control "IngredientAccessService" as ACC
  control "ItemCreationStrategyRegistry\n→ IngredientCreationStrategy" as STR
  control "IngredientAudit" as AUD
  entity "Item\n(type = INGREDIENT)" as ING
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở "Nguyên liệu"
UI -> SEC ++ : GET /api/v1/menu/ingredients?q&active&page
ref over SEC : SD00-A (INGREDIENT_VIEW)
SEC -> C --++ : search(filter)
C -> Q ++ : search(filter)
Q -> ING : SELECT … FROM items WHERE item_type = 'INGREDIENT'
Q --> C -- : Page<IngredientResponse>
C --> UI -- : 200 OK
U -> UI : "Thêm" → tên, SKU, đơn vị cơ bản, giá vốn tham chiếu,\ntheo dõi tồn kho? → "Lưu"
UI -> SEC ++ : POST /api/v1/menu/ingredients {…}
ref over SEC : SD00-A (INGREDIENT_CREATE)
SEC -> C --++ : create(request)
C -> S ++ : create(request)
S -> ACC ++ : require(actor)
ref over ACC : SD00-B (RECIPE_MANAGEMENT hoặc INVENTORY_MANAGEMENT)
ACC --> S --
S -> S : ReferenceCostConfigurationPolicy: giá tham chiếu ≥ 0
break Giá tham chiếu không hợp lệ
  S --> C : 400 INVALID_INGREDIENT_REFERENCE_COST
end
group Giao dịch CSDL
  S -> STR ++ : create(context)
  STR -> ING ++ : saveAndFlush(Item{type = INGREDIENT, sku, baseUnit,\nreferenceCost, trackInventory, active = true})
  ING -> DB : INSERT INTO items (UNIQUE (restaurant_id, sku))
  break SKU trùng (3a)
    ING --> C : 409 SKU_EXISTS
  end
  ING --> STR --
  STR --> S --
  S -> AUD : record(INGREDIENT_CREATED)
end
S --> C -- : IngredientResponse
C --> UI -- : 201 Created
UI --> U -- : Nguyên liệu mới trong danh sách
@enduml
```

---

## SD20b – Sửa / bật-tắt / xoá nguyên liệu (UC20, luồng 2a–2c)

```plantuml
@startuml SD20b_SuaXoaNguyenLieu
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD20b – Sửa / bật-tắt / xoá nguyên liệu (UC20)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Chi tiết nguyên liệu" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "IngredientController" as C
  control "IngredientCommandService" as S
  control "IngredientLifecyclePolicy" as LIFE
  control "RecipeDependencyPolicy" as DEP
  control "InventoryIngredientCostAdapter" as COST
  control "IngredientAudit" as AUD
  entity "Item (INGREDIENT)" as ING
  collections "RecipeItem[]" as RI
  collections "InventoryBalance[] /\nInventoryReservation[]" as INV
end box
database "PostgreSQL" as DB

U -> UI ++ : Chọn nguyên liệu
alt Sửa (2a)
  UI -> SEC ++ : PATCH /api/v1/menu/ingredients/{id} {fields, expectedVersion}
  ref over SEC : SD00-A (INGREDIENT_UPDATE)
  SEC -> C --++ : update(id, request)
  C -> S ++ : update(id, request)
  group Giao dịch CSDL
    S -> ING : findByIdAndRestaurantId FOR UPDATE → requireVersion
    break Lệch phiên bản (E6)
      S --> C : 409 CONCURRENT_INGREDIENT_UPDATE
    end
    opt Đổi đơn vị
      S -> DEP ++ : unitInUse(id)
      DEP -> RI : SELECT 1 FROM recipe_items JOIN recipes (active)
      DEP -> INV : SELECT 1 FROM inventory_balances / stock_document_items
      DEP --> S --
      break Đơn vị đang được dùng (2a-a)
        S --> C : 409 INGREDIENT_UNIT_IN_USE
      end
    end
    S -> ING : saveAndFlush → UPDATE items
    opt Đổi giá vốn tham chiếu
      S -> COST ++ : recalculate(ingredientId)
      COST -> DB : cập nhật giá vốn ước tính của các món dùng nguyên liệu
      COST --> S --
      S -> AUD : record(INGREDIENT_COST_RECALCULATED)
    end
    S -> AUD : record(INGREDIENT_UPDATED)
  end
  S --> C --
  C --> UI -- : 200 OK
else Bật / tắt (2b) hoặc Xoá (2c)
  UI -> SEC ++ : PATCH …/{id}/status {active = false} | DELETE …/{id}?expectedVersion
  ref over SEC : SD00-A (INGREDIENT_UPDATE / INGREDIENT_DELETE)
  SEC -> C --++ : status(...) / delete(...)
  C -> S ++ : status(...) / delete(...)
  group Giao dịch CSDL
    S -> ING : findByIdAndRestaurantId FOR UPDATE → requireVersion
    S -> LIFE ++ : requireDeactivatable / requireDeletable(id)
    LIFE -> RI : còn công thức hoạt động dùng nguyên liệu?
    LIFE -> INV : còn tồn kho? còn giữ chỗ cho đơn?
    LIFE --> S --
    break Đang dùng trong công thức hoạt động
      S --> C : 409 INGREDIENT_USED_BY_ACTIVE_RECIPE
    end
    break Còn tồn kho
      S --> C : 409 INGREDIENT_HAS_STOCK
    end
    break Đang giữ chỗ cho đơn
      S --> C : 409 INGREDIENT_HAS_RESERVATIONS
      C --> UI : 409
      UI --> U : Thông báo lý do không thể tắt / xoá
    end
    S -> ING : active = false | deletedAt = now → UPDATE items
    S -> AUD : record(INGREDIENT_DISABLED / INGREDIENT_DELETED)
  end
  S --> C --
  C --> UI -- : 200 OK / 204 No Content
end
UI --> U -- : Cập nhật danh sách
@enduml
```

---

## SD21a – Tạo công thức & xem giá vốn ước tính (UC21)

```plantuml
@startuml SD21a_TaoCongThuc
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD21a – Tạo công thức định lượng & xem giá vốn ước tính (UC21)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Tab Công thức\ncủa món" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "RecipeController" as C
  control "RecipeQueryService" as Q
  control "RecipeCommandService" as S
  control "RecipeAccessService" as ACC
  control "RecipeValidationPolicy" as VAL
  control "RecipeCostEstimateQueryService" as EST
  control "RecipeAudit" as AUD
  entity "Item (MENU_ITEM)" as MI
  collections "Item[] (INGREDIENT)" as ING
  entity "Recipe" as RCP
  collections "RecipeItem[]" as RI
end box
database "PostgreSQL" as DB

U -> UI ++ : Mở món → tab "Công thức"
UI -> SEC ++ : GET /api/v1/menu/items/{menuItemId}/recipes/active
ref over SEC : SD00-A (RECIPE_VIEW)
SEC -> C --++ : active(menuItemId)
C -> Q ++ : active(menuItemId)
ref over Q : SD00-B (RECIPE_MANAGEMENT)
Q -> RCP : SELECT … WHERE menu_item_id = ? AND is_active
Q --> C -- : 404 ACTIVE_RECIPE_NOT_FOUND (chưa có)
C --> UI -- : 404
UI --> U : Nút "Tạo công thức"
U -> UI : Thêm dòng: chọn nguyên liệu (UC20), định lượng, ghi chú → "Lưu"
UI -> SEC ++ : POST /api/v1/menu/items/{menuItemId}/recipes\n{items[{ingredientId, quantity, note}], note}
ref over SEC : SD00-A (RECIPE_CREATE)
SEC -> C --++ : create(menuItemId, request)
C -> S ++ : create(menuItemId, request)
S -> ACC ++ : require(actor)
ref over ACC : SD00-B (RECIPE_MANAGEMENT)
ACC --> S --
S -> VAL ++ : validate(items)
VAL --> S --
break Danh sách rỗng / quá nhiều dòng / trùng nguyên liệu (4b)
  S --> C : 400 RECIPE_INGREDIENTS_REQUIRED /\nTOO_MANY_RECIPE_INGREDIENTS / DUPLICATE_RECIPE_INGREDIENT
end
group Giao dịch CSDL
  S -> MI ++ : findByIdAndRestaurantId(menuItemId) FOR UPDATE
  MI --> S --
  S -> RCP ++ : existsActiveByMenuItemId(menuItemId)
  RCP --> S --
  break Đã có công thức hoạt động (4a)
    S --> C : 409 ACTIVE_RECIPE_ALREADY_EXISTS
  end
  S -> ING ++ : findAllByIdIn(ingredientIds)
  ING -> DB : SELECT … FROM items WHERE item_type = 'INGREDIENT'
  ING --> S --
  break Nguyên liệu ngừng dùng / sai đơn vị / định lượng ngoài giới hạn (4c)
    S --> C : 409 RECIPE_INGREDIENT_UNAVAILABLE /\nRECIPE_INGREDIENT_UNIT_MISMATCH / RECIPE_USAGE_QUANTITY_OUT_OF_RANGE
  end
  S -> RCP ++ : saveAndFlush(Recipe{menuItemId, recipeVersion = 1,\nyieldUnit = menuItem.baseUnit, active = true})
  RCP -> DB : INSERT INTO recipes
  RCP --> S --
  S -> RI ++ : saveAllAndFlush(RecipeItem{ingredientId, quantity,\nsnapshot tên / SKU / đơn vị})
  RI -> DB : INSERT INTO recipe_items
  RI --> S --
  S -> AUD : record(RECIPE_CREATED)
end
S --> C -- : RecipeResponse
C --> UI -- : 201 Created
opt Xem giá vốn ước tính (extend)
  U -> UI : "Giá vốn ước tính"
  UI -> SEC ++ : GET …/recipes/{recipeId}/cost-estimate
  ref over SEC : SD00-A (RECIPE_VIEW)
  SEC -> C --++ : costEstimate(recipeId)
  C -> EST ++ : estimate(menuItemId, recipeId)
  EST -> RI : định lượng từng dòng
  EST -> ING : giá vốn tham chiếu của nguyên liệu
  EST -> EST : Σ (quantity × referenceCost);\nđánh dấu dòng thiếu giá → INCOMPLETE
  EST --> C -- : RecipeCostEstimateResponse{total, lines, status}
  C --> UI -- : 200 OK
  UI --> U : Giá vốn ước tính + cảnh báo nguyên liệu chưa có giá
end
UI --> U -- : Công thức phiên bản 1
@enduml
```

---

## SD21b – Tạo phiên bản công thức mới / ngừng dùng công thức (UC21, luồng 3a, 3b)

```plantuml
@startuml SD21b_PhienBanCongThuc
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD21b – Tạo phiên bản công thức mới / ngừng dùng công thức (UC21)

box "Frontend" #F7F7F7
  actor "Chủ nhà hàng" as U
  boundary "Tab Công thức" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "RecipeController" as C
  control "RecipeCommandService" as S
  control "RecipeLifecyclePolicy" as LIFE
  control "RecipeApplicationPolicy" as APP
  control "RecipeAudit" as AUD
  entity "Item (MENU_ITEM)" as MI
  entity "Recipe" as RCP
  collections "RecipeItem[]" as RI
end box
database "PostgreSQL" as DB

alt Cập nhật = tạo phiên bản mới (3a)
  U -> UI ++ : Sửa danh sách nguyên liệu → "Lưu phiên bản mới"
  UI -> SEC ++ : POST …/recipes/{activeRecipeId}/versions {items, expectedVersion}
  ref over SEC : SD00-A (RECIPE_UPDATE)
  SEC -> C --++ : createVersion(menuItemId, activeRecipeId, request)
  C -> S ++ : createVersion(...)
  ref over S : SD00-B (RECIPE_MANAGEMENT)
  group Giao dịch CSDL
    S -> RCP ++ : findActiveForUpdate(activeRecipeId)
    RCP --> S --
    break Không còn là phiên bản hoạt động / lệch version (E6)
      S --> C : 409 RECIPE_NOT_ACTIVE / CONCURRENT_RECIPE_UPDATE
    end
    S -> LIFE ++ : requireChanged(current.items, request.items)
    LIFE --> S --
    break Giống hệt phiên bản hiện tại (3a-a)
      S --> C : 409 SAME_RECIPE_VERSION_NOT_ALLOWED
    end
    S -> RCP : current.active = false → UPDATE recipes
    S -> RCP ++ : saveAndFlush(Recipe{recipeVersion = current + 1, active = true})
    RCP -> DB : INSERT INTO recipes
    RCP --> S --
    S -> RI : saveAllAndFlush(dòng mới) → INSERT INTO recipe_items
    S -> AUD : record(RECIPE_VERSION_CREATED)
  end
  S --> C -- : RecipeResponse (phiên bản mới)
  C --> UI -- : 201 Created
  note right of UI : Món đã gửi bếp vẫn giữ snapshot\ncủa phiên bản cũ (BR21-1)
else Ngừng dùng công thức (3b)
  U -> UI : "Ngừng dùng công thức" → xác nhận
  UI -> SEC ++ : DELETE …/recipes/{recipeId}?expectedVersion=…
  ref over SEC : SD00-A (RECIPE_DELETE)
  SEC -> C --++ : deactivate(menuItemId, recipeId, expectedVersion)
  C -> S ++ : deactivate(...)
  group Giao dịch CSDL
    S -> MI ++ : findByIdAndRestaurantId(menuItemId) FOR UPDATE
    MI --> S --
    S -> APP ++ : requireApplicationDisabled(menuItem)
    APP --> S --
    break Món vẫn bật "áp dụng công thức" (3b-a)
      S --> C : 409 RECIPE_APPLICATION_ENABLED
      C --> UI : 409
      UI --> U : "Tắt áp dụng công thức của món trước (SD18b)"
    end
    S -> RCP : active = false, deactivatedAt → UPDATE recipes
    S -> AUD : record(RECIPE_DEACTIVATED)
  end
  S --> C --
  C --> UI -- : 204 No Content
end
UI --> U -- : Lịch sử phiên bản cập nhật
@enduml
```
