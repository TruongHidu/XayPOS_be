package com.possaas.modules.auth.service;

import com.possaas.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

/**
 * A wrong, expired or locked e-mail code. Raised without rolling back, so a wrong attempt is still counted.
 */
public class RegistrationCodeRejectedException extends BusinessException {
    private RegistrationCodeRejectedException(String code, String message) {
        super(HttpStatus.BAD_REQUEST, code, message);
    }

    static RegistrationCodeRejectedException invalid() {
        return new RegistrationCodeRejectedException("REGISTRATION_CODE_INVALID", "The verification code is incorrect.");
    }

    static RegistrationCodeRejectedException expired() {
        return new RegistrationCodeRejectedException("REGISTRATION_CODE_EXPIRED",
            "The verification code has expired. Request a new one.");
    }

    static RegistrationCodeRejectedException locked() {
        return new RegistrationCodeRejectedException("REGISTRATION_CODE_LOCKED",
            "Too many incorrect codes. Request a new one.");
    }
}
