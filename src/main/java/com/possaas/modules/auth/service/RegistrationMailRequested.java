package com.possaas.modules.auth.service;

import java.time.Duration;

/** Published inside the sign-up transaction; RegistrationMailDispatcher sends the mail once it has committed. */
public sealed interface RegistrationMailRequested {
    record VerificationCode(String email, String ownerName, String code, Duration validFor)
            implements RegistrationMailRequested {
        /** Keeps the code out of any log that prints the event. */
        @Override
        public String toString() {
            return "VerificationCode[email=" + email + ", code=******, validFor=" + validFor + "]";
        }
    }

    record AlreadyRegistered(String email) implements RegistrationMailRequested {}
}
