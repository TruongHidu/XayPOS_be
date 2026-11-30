package com.possaas.infrastructure.mail;

import com.possaas.config.AppMailProperties;
import com.possaas.modules.auth.application.port.AccountDeletionMailer;
import com.possaas.modules.auth.entity.AccountDeletionScope;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.io.UnsupportedEncodingException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/** Sends account-deletion schedule and cancellation notices over SMTP. */
@Component
@ConditionalOnProperty(prefix = "app.mail", name = "enabled", havingValue = "true")
public class SmtpAccountDeletionMailer implements AccountDeletionMailer {
    private static final ZoneId DISPLAY_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DISPLAY_FORMAT = DateTimeFormatter.ofPattern("HH:mm 'ngày' dd/MM/yyyy");

    private final JavaMailSender sender;
    private final AppMailProperties settings;

    public SmtpAccountDeletionMailer(JavaMailSender sender, AppMailProperties settings) {
        if (settings.getFrom() == null || settings.getFrom().isBlank()) {
            throw new IllegalStateException("app.mail.enabled=true requires app.mail.from (MAIL_FROM)");
        }
        this.sender = sender;
        this.settings = settings;
    }

    @Override
    public void sendDeletionScheduled(String email, String userName, AccountDeletionScope scope, Instant scheduledPurgeAt) {
        String app = settings.getFromName();
        String name = userName == null || userName.isBlank() ? "bạn" : userName;
        String purgeTime = DISPLAY_FORMAT.format(scheduledPurgeAt.atZone(DISPLAY_ZONE)) + " (GMT+7)";
        String scopeLine = scope == AccountDeletionScope.RESTAURANT_AND_ALL_USERS
            ? "Tài khoản chủ nhà hàng, toàn bộ tài khoản nhân viên và hồ sơ nhà hàng sẽ bị xóa/ẩn danh vĩnh viễn."
            : "Tài khoản cá nhân của bạn sẽ bị xóa/ẩn danh vĩnh viễn.";
        String restoreUrl = settings.getAppUrl().replaceAll("/+$", "") + "/account-deletion";
        String subject = "Xác nhận yêu cầu xóa tài khoản " + app;
        String text = """
            Xin chào %s,

            Chúng tôi đã nhận yêu cầu xóa tài khoản trên %s. Tài khoản của bạn hiện đã được tạm ngưng truy cập.
            %s

            Thời điểm xóa vĩnh viễn dự kiến: %s.
            Nếu bạn đổi ý trước thời điểm trên, hãy mở ứng dụng hoặc truy cập %s và nhập email + mật khẩu để hủy yêu cầu xóa và khôi phục tài khoản.
            """.formatted(name, app, scopeLine, purgeTime, restoreUrl);
        String html = layout("""
            <p>Xin chào %s,</p>
            <p>Chúng tôi đã nhận yêu cầu xóa tài khoản trên <strong>%s</strong>. Tài khoản của bạn hiện đã được tạm ngưng truy cập.</p>
            <p>%s</p>
            <p>Thời điểm xóa vĩnh viễn dự kiến: <strong>%s</strong>.</p>
            <p>Nếu bạn đổi ý trước thời điểm trên, hãy mở ứng dụng hoặc truy cập <a href="%s">trang khôi phục tài khoản</a> và nhập email + mật khẩu để hủy yêu cầu xóa.</p>
            """.formatted(escape(name), escape(app), escape(scopeLine), escape(purgeTime), escape(restoreUrl)));
        send(email, subject, text, html);
    }

    @Override
    public void sendDeletionCancelled(String email, String userName, AccountDeletionScope scope) {
        String app = settings.getFromName();
        String name = userName == null || userName.isBlank() ? "bạn" : userName;
        String loginUrl = settings.getAppUrl().replaceAll("/+$", "") + "/login";
        String subject = "Yêu cầu xóa tài khoản " + app + " đã được hủy";
        String text = """
            Xin chào %s,

            Yêu cầu xóa tài khoản trên %s đã được hủy thành công và tài khoản của bạn đã được khôi phục.
            Bạn có thể đăng nhập lại tại: %s
            """.formatted(name, app, loginUrl);
        String html = layout("""
            <p>Xin chào %s,</p>
            <p>Yêu cầu xóa tài khoản trên <strong>%s</strong> đã được hủy thành công và tài khoản của bạn đã được khôi phục.</p>
            <p>Bạn có thể <a href="%s">đăng nhập lại tại đây</a>.</p>
            """.formatted(escape(name), escape(app), escape(loginUrl)));
        send(email, subject, text, html);
    }

    private static String escape(String value) {
        return HtmlUtils.htmlEscape(value, "UTF-8");
    }

    private String layout(String body) {
        return """
            <!doctype html>
            <html lang="vi"><body style="margin:0;padding:24px;background:#f3f4f6;font-family:Arial,sans-serif;color:#111827">
            <div style="max-width:480px;margin:0 auto;background:#fff;border-radius:8px;padding:24px;line-height:1.5">
            %s
            </div></body></html>
            """.formatted(body);
    }

    private void send(String to, String subject, String text, String html) {
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(settings.getFrom(), settings.getFromName());
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(text, html);
            sender.send(message);
        } catch (MessagingException | UnsupportedEncodingException failure) {
            throw new IllegalStateException("Could not build the account-deletion mail", failure);
        }
    }
}
