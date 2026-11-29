package com.possaas.modules.auth.application.port;

import java.time.Duration;

/** Sends the e-mails of the sign-up verification. Called after the database commit, off the request thread. */
public interface RegistrationMailer {
    void sendVerificationCode(String email, String ownerName, String code, Duration validFor);

    /** Someone signed up with an address that already has an account: tell its owner instead of sending a code. */
    void sendAlreadyRegistered(String email);
}
