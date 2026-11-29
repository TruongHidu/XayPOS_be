# Nhóm 1 – Xác thực & tài khoản (UC01–UC04)

## Sơ đồ Use Case

```plantuml
@startuml UC01_XacThuc
left to right direction
skinparam packageStyle rectangle

actor "Khách vãng lai" as Visitor
actor "Người dùng nội bộ" as User
actor "Chủ nhà hàng" as Owner
actor "Nhân viên nhà hàng" as Staff
actor "Quản trị viên hệ thống" as Admin
Owner --|> Staff
Staff --|> User
Admin --|> User

rectangle "Xác thực & tài khoản" {
  usecase "UC01 Đăng ký nhà hàng" as UC01
  usecase "UC02 Đăng nhập" as UC02
  usecase "UC03 Đăng xuất" as UC03
  usecase "UC04 Xem thông tin tài khoản\n& quyền hiệu lực" as UC04
  usecase "Làm mới phiên đăng nhập\n(refresh token)" as UCR
  usecase "Kiểm tra trạng thái\ntài khoản & nhà hàng" as UCK
}

Visitor --> UC01
User --> UC02
User --> UC03
User --> UC04

UC02 ..> UCK : <<include>>
UCR ..> UC02 : <<extend>>
UC01 ..> UC02 : <<extend>>\n(tự đăng nhập sau đăng ký)
@enduml
```

---

## UC01 – Đăng ký nhà hàng

| Thuộc tính | Nội dung |
|---|---|
| **Actor chính** | Khách vãng lai |
| **Mô tả** | Người dùng mới tạo một nhà hàng (tenant) cùng tài khoản Chủ nhà hàng để bắt đầu sử dụng hệ thống. |
| **Tiền điều kiện** | Chưa đăng nhập. |
| **Hậu điều kiện** | Sau khi email được xác minh bằng mã 6 số: tạo nhà hàng trạng thái `ACTIVE`, tài khoản `OWNER` gắn với nhà hàng; trả về access token + refresh token (người dùng được đăng nhập ngay). Nhà hàng **chưa có gói dịch vụ** – phải mua gói (UC13) mới dùng được các chức năng nghiệp vụ. |
| **Kích hoạt** | Người dùng chọn “Đăng ký” trên trang chủ. |

**Luồng chính** (xác minh email bật — mặc định ở prod)
1. Hệ thống hiển thị form đăng ký.
2. Người dùng nhập: mã nhà hàng (2–50 ký tự), tên nhà hàng, tên pháp lý, số điện thoại, địa chỉ, múi giờ, đơn vị tiền tệ (3 ký tự, ví dụ VND), họ tên chủ, email chủ, SĐT chủ, mật khẩu (≥ 8 ký tự).
3. Người dùng hoàn tất bước xác minh CAPTCHA (thường tự động) và nhấn “Đăng ký”.
4. Hệ thống kiểm tra dữ liệu hợp lệ, múi giờ hợp lệ, mã nhà hàng chưa tồn tại. Hệ thống **không** cho biết email đã tồn tại hay chưa.
5. Hệ thống mã hoá mật khẩu, lưu lượt đăng ký chờ xác minh (chưa tạo nhà hàng) và gửi mã 6 số tới email; trả về `202` cùng mã lượt đăng ký.
6. Người dùng nhập mã nhận được trong email.
7. Hệ thống kiểm tra mã, tạo nhà hàng và tài khoản OWNER trong cùng một giao dịch.
8. Hệ thống phát hành access token (JWT) và refresh token (cookie httpOnly), ghi nhật ký.
9. Hệ thống chuyển người dùng tới màn hình chọn gói dịch vụ (onboarding).

Khi tắt xác minh email (`EMAIL_VERIFICATION_ENABLED=false`, dùng khi phát triển), bước 5–7 gộp lại: hệ thống tạo nhà hàng ngay ở bước 4 và trả `201` kèm token như trước.

