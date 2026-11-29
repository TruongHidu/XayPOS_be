package com.possaas.infrastructure.mail;

import com.possaas.config.AppMailProperties;
import com.possaas.modules.auth.application.port.RegistrationMailer;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.io.UnsupportedEncodingException;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/** Sign-up mails over SMTP ({@code spring.mail.*}; Gmail in production), as HTML with a plain-text part. */
@Component
@ConditionalOnProperty(prefix = "app.mail", name = "enabled", havingValue = "true")
public class SmtpRegistrationMailer implements RegistrationMailer {
    private final JavaMailSender sender;
    private final AppMailProperties settings;

    public SmtpRegistrationMailer(JavaMailSender sender, AppMailProperties settings) {
        if (settings.getFrom() == null || settings.getFrom().isBlank()) {
            throw new IllegalStateException("app.mail.enabled=true requires app.mail.from (MAIL_FROM)");
        }
        this.sender = sender;
        this.settings = settings;
    }

    @Override
    public void sendVerificationCode(String email, String ownerName, String code, Duration validFor) {
        String app = settings.getFromName();
        long minutes = Math.max(1, validFor.toMinutes());
        String name = ownerName == null || ownerName.isBlank() ? "bạn" : ownerName;
        String subject = code + " là mã xác minh đăng ký " + app;
        String text = """
            Xin chào %s,

            Mã xác minh đăng ký nhà hàng trên %s của bạn là: %s

            Mã có hiệu lực trong %d phút và chỉ dùng được một lần. Không chia sẻ mã này cho bất kỳ ai.
            Nếu bạn không đăng ký, hãy bỏ qua email này.
            """.formatted(name, app, code, minutes);
        String html = layout("""
            <p>Xin chào %s,</p>
            <p>Mã xác minh đăng ký nhà hàng trên %s của bạn là:</p>
            <p style="font-size:32px;font-weight:700;letter-spacing:8px;margin:24px 0;color:#0b5cad">%s</p>
            <p>Mã có hiệu lực trong <strong>%d phút</strong> và chỉ dùng được một lần.
            Không chia sẻ mã này cho bất kỳ ai.</p>
            <p style="color:#6b7280">Nếu bạn không đăng ký, hãy bỏ qua email này.</p>
            """.formatted(escape(name), escape(app), code, minutes));
        send(email, subject, text, html);
    }

    @Override
    public void sendAlreadyRegistered(String email) {
        String app = settings.getFromName();
        String loginUrl = settings.getAppUrl().replaceAll("/+$", "") + "/login";
        String subject = "Email của bạn đã có tài khoản " + app;
        String text = """
            Xin chào,

            Có người vừa dùng địa chỉ email này để đăng ký nhà hàng mới trên %s, nhưng email này đã có tài khoản.

            Nếu đó là bạn, hãy đăng nhập tại: %s
            Nếu quên mật khẩu, hãy liên hệ quản trị viên hệ thống.
            Nếu không phải bạn, hãy bỏ qua email này. Tài khoản của bạn không bị thay đổi gì.
            """.formatted(app, loginUrl);
        String html = layout("""
            <p>Xin chào,</p>
            <p>Có người vừa dùng địa chỉ email này để đăng ký nhà hàng mới trên %s, nhưng email này
            <strong>đã có tài khoản</strong>.</p>
            <p>Nếu đó là bạn, hãy <a href="%s">đăng nhập tại đây</a>. Nếu quên mật khẩu, hãy liên hệ quản trị viên hệ thống.</p>
            <p style="color:#6b7280">Nếu không phải bạn, hãy bỏ qua email này. Tài khoản của bạn không bị thay đổi gì.</p>
            """.formatted(escape(app), escape(loginUrl)));
        send(email, subject, text, html);
    }

    /** Escapes only markup characters; Vietnamese letters stay readable since the mail is UTF-8. */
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
            throw new IllegalStateException("Could not build the sign-up mail", failure);
        }
    }
}
