# Sequence diagram – Nhóm 1: Xác thực & tài khoản (SD01–SD04)

Quy ước lifeline và các đoạn `ref` SD00-A…E: xem [00-quy-uoc.md](00-quy-uoc.md).

---

## SD01a – Đăng ký nhà hàng: gửi thông tin (UC01, bước 1–5)

Bật xác minh email (mặc định ở môi trường prod). Ngoại lệ 3a, 3b, 4a–4d.

```plantuml
@startuml SD01a_DangKy_GuiThongTin
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD01a – Đăng ký nhà hàng: gửi thông tin (UC01)

box "Frontend" #F7F7F7
  actor "Khách vãng lai" as V
  boundary "Trang đăng ký" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "RequestRateLimitFilter" as RL
  control "CaptchaVerificationFilter" as CAP
  control "AuthController" as C
  control "EmailVerifiedSignupFlow" as FLOW
  control "RestaurantRegistrationService" as REG
  control "PendingRegistrationService" as PEND
  control "RegistrationMailDispatcher" as MAIL
  entity "Restaurant" as RES
  entity "User" as USR
  entity "PendingRegistration" as PR
end box
database "PostgreSQL" as DB
box "Hệ thống ngoài" #FFF8E7
  participant "Cloudflare\nTurnstile" as TS <<external>>
  participant "SMTP Server" as SMTP <<external>>
end box

V -> UI ++ : Chọn "Đăng ký"
UI --> V : Hiển thị form đăng ký
V -> UI : Nhập mã nhà hàng, tên, địa chỉ, múi giờ, tiền tệ,\nhọ tên chủ, email, SĐT, mật khẩu
UI -> TS ++ : Chạy widget CAPTCHA (action = "register")
TS --> UI -- : captchaToken
V -> UI : Nhấn "Đăng ký"
UI -> RL ++ : POST /api/v1/auth/register-restaurant\n{...form, captchaToken}
RL -> RL : RateLimiter.tryAcquire("auth.register", clientIp)\n(mặc định 10 lần / giờ / IP)
break Vượt hạn mức (3a)
  RL --> UI : 429 TOO_MANY_REQUESTS, Retry-After
  UI --> V : "Bạn thao tác quá nhanh, thử lại sau"
end
RL -> CAP --++ : chain.doFilter()
break Không có captchaToken (3b)
  CAP --> UI : 400 CAPTCHA_REQUIRED
end
CAP -> TS ++ : POST /siteverify(secret, token, remoteIp)
TS --> CAP -- : {success, action, hostname}
break Token sai / hết hạn / đã dùng / sai action (3b)
  CAP --> UI : 400 CAPTCHA_INVALID
  UI --> V : Yêu cầu xác minh CAPTCHA lại
end
break Không gọi được Turnstile (3b)
  CAP --> UI : 503 CAPTCHA_UNAVAILABLE
end
CAP -> C --++ : register(RegisterRestaurantRequest, ip)
C -> C : @Valid kiểm tra ràng buộc trường
break Thiếu trường / sai định dạng (4a)
  C --> UI : 400 VALIDATION_ERROR + fieldErrors
  UI --> V : Đánh dấu trường lỗi
end
C -> FLOW ++ : start(request, ip)
FLOW -> REG ++ : prepare(request)
REG -> REG : normalizeEmail(), kiểm tra ZoneId, mã tiền tệ
break Múi giờ không hợp lệ (4b)
  REG --> C : 400 INVALID_TIMEZONE
end
REG -> RES ++ : existsByCode(restaurantCode)
RES -> DB ++ : SELECT 1 FROM restaurants WHERE code = ?
DB --> RES --
RES --> REG -- : true / false
break Mã nhà hàng đã tồn tại (4c)
  REG --> C : 409 RESTAURANT_CODE_EXISTS
  C --> UI : 409 RESTAURANT_CODE_EXISTS
  UI --> V : "Mã nhà hàng đã được dùng"
end
REG --> FLOW -- : SignupProfile
FLOW -> PEND ++ : start(request, ip)
group Giao dịch CSDL
  PEND -> PEND : passwordEncoder.encode(password) (BCrypt)
  PEND -> PR ++ : saveAndFlush(PendingRegistration{email, profile,\npasswordHash, expiresAt = now + 24h})
  PR -> DB ++ : INSERT INTO pending_registrations
  DB --> PR --
  PR --> PEND --
  PEND -> USR ++ : existsByEmail(email)
  USR -> DB ++ : SELECT 1 FROM users WHERE email = ?
  DB --> USR --
  USR --> PEND --
  alt Email chưa có tài khoản
    PEND -> PEND : VerificationCodes.generate() → mã 6 số\ncodeHash = hash(registrationId, code), codeExpiresAt = now + 10 phút
    PEND -> MAIL : publishEvent(VerificationCode{email, ownerName, code})
  else Email đã có tài khoản (4d)
    PEND -> PEND : codeHash = null (không mã nào mở được lượt này)
    PEND -> MAIL : publishEvent(AlreadyRegistered{email})
  end
end
PEND --> FLOW -- : RegistrationPendingResponse{registrationId, resendAvailableAt}
FLOW --> C -- : SignupOutcome.pending
C --> UI -- : 202 Accepted {registrationId}
note right of UI : Phản hồi giống hệt nhau dù email\nđã tồn tại hay chưa (chống dò email)
UI --> V -- : Chuyển sang màn hình nhập mã xác minh
... sau khi transaction commit (@TransactionalEventListener AFTER_COMMIT) ...
MAIL ->> SMTP ++ : send(mail)
SMTP ->> V -- : Email chứa mã 6 số /\nemail "địa chỉ này đã có tài khoản, hãy đăng nhập"
@enduml
```

