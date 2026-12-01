package com.possaas.modules.auth.controller;

import com.possaas.common.ratelimit.RequestRateLimitRule;
import com.possaas.common.ratelimit.RequestRateLimitRules;
import com.possaas.config.AuthRateLimitProperties;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

/**
 * Per-client-address limits for the public {@link AuthController} endpoints. Enforced by the request filter before
 * the body is parsed, so floods are rejected without validation, transactions or database work.
 */
@Component
public class AuthRateLimitRules implements RequestRateLimitRules {
    static final String LOGIN = "/api/v1/auth/login";
    static final String REGISTER = "/api/v1/auth/register-restaurant";
    static final String REFRESH = "/api/v1/auth/refresh";
    static final String REGISTRATION_VERIFY = "/api/v1/auth/registrations/{registrationId}/verify";
    static final String REGISTRATION_RESEND = "/api/v1/auth/registrations/{registrationId}/resend";
    static final String ACCOUNT_DELETION_REQUEST = "/api/v1/auth/me/deletion-request";
    static final String ACCOUNT_DELETION_CANCEL = "/api/v1/auth/account-deletion/cancel";
    static final String CHANGE_PASSWORD = "/api/v1/auth/me/change-password";

    private final List<RequestRateLimitRule> rules;

    public AuthRateLimitRules(AuthRateLimitProperties properties) {
        // Built once so a misconfigured limit fails at startup.
        this.rules = List.of(
            new RequestRateLimitRule(HttpMethod.POST, LOGIN, properties.getLogin().toPolicy("auth.login")),
            new RequestRateLimitRule(HttpMethod.POST, REGISTER, properties.getRegister().toPolicy("auth.register")),
            new RequestRateLimitRule(HttpMethod.POST, REFRESH, properties.getRefresh().toPolicy("auth.refresh")),
            new RequestRateLimitRule(HttpMethod.POST, REGISTRATION_VERIFY,
                properties.getRegistrationVerify().toPolicy("auth.registration-verify")),
            new RequestRateLimitRule(HttpMethod.POST, REGISTRATION_RESEND,
                properties.getRegistrationResend().toPolicy("auth.registration-resend")),
            new RequestRateLimitRule(HttpMethod.POST, ACCOUNT_DELETION_REQUEST,
                properties.getAccountDeletionRequest().toPolicy("auth.account-deletion-request")),
            new RequestRateLimitRule(HttpMethod.POST, ACCOUNT_DELETION_CANCEL,
                properties.getAccountDeletionCancel().toPolicy("auth.account-deletion-cancel")),
            new RequestRateLimitRule(HttpMethod.POST, CHANGE_PASSWORD,
                properties.getChangePassword().toPolicy("auth.change-password"))
        );
    }

    @Override
    public List<RequestRateLimitRule> rules() {
        return rules;
    }
}
