# Xác minh email khi đăng ký (mã OTP 6 số)

Khi bật (`EMAIL_VERIFICATION_ENABLED=true`, mặc định ở prod), nhà hàng và tài khoản OWNER **chỉ được tạo sau khi người đăng ký nhập đúng mã 6 số gửi tới email**. Bước đăng ký đầu luôn trả cùng một phản hồi, dù email đã có tài khoản hay chưa, nên không còn dò được email nào đã đăng ký.

## Luồng

```
1. POST /api/v1/auth/register-restaurant           (CAPTCHA + rate limit như cũ)
   → kiểm tra form + mã nhà hàng, băm mật khẩu, lưu pending_registrations
   → 202 { registrationId, codeExpiresAt, resendAvailableAt }
   → sau khi commit: email mới → mail chứa mã; email đã có tài khoản → mail "bạn đã có tài khoản"
2. POST /api/v1/auth/registrations/{registrationId}/verify   { "code": "123456" }
   → đúng mã → tạo nhà hàng + OWNER → 201 AuthResponse (cookie cho web, JSON cho client khác — như login)
   POST /api/v1/auth/registrations/{registrationId}/resend
   → 202, gửi mã mới; mã cũ hết hiệu lực
```

Khi tắt (`false`, mặc định ở dev/test), bước 1 trả `201` kèm token như trước; hai endpoint `/registrations/...` trả `404` vì không có lượt đăng ký chờ nào.

## Quy tắc

| Quy tắc | Mặc định | Cấu hình |
|---|---|---|
| Mã 6 chữ số, sinh bằng `SecureRandom` | | |
| Chỉ lưu `SHA-256(registrationId:code)`, so khớp thời gian không đổi | | |
| Hạn của mã | 10 phút | `app.auth.email-verification.code-ttl` |
| Sai tối đa mỗi mã, sau đó khoá mã | 5 lần | `max-attempts` |
| Khoảng cách giữa hai lần gửi | 60 giây | `resend-cooldown` |
| Số email tối đa mỗi lượt đăng ký | 5 | `max-sends` |
| Hạn của cả lượt đăng ký | 24 giờ | `registration-ttl` |
| Dọn lượt hết hạn / đã hoàn tất quá 1 ngày | mỗi giờ | `app.jobs.pending-registration-cleanup.*` |
| Rate limit theo IP: verify / resend | 30 lần/10 phút; 10 lần/giờ | `app.auth.rate-limit.registration-verify` / `registration-resend` |

Vì sao không chiếm được tài khoản bằng cách đăng ký trùng email: mỗi lần đăng ký có `registrationId` riêng, giữ trong trình duyệt của người đăng ký; mã chỉ mở được đúng lượt đã sinh ra nó. Kẻ xấu đăng ký bằng email của bạn sẽ không đọc được mã gửi vào hộp thư của bạn, còn mã của bạn không mở được lượt của họ.

## Mã lỗi

| HTTP | `code` | Khi nào |
|---|---|---|
| 202 | — | Bước 1 thành công (cả khi email đã có tài khoản) |
| 400 | `REGISTRATION_CODE_INVALID` | Mã sai, hoặc lượt của email đã có tài khoản |
| 400 | `REGISTRATION_CODE_EXPIRED` | Mã quá hạn, cần gửi lại |
| 400 | `REGISTRATION_CODE_LOCKED` | Sai quá số lần, cần gửi lại |
| 404 | `REGISTRATION_NOT_FOUND` | Lượt không tồn tại, quá 24 giờ hoặc đã hoàn tất |
| 429 | `REGISTRATION_RESEND_TOO_SOON` | Gửi lại quá sớm (có `Retry-After`) |
| 429 | `REGISTRATION_RESEND_LIMIT` | Đã gửi đủ số email, phải đăng ký lại |
| 409 | `EMAIL_EXISTS` / `RESTAURANT_CODE_EXISTS` | Chỉ ở bước 2, khi email/mã nhà hàng bị lượt khác dùng trong lúc chờ |

## Gửi mail

- Mail được gửi **sau khi** giao dịch commit, trên luồng riêng (`mailDispatchExecutor`), nên SMTP chậm không làm chậm API. Gửi lỗi chỉ ghi log `ERROR` (không có mã); người dùng bấm “Gửi lại mã”.
- `MAIL_ENABLED=false` (chỉ ngoài profile `prod`): mã được in ra log `WARN` để dev không cần SMTP. Ở prod, bật xác minh mà tắt mail thì backend **không khởi động**, không bao giờ in mã ra log.
- Nội dung mail: tiếng Việt, HTML kèm bản text; mã nằm ngay ở tiêu đề.