---

## SD01b – Đăng ký nhà hàng: xác minh mã & tạo nhà hàng (UC01, bước 6–9)

Ngoại lệ 6a, 6b, 6d, 7a.

```plantuml
@startuml SD01b_DangKy_XacMinh
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD01b – Đăng ký nhà hàng: xác minh mã & tạo nhà hàng (UC01)

box "Frontend" #F7F7F7
  actor "Khách vãng lai" as V
  boundary "Màn hình\nnhập mã xác minh" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "RequestRateLimitFilter" as RL
  control "AuthController" as C
  control "PendingRegistrationService" as PEND
  control "RestaurantRegistrationService" as REG
  control "AuthTokenService" as TOK
  control "RefreshTokenService" as RTS
  control "AuditService" as AUD
  entity "PendingRegistration" as PR
  entity "Restaurant" as RES
  entity "User" as USR
  entity "AuthRefreshToken" as ART
end box
database "PostgreSQL" as DB

V -> UI ++ : Nhập mã 6 số nhận qua email
UI -> RL ++ : POST /api/v1/auth/registrations/{registrationId}/verify {code}
RL -> RL : kiểm tra hạn mức theo IP ("auth.registration-verify")
break Vượt hạn mức
  RL --> UI : 429 TOO_MANY_REQUESTS
end
RL -> C --++ : verify(registrationId, code, ip)
C -> PEND ++ : verify(registrationId, code, ip)
group Giao dịch CSDL
  PEND -> PR ++ : findOpen(registrationId, now)
  PR -> DB ++ : SELECT … FROM pending_registrations\nWHERE id = ? AND completed_at IS NULL AND expires_at > now
  DB --> PR --
  PR --> PEND -- : PendingRegistration
  break Không tồn tại / quá 24 giờ / đã hoàn tất (6d)
    PEND --> C : 404 REGISTRATION_NOT_FOUND
    C --> UI : 404 REGISTRATION_NOT_FOUND
    UI --> V : "Lượt đăng ký đã hết hạn, vui lòng đăng ký lại"
  end
  break failedAttempts ≥ 5 (6a)
    PEND --> C : 400 REGISTRATION_CODE_LOCKED
  end
  break now ≥ codeExpiresAt (10 phút) (6b)
    PEND --> C : 400 REGISTRATION_CODE_EXPIRED
    C --> UI : 400 REGISTRATION_CODE_EXPIRED
    UI --> V : Hiển thị nút "Gửi lại mã" (SD01c)
  end
  PEND -> PEND : VerificationCodes.matches(registrationId, code, codeHash)
  break Mã sai (6a)
    PEND -> PR : failedAttempts += 1
    PEND --> C : 400 REGISTRATION_CODE_INVALID
    C --> UI : 400 REGISTRATION_CODE_INVALID
    UI --> V : "Mã không đúng"
  end
  PEND -> REG ++ : registerVerified(email, profile, passwordHash, ip)
  REG -> RES ++ : existsByCode(restaurantCode)
  RES -> DB ++ : SELECT
  DB --> RES --
  RES --> REG --
  REG -> USR ++ : existsByEmail(email)
  USR -> DB ++ : SELECT
  DB --> USR --
  USR --> REG --
  break Mã nhà hàng / email vừa bị lượt khác dùng (7a)
    REG --> C : 409 RESTAURANT_CODE_EXISTS / 409 EMAIL_EXISTS
  end
  REG -> RES ++ : save(Restaurant{code, name, timezone,\ncurrency, status = ACTIVE})
  RES -> DB ++ : INSERT INTO restaurants
  DB --> RES --
  RES --> REG --
  REG -> USR ++ : save(User{restaurantId, role = OWNER,\nemail, passwordHash, isActive = true})
  USR -> DB ++ : INSERT INTO users
  DB --> USR --
  USR --> REG --
  REG -> AUD ++ : record(RESTAURANT_REGISTERED)
  AUD -> DB : INSERT INTO audit_logs
  AUD --> REG --
  REG -> TOK ++ : issueTokenPair(user, permissions của OWNER)
  TOK -> TOK : JwtTokenService.createAccessToken(CurrentUser)
  TOK -> RTS ++ : issue(userId, deviceInfo, ip)
  RTS -> ART ++ : save(AuthRefreshToken{tokenHash = SHA-256, expiresAt})
  ART -> DB ++ : INSERT INTO auth_refresh_tokens
  DB --> ART --
  ART --> RTS --
  RTS --> TOK -- : IssuedRefreshToken(rawToken)
  TOK --> REG -- : AuthResponse{accessToken, refreshToken}
  REG --> PEND -- : AuthResponse
  PEND -> PR : completedAt = now
end
PEND --> C -- : AuthResponse
C -> C : RefreshTokenCookieStore.write(refreshToken)\n(cookie HttpOnly, Secure, SameSite)
C --> UI -- : 200 OK {accessToken, user} + Set-Cookie: refresh_token
UI --> V -- : Đăng nhập tự động, chuyển tới trang chọn gói (onboarding)
@enduml
```