**Luồng thay thế / ngoại lệ**
- 3a. Cùng một IP gửi quá nhiều yêu cầu đăng ký (mặc định 10 lần/giờ, tính cả yêu cầu lỗi) → `429 TOO_MANY_REQUESTS` kèm `Retry-After`; hệ thống không kiểm tra dữ liệu, không truy cập CSDL.
- 3b. Chưa qua CAPTCHA (Cloudflare Turnstile) → `400 CAPTCHA_REQUIRED`. Token sai, hết hạn hoặc đã dùng → `400 CAPTCHA_INVALID`, người dùng làm lại bước xác minh. Không liên lạc được dịch vụ CAPTCHA → `503 CAPTCHA_UNAVAILABLE`, không tạo tài khoản. Cả ba trường hợp đều không kiểm tra dữ liệu, không truy cập CSDL.
- 4a. Thiếu trường bắt buộc / sai định dạng email → `400 VALIDATION_ERROR`, đánh dấu trường lỗi.
- 4b. Múi giờ không hợp lệ → `400 INVALID_TIMEZONE`.
- 4c. Mã nhà hàng đã tồn tại → `409 RESTAURANT_CODE_EXISTS`, yêu cầu chọn mã khác.
- 4d. Email đã có tài khoản → hệ thống vẫn phản hồi `202` giống hệt bước 5 nhưng không gửi mã, mà gửi email báo “email này đã có tài khoản, hãy đăng nhập”. Mọi mã nhập ở bước 6 đều sai. (Khi tắt xác minh email: `409 EMAIL_EXISTS`.)
- 6a. Mã sai → `400 REGISTRATION_CODE_INVALID`. Sai 5 lần → `400 REGISTRATION_CODE_LOCKED`, phải gửi lại mã.
- 6b. Mã quá 10 phút → `400 REGISTRATION_CODE_EXPIRED`, người dùng bấm “Gửi lại mã”.
- 6c. Gửi lại mã: phải cách lần trước 60 giây (`429 REGISTRATION_RESEND_TOO_SOON` kèm `Retry-After`), tối đa 5 email cho một lượt (`429 REGISTRATION_RESEND_LIMIT`). Mã mới thay thế mã cũ.
- 6d. Lượt đăng ký quá 24 giờ hoặc đã hoàn tất → `404 REGISTRATION_NOT_FOUND`, người dùng đăng ký lại.
- 7a. Trong lúc chờ, email hoặc mã nhà hàng đã bị lượt đăng ký khác dùng → `409 EMAIL_EXISTS` / `409 RESTAURANT_CODE_EXISTS`.

**Quy tắc nghiệp vụ**
- BR01-1: Email là duy nhất trên toàn hệ thống (dùng để đăng nhập).
- BR01-2: Đăng ký không tự tạo gói dùng thử; trạng thái nhà hàng và trạng thái gói là độc lập.
- BR01-3: Tài khoản chủ quán chỉ được tạo sau khi chứng minh sở hữu email. Mã chỉ mở được đúng lượt đăng ký đã sinh ra nó, nên người khác đăng ký trùng email không chiếm được tài khoản.

---

## UC02 – Đăng nhập

| Thuộc tính | Nội dung |
|---|---|
| **Actor chính** | Người dùng nội bộ (Chủ nhà hàng, Quản lý, Phục vụ, Thu ngân, Bếp, Quản trị viên) |
| **Mô tả** | Xác thực người dùng bằng email và mật khẩu để truy cập hệ thống. |
| **Tiền điều kiện** | Đã có tài khoản. |
| **Hậu điều kiện** | Cấp access token (chứa vai trò, quyền hiệu lực, nhà hàng) và refresh token; lưu thời điểm đăng nhập; ghi nhật ký. |

**Luồng chính**
1. Người dùng mở màn hình đăng nhập, nhập email và mật khẩu.
2. Hệ thống tìm tài khoản theo email và so khớp mật khẩu đã mã hoá.
3. Hệ thống kiểm tra tài khoản đang hoạt động; nếu là nhân viên nhà hàng thì kiểm tra nhà hàng `ACTIVE` (include “Kiểm tra trạng thái tài khoản & nhà hàng”).
4. Hệ thống tính **quyền hiệu lực** = quyền của vai trò + quyền cấp riêng − quyền bị chặn.
5. Hệ thống phát hành access token và refresh token (lưu dạng băm, cookie httpOnly).
6. Hệ thống điều hướng theo vai trò: Quản trị viên → trang quản trị; nhân viên → màn hình POS / bếp tương ứng.

