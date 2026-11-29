package com.possaas.infrastructure.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.possaas.config.AppMailProperties;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.time.Duration;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.javamail.JavaMailSender;

class SmtpRegistrationMailerTest {
    private final JavaMailSender sender = mock(JavaMailSender.class);
    private final AppMailProperties settings = new AppMailProperties();
    private SmtpRegistrationMailer mailer;

    @BeforeEach
    void setup() {
        settings.setEnabled(true);
        settings.setFrom("xaypos.demo@gmail.com");
        settings.setFromName("Xây POS");
        settings.setAppUrl("https://pos.example.vn/");
        when(sender.createMimeMessage()).thenAnswer(call -> new MimeMessage(Session.getInstance(new Properties())));
        mailer = new SmtpRegistrationMailer(sender, settings);
    }

    @Test
    void theCodeMailGoesToTheOwnerWithTheCodeInSubjectAndBothBodies() throws Exception {
        mailer.sendVerificationCode("owner@example.com", "Chủ <b>Quán</b>", "042917", Duration.ofMinutes(10));

        MimeMessage sent = sent();
        assertThat(((InternetAddress) sent.getAllRecipients()[0]).getAddress()).isEqualTo("owner@example.com");
        InternetAddress from = (InternetAddress) sent.getFrom()[0];
        assertThat(from.getAddress()).isEqualTo("xaypos.demo@gmail.com");
        assertThat(from.getPersonal()).isEqualTo("Xây POS");
        assertThat(sent.getSubject()).isEqualTo("042917 là mã xác minh đăng ký Xây POS");
        assertThat(text(sent, "text/plain")).contains("042917", "10 phút", "Chủ <b>Quán</b>");
        assertThat(text(sent, "text/html")).contains("042917", "Chủ &lt;b&gt;Quán&lt;/b&gt;").doesNotContain("<b>Quán");
    }

    @Test
    void theNoticeForAnExistingAccountLinksToLoginWithoutAnyCode() throws Exception {
        mailer.sendAlreadyRegistered("owner@example.com");

        MimeMessage sent = sent();
        assertThat(sent.getSubject()).isEqualTo("Email của bạn đã có tài khoản Xây POS");
        assertThat(text(sent, "text/plain")).contains("https://pos.example.vn/login", "đã có tài khoản");
        assertThat(text(sent, "text/html")).contains("href=\"https://pos.example.vn/login\"");
    }

    @Test
    void enablingMailWithoutASenderFailsAtStartup() {
        settings.setFrom(" ");
        assertThatThrownBy(() -> new SmtpRegistrationMailer(sender, settings))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("MAIL_FROM");
    }

    private MimeMessage sent() throws Exception {
        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender).send(captor.capture());
        MimeMessage message = captor.getValue();
        // A real JavaMailSender does this before sending; it writes each part's Content-Type header.
        message.saveChanges();
        return message;
    }

    /** The decoded body of the first part with this MIME type. */
    private static String text(Part part, String mimeType) throws Exception {
        // Checked first: an unsaved message without a Content-Type header claims to be text/plain.
        if (part.getContent() instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                String found = text(multipart.getBodyPart(i), mimeType);
                if (found != null) return found;
            }
            return null;
        }
        return part.isMimeType(mimeType) ? (String) part.getContent() : null;
    }
}