---

## SD01c – Đăng ký nhà hàng: gửi lại mã xác minh (UC01, ngoại lệ 6c)

```plantuml
@startuml SD01c_DangKy_GuiLaiMa
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD01c – Đăng ký nhà hàng: gửi lại mã xác minh (UC01)

box "Frontend" #F7F7F7
  actor "Khách vãng lai" as V
  boundary "Màn hình\nnhập mã xác minh" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "RequestRateLimitFilter" as RL
  control "AuthController" as C
  control "PendingRegistrationService" as PEND
  control "RegistrationMailDispatcher" as MAIL
  entity "PendingRegistration" as PR
  entity "User" as USR
end box
database "PostgreSQL" as DB
participant "SMTP Server" as SMTP <<external>>

V -> UI ++ : Nhấn "Gửi lại mã"
UI -> RL ++ : POST /api/v1/auth/registrations/{registrationId}/resend
RL -> C --++ : resend(registrationId)
C -> PEND ++ : resend(registrationId)
group Giao dịch CSDL
  PEND -> PR ++ : findOpen(registrationId, now) (khoá bản ghi)
  PR -> DB ++ : SELECT … FOR UPDATE
  DB --> PR --
  PR --> PEND --
  break Không tồn tại / hết 24 giờ
    PEND --> C : 404 REGISTRATION_NOT_FOUND
  end
  break Đã gửi đủ 5 email cho lượt này
    PEND --> C : 429 REGISTRATION_RESEND_LIMIT
    C --> UI : 429 REGISTRATION_RESEND_LIMIT
  end
  break Chưa đủ 60 giây kể từ lần gửi trước
    PEND --> C : 429 REGISTRATION_RESEND_TOO_SOON, Retry-After
    C --> UI : 429 + Retry-After
    UI --> V : Đếm ngược thời gian được gửi lại
  end
  PEND -> PEND : sendCount += 1, failedAttempts = 0,\ncodeExpiresAt = now + 10 phút
  PEND -> USR ++ : existsByEmail(email)
  USR -> DB : SELECT
  USR --> PEND --
  alt Email chưa có tài khoản
    PEND -> PEND : sinh mã mới, codeHash mới (mã cũ hết hiệu lực)
    PEND -> MAIL : publishEvent(VerificationCode)
  else Email đã có tài khoản
    PEND -> MAIL : publishEvent(AlreadyRegistered)
  end
  PEND -> PR : save
end
PEND --> C -- : RegistrationPendingResponse{resendAvailableAt}
C --> UI -- : 202 Accepted
UI --> V -- : "Đã gửi lại mã"
... AFTER_COMMIT ...
MAIL ->> SMTP : send(mail)
SMTP ->> V : Email chứa mã mới
@enduml
```

