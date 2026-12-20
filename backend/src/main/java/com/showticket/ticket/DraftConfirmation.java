package com.showticket.ticket;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.UUID;

/** 每次预览签发新凭据，数据库仅保存摘要和截止时间。 */
record DraftConfirmation(String token, LocalDateTime expiresAt) {

    static DraftConfirmation issue(LocalDateTime now) {
        return new DraftConfirmation(UUID.randomUUID().toString(), now.plusMinutes(5));
    }

    static boolean valid(String token, String savedHash, LocalDateTime expiresAt, LocalDateTime now) {
        return token != null && savedHash != null && expiresAt != null
                && now.isBefore(expiresAt) && hash(token).equals(savedHash);
    }

    static String hash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
