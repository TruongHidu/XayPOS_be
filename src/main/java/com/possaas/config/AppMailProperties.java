package com.possaas.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Outgoing e-mail. SMTP itself is configured under {@code spring.mail.*}; this says whether to use it and who the
 * mails come from.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.mail")
public class AppMailProperties {
    /** false outside production: mails are written to the log instead of sent (never in the prod profile). */
    private boolean enabled = false;
    /** Sender address; with Gmail it must be the account itself or one of its verified aliases. */
    private String from;
    private String fromName = "Xây POS";
    /** Frontend origin used for links in mails (e.g. the login page). */
    private String appUrl = "http://localhost:3000";
}
