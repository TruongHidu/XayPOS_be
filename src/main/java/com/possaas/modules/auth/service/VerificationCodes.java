package com.possaas.modules.auth.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 6-digit e-mail codes. Only a digest bound to the sign-up id is stored, so a code works for that sign-up alone
 * and a leaked table does not reveal codes directly.
 */
@Component
public class VerificationCodes {
    static final int DIGITS = 6;
    private static final int BOUND = 1_000_000;

    private final SecureRandom random = new SecureRandom();

    public String generate() {
        return String.format("%0" + DIGITS + "d", random.nextInt(BOUND));
    }

    public String hash(UUID registrationId, String code) {
        return HexFormat.of().formatHex(digest(registrationId + ":" + code));
    }

    /** Constant-time comparison; false when no code was ever issued ({@code expectedHash} null). */
    public boolean matches(UUID registrationId, String code, String expectedHash) {
        byte[] presented = digest(registrationId + ":" + (code == null ? "" : code));
        if (expectedHash == null) return false;
        return MessageDigest.isEqual(presented, HexFormat.of().parseHex(expectedHash));
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