### Gmail (prod)

1. Bật **Xác minh 2 bước** cho tài khoản Google dùng để gửi.
2. Vào https://myaccount.google.com/apppasswords, tạo **Mật khẩu ứng dụng** (16 ký tự).
3. Trong `deploy/.env` trên VPS:
   ```ini
   MAIL_USERNAME=<địa chỉ gmail>
   MAIL_PASSWORD=<mật khẩu ứng dụng, bỏ dấu cách>
   MAIL_FROM=<cùng địa chỉ gmail>
   ```
   Host `smtp.gmail.com`, cổng `587` (STARTTLS) là mặc định. Gmail giới hạn khoảng 500 người nhận/ngày.
4. Kiểm tra VPS mở được cổng 587: `nc -vz smtp.gmail.com 587`.

### Mailpit (dev)

```powershell
docker compose up -d mailpit
```

Chạy backend với `EMAIL_VERIFICATION_ENABLED=true MAIL_ENABLED=true MAIL_HOST=localhost MAIL_PORT=1025 MAIL_SMTP_AUTH=false MAIL_STARTTLS=false MAIL_FROM=no-reply@xaypos.local`, rồi đọc mail tại http://localhost:8025.

## Cấu hình

| Biến | Mặc định | Ghi chú |
|---|---|---|
| `EMAIL_VERIFICATION_ENABLED` | `false` (prod: `true`) | Chọn Strategy `EmailVerifiedSignupFlow` / `DirectSignupFlow` |
| `MAIL_ENABLED` | `false` (prod: `true`) | `false` → in mã ra log (không dùng được ở prod) |
| `MAIL_HOST` / `MAIL_PORT` | `smtp.gmail.com` / `587` | |
| `MAIL_USERNAME` / `MAIL_PASSWORD` | trống | Gmail + mật khẩu ứng dụng |
| `MAIL_FROM` / `MAIL_FROM_NAME` | trống / `Xây POS` | Thiếu `MAIL_FROM` khi bật mail → không khởi động |
| `MAIL_SMTP_AUTH` / `MAIL_STARTTLS` | `true` / `true` | Đặt `false` khi dùng Mailpit |

Link “đăng nhập” trong mail lấy từ `PUBLIC_MENU_BASE_URL` (origin frontend).

## Thứ tự deploy lần đầu

Web mới hiểu cả `201` lẫn `202`; web cũ chỉ hiểu `201` nên sẽ hỏng nếu backend bật xác minh trước. Đồng thời workflow web dùng compose của backend (CAPTCHA cần backend trước). Vì vậy:

1. Trên VPS, điền `MAIL_*` vào `deploy/.env` và **tạm đặt `EMAIL_VERIFICATION_ENABLED=false`**.
2. Push backend, rồi push web. Đăng ký vẫn đăng nhập ngay như cũ.
3. Đổi `EMAIL_VERIFICATION_ENABLED=true` (hoặc xoá dòng đó), chạy `docker compose up -d backend`.
4. Đăng ký thử bằng một Gmail thật; kiểm tra mail vào hộp thư chính, không rơi vào Spam.

## Frontend

`RegisterPage` gửi form như cũ. Nhận `202` thì chuyển sang `VerifyEmailStep` ngay trên trang (gói đã chọn không mất): ô nhập 6 số (`autocomplete="one-time-code"`), nút “Gửi lại mã” đếm ngược theo `resendAvailableAt`, nút “Sửa thông tin hoặc đổi email” quay lại form đã điền sẵn (cần CAPTCHA mới). Đúng mã thì store đăng nhập và chuyển sang onboarding.

## Code

Backend: `modules/auth/service/PendingRegistrationService`, `VerificationCodes`, `RegistrationMailDispatcher`, `service/signup/*` (Strategy), `application/port/RegistrationMailer`, `entity/PendingRegistration`, `jobs/PendingRegistrationCleanupJob`, `infrastructure/mail/*`, `config/EmailVerificationProperties`, `config/AppMailProperties`, `config/MailDispatchConfig`, migration `V50__create_pending_registrations.sql`. `RestaurantRegistrationService` dùng chung phần tạo tenant cho cả hai luồng.

Web: `features/auth/components/VerifyEmailStep.tsx`, `features/auth/pages/RegisterPage.tsx`, `features/auth/api/authApi.ts`, `features/auth/store/authStore.ts`.
