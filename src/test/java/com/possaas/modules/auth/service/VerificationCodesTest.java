package com.possaas.modules.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class VerificationCodesTest {
    private final VerificationCodes codes = new VerificationCodes();

    @Test
    void codesAreAlwaysSixDigits() {
        for (int i = 0; i < 1_000; i++) assertThat(codes.generate()).matches("\\d{6}");
    }

    @Test
    void aCodeMatchesOnlyTheRegistrationItWasIssuedFor() {
        UUID mine = UUID.randomUUID();
        String hash = codes.hash(mine, "123456");

        assertThat(hash).hasSize(64).isEqualTo(codes.hash(mine, "123456"));
        assertThat(codes.matches(mine, "123456", hash)).isTrue();
        assertThat(codes.matches(mine, "123457", hash)).isFalse();
        assertThat(codes.matches(UUID.randomUUID(), "123456", hash)).isFalse();
    }

    @Test
    void nothingMatchesWhenNoCodeWasIssued() {
        assertThat(codes.matches(UUID.randomUUID(), "123456", null)).isFalse();
        assertThat(codes.matches(UUID.randomUUID(), null, null)).isFalse();
    }
}