---

## SD02a – Đăng nhập (UC02)

Ngoại lệ 1a, 2a, 2b, 3a, 3b.

```plantuml
@startuml SD02a_DangNhap
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD02a – Đăng nhập (UC02)

box "Frontend" #F7F7F7
  actor "Người dùng nội bộ" as U
  boundary "Màn hình\nđăng nhập" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "RequestRateLimitFilter" as RL
  control "AuthController" as C
  control "AuthenticationService" as S
  control "RateLimitedLoginAttemptGuard" as G
  control "CredentialVerifier" as CV
  control "PermissionService" as PS
  control "AuthTokenService" as TOK
  control "AuditService" as AUD
  entity "User" as USR
  entity "Restaurant" as RES
  collections "RolePermission[] /\nUserPermission[]" as PERM
end box
database "PostgreSQL" as DB

U -> UI ++ : Nhập email, mật khẩu, nhấn "Đăng nhập"
UI -> RL ++ : POST /api/v1/auth/login {email, password, deviceInfo}
RL -> RL : tryAcquire("auth.login", clientIp) (20 lần / phút)
break Vượt hạn mức theo IP (1a)
  RL --> UI : 429 TOO_MANY_REQUESTS, Retry-After
end
RL -> C --++ : login(LoginRequest, ip)
C -> S ++ : login(request, ip)
S -> G ++ : assertNotLocked(email)
G -> G : RateLimiter.check("auth.login-failures", email)\n(5 lần sai / 15 phút)
break Email đang bị khoá tạm (2b)
  G --> C : 429 LOGIN_TEMPORARILY_LOCKED, Retry-After
  C --> UI : 429 LOGIN_TEMPORARILY_LOCKED
  UI --> U : "Đăng nhập sai quá nhiều lần, thử lại sau"
end
G --> S --
S -> USR ++ : findByEmailAndDeletedAtIsNull(email)
USR -> DB ++ : SELECT … FROM users WHERE email = ?
DB --> USR --
USR --> S -- : Optional<User>
S -> CV ++ : matches(user?, password)
CV -> CV : BCrypt.matches(password, hash)\n(dùng hash giả khi không có user → thời gian phản hồi như nhau)
CV --> S -- : true / false
break Sai email hoặc mật khẩu (2a)
  S -> G : recordFailure(email)
  S -> AUD : record(USER_LOGIN_FAILED)
  S --> C : 401 INVALID_CREDENTIALS
  C --> UI : 401 INVALID_CREDENTIALS
  UI --> U : "Email hoặc mật khẩu không đúng"
end
break Tài khoản bị khoá (3a)
  S --> C : 401 ACCOUNT_INACTIVE
end
opt Người dùng thuộc nhà hàng
  S -> RES ++ : findById(restaurantId)
  RES -> DB ++ : SELECT status FROM restaurants
  DB --> RES --
  RES --> S --
  break Nhà hàng không ACTIVE (3b)
    S --> C : 401 RESTAURANT_INACTIVE
    UI <-- C : 401
    UI --> U : "Nhà hàng đang bị tạm ngưng"
  end
end
S -> G : recordSuccess(email) (xoá bộ đếm sai)
S -> PS ++ : getEffectivePermissionCodes(userId)
PS -> PERM ++ : quyền của vai trò ∪ GRANT − DENY (chỉ quyền is_active)
PERM -> DB ++ : SELECT role_permissions, user_permissions, permissions
DB --> PERM --
PERM --> PS --
PS --> S -- : Set<String> permissions
group Giao dịch CSDL
  S -> USR : lastLoginAt = now
  S -> TOK ++ : issueTokenPair(user, role, permissions, deviceInfo, ip)
  TOK -> TOK : tạo access token JWT (userId, restaurantId, role, permissions)
  TOK -> DB : INSERT INTO auth_refresh_tokens (lưu hash)
  TOK --> S -- : AuthResponse
  S -> AUD : record(USER_LOGGED_IN)
end
S --> C -- : AuthResponse
C -> C : ghi refresh token vào cookie HttpOnly
C --> UI -- : 200 OK {accessToken, user} + Set-Cookie
UI -> UI : lưu access token trong bộ nhớ
UI --> U -- : Điều hướng theo vai trò\n(Admin → trang quản trị; nhân viên → POS / bếp)
@enduml
```