**Luồng thay thế / ngoại lệ**
- 1a. Cùng một IP gửi quá nhiều yêu cầu đăng nhập (mặc định 20 lần/phút) → `429 TOO_MANY_REQUESTS` kèm `Retry-After`.
- 2a. Sai email hoặc mật khẩu → `401 INVALID_CREDENTIALS` (không tiết lộ trường nào sai). Thời gian phản hồi như nhau dù email có tồn tại hay không.
- 2b. Một email bị nhập sai mật khẩu quá số lần (mặc định 5 lần/15 phút, từ bất kỳ IP nào) → email bị khoá tạm: mọi lần đăng nhập, kể cả đúng mật khẩu, nhận `429 LOGIN_TEMPORARILY_LOCKED` kèm `Retry-After` cho tới hết cửa sổ. Email không tồn tại cũng bị khoá y hệt, nên việc bị khoá không tiết lộ email nào đã đăng ký.
- 3a. Tài khoản bị khoá → `401 ACCOUNT_INACTIVE`.
- 3b. Nhà hàng không ở trạng thái `ACTIVE` (bị quản trị viên khoá/tạm ngưng) → `401`, thông báo nhà hàng đang bị khoá.
- A1 (extend – Làm mới phiên): khi access token hết hạn, client gửi refresh token; hệ thống kiểm tra token còn hiệu lực, chưa bị thu hồi, tài khoản/nhà hàng còn hoạt động → **xoay vòng** (thu hồi token cũ, cấp cặp token mới). Token không hợp lệ → `401 INVALID_REFRESH_TOKEN`, buộc đăng nhập lại.

**Quy tắc nghiệp vụ**
- BR02-1: Quyền thay đổi chỉ có hiệu lực sau khi đăng nhập lại hoặc làm mới phiên.
- BR02-2: Khoá tài khoản / cấp mật khẩu tạm sẽ thu hồi toàn bộ refresh token của người đó.
- BR02-3: Đăng nhập thành công xoá bộ đếm số lần sai mật khẩu của email đó. Làm mới phiên bị giới hạn 60 lần/phút mỗi IP (xem `docs/auth-rate-limit.md`).

---

## UC03 – Đăng xuất

| Thuộc tính | Nội dung |
|---|---|
| **Actor chính** | Người dùng nội bộ |
| **Mô tả** | Kết thúc phiên làm việc trên thiết bị hiện tại. |
| **Tiền điều kiện** | Đang đăng nhập. |
| **Hậu điều kiện** | Refresh token hiện tại bị thu hồi, cookie bị xoá; ghi nhật ký đăng xuất. |

**Luồng chính**
1. Người dùng chọn “Đăng xuất”.
2. Hệ thống thu hồi refresh token của phiên hiện tại và xoá cookie.
3. Client xoá access token, quay về màn hình đăng nhập.

**Luồng thay thế / ngoại lệ**
- 2a. Refresh token đã hết hạn / không tồn tại → hệ thống vẫn trả thành công (đăng xuất là idempotent).

---

## UC04 – Xem thông tin tài khoản & quyền hiệu lực

| Thuộc tính | Nội dung |
|---|---|
| **Actor chính** | Người dùng nội bộ |
| **Mô tả** | Lấy thông tin người dùng đang đăng nhập, vai trò, danh sách quyền và danh sách tính năng của gói đang hiệu lực để giao diện hiển thị đúng menu. |
| **Tiền điều kiện** | ĐK-A. |
| **Hậu điều kiện** | Không thay đổi dữ liệu. |

**Luồng chính**
1. Sau khi đăng nhập (hoặc tải lại trang), client yêu cầu thông tin tài khoản.
2. Hệ thống trả về: họ tên, email, vai trò, nhà hàng, danh sách quyền hiệu lực.
3. Client yêu cầu danh sách quyền lợi gói (entitlements).
4. Hệ thống trả về gói đang hiệu lực, danh sách tính năng và giới hạn (ví dụ số nhân viên tối đa).
5. Client ẩn/hiện các chức năng tương ứng.

**Luồng thay thế / ngoại lệ**
- 4a. Nhà hàng chưa có gói hiệu lực → `403 SUBSCRIPTION_NOT_ACTIVE`; giao diện chuyển chủ nhà hàng tới trang mua gói, nhân viên nhận thông báo liên hệ chủ nhà hàng.