---

## SD02b – Làm mới phiên đăng nhập (UC02, luồng mở rộng A1)

```plantuml
@startuml SD02b_LamMoiPhien
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD02b – Làm mới phiên đăng nhập bằng refresh token (UC02 – A1)

box "Frontend" #F7F7F7
  boundary "Giao diện\n(HTTP interceptor)" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "RequestRateLimitFilter" as RL
  control "AuthController" as C
  control "AuthenticationService" as S
  control "RefreshTokenService" as RTS
  control "PermissionService" as PS
  control "AuthTokenService" as TOK
  entity "AuthRefreshToken" as ART
  entity "User" as USR
  entity "Restaurant" as RES
end box
database "PostgreSQL" as DB

UI -> UI : API trả 401 vì access token hết hạn
UI -> RL ++ : POST /api/v1/auth/refresh\nCookie: refresh_token
RL -> RL : tryAcquire("auth.refresh", clientIp) (60 lần / phút)
break Vượt hạn mức
  RL --> UI : 429 TOO_MANY_REQUESTS
end
RL -> C --++ : refresh(cookie, ip)
C -> S ++ : refresh(RefreshRequest, ip)
group Giao dịch CSDL
  S -> RTS ++ : requireUsableForRotation(rawToken)
  RTS -> ART ++ : findByTokenHashForUpdate(sha256(rawToken))
  ART -> DB ++ : SELECT … FOR UPDATE
  DB --> ART --
  ART --> RTS --
  break Không tồn tại / hết hạn / đã thu hồi
    RTS --> C : 401 INVALID_REFRESH_TOKEN
    C --> UI : 401 + xoá cookie
    UI -> UI : chuyển về màn hình đăng nhập
  end
  RTS --> S -- : AuthRefreshToken
  S -> USR ++ : findById(userId)
  USR --> S --
  S -> RES ++ : findById(restaurantId)
  RES --> S --
  break Tài khoản bị khoá hoặc nhà hàng không ACTIVE
    S --> C : 401 INVALID_REFRESH_TOKEN
  end
  S -> RTS : revoke(oldToken, reason = REFRESH_TOKEN_ROTATED)
  S -> PS ++ : getEffectivePermissionCodes(userId)
  PS --> S -- : permissions mới nhất
  S -> TOK ++ : issueTokenPair(...)
  TOK -> DB : INSERT INTO auth_refresh_tokens
  TOK --> S -- : AuthResponse mới
end
S --> C -- : AuthResponse
C --> UI -- : 200 OK {accessToken} + Set-Cookie (refresh token mới)
UI -> UI : gửi lại request ban đầu với access token mới
@enduml
```

---

## SD03 – Đăng xuất (UC03)

```plantuml
@startuml SD03_DangXuat
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD03 – Đăng xuất (UC03)

box "Frontend" #F7F7F7
  actor "Người dùng nội bộ" as U
  boundary "Giao diện" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "AuthController" as C
  control "AuthenticationService" as S
  control "RefreshTokenService" as RTS
  control "AuditService" as AUD
  entity "AuthRefreshToken" as ART
end box
database "PostgreSQL" as DB

U -> UI ++ : Chọn "Đăng xuất"
UI -> SEC ++ : POST /api/v1/auth/logout\nAuthorization: Bearer + Cookie: refresh_token
ref over SEC : SD00-A (chỉ xác thực JWT)
SEC -> C --++ : logout(currentUser, cookie, ip)
C -> S ++ : logout(userId, refreshToken, ip)
group Giao dịch CSDL
  opt Có refresh token trong cookie
    S -> RTS ++ : revokeOwnedToken(userId, rawToken)
    RTS -> ART ++ : findByTokenHash(sha256(rawToken))
    ART -> DB ++ : SELECT
    DB --> ART --
    alt Token thuộc người dùng và còn hiệu lực
      ART -> DB : UPDATE auth_refresh_tokens SET revoked_at = now
    else Không tồn tại / đã hết hạn
      ART -> ART : bỏ qua (đăng xuất idempotent)
    end
    ART --> RTS --
    RTS --> S --
  end
  S -> AUD : record(USER_LOGGED_OUT)
end
S --> C --
C -> C : xoá cookie refresh_token (Max-Age = 0)
C --> UI -- : 204 No Content
UI -> UI : xoá access token khỏi bộ nhớ, ngắt kết nối /ws
UI --> U -- : Màn hình đăng nhập
@enduml
```

---

## SD04 – Xem thông tin tài khoản & quyền hiệu lực (UC04)

```plantuml
@startuml SD04_ThongTinTaiKhoan
skinparam shadowing false
skinparam responseMessageBelowArrow true
skinparam sequenceMessageAlign left
skinparam maxMessageSize 260
hide footbox
autonumber "<b>0."
title SD04 – Xem thông tin tài khoản & quyền hiệu lực (UC04)

box "Frontend" #F7F7F7
  actor "Người dùng nội bộ" as U
  boundary "Giao diện\n(khung ứng dụng)" as UI
end box
box "Backend XayPOS" #FFFFFF
  control "Security Filter Chain" as SEC
  control "AuthController" as C
  control "AuthenticationService" as S
  control "PermissionService" as PS
  control "SubscriptionController" as SC
  control "EntitlementService" as ENT
  entity "User / Role" as USR
  entity "Restaurant" as RES
  entity "RestaurantSubscription" as SUB
end box
database "PostgreSQL" as DB

U -> UI ++ : Đăng nhập xong / tải lại trang
UI -> SEC ++ : GET /api/v1/auth/me
ref over SEC : SD00-A (ĐK-A)
SEC -> C --++ : me(currentUser)
C -> S ++ : me(userId)
S -> USR ++ : findById(userId) + role
USR -> DB ++ : SELECT users JOIN roles
DB --> USR --
USR --> S --
break Không tìm thấy
  S --> C : 404 USER_NOT_FOUND
end
opt Người dùng thuộc nhà hàng
  S -> RES ++ : findById(restaurantId)
  RES --> S -- : tên, mã, múi giờ, tiền tệ
end
S -> PS ++ : getEffectivePermissionCodes(userId)
PS -> DB ++ : SELECT quyền vai trò, GRANT, DENY
DB --> PS --
PS --> S -- : permissions
S --> C -- : MeResponse{user, role, restaurant, permissions}
C --> UI -- : 200 OK
UI -> SEC ++ : GET /api/v1/me/entitlements
SEC -> SC --++ : entitlements(currentUser)
SC -> ENT ++ : getForRestaurant(restaurantId)
ENT -> SUB ++ : findEffective(restaurantId, now)
SUB -> DB ++ : SELECT … WHERE status = 'ACTIVE'\nAND start_at <= now < end_at
DB --> SUB --
SUB --> ENT --
alt Có gói hiệu lực
  ENT --> SC : CurrentEntitlement{packageCode, endAt, features, maxStaff}
  SC --> UI : 200 OK
  UI -> UI : ẩn / hiện menu theo permissions ∩ features
  UI --> U : Màn hình chính theo vai trò
else Chưa có gói (4a)
  ENT --> SC -- : 403 SUBSCRIPTION_NOT_ACTIVE
  SC --> UI -- : 403 SUBSCRIPTION_NOT_ACTIVE
  alt Vai trò OWNER
    UI --> U : Chuyển tới trang mua gói (SD13)
  else Nhân viên
    UI --> U -- : "Nhà hàng chưa có gói, liên hệ chủ nhà hàng"
  end
end
@enduml
```
