package ma.sinistrepro.claims.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.stream.Collectors;
import ma.sinistrepro.claims.exception.InvalidRequestException;

// Helpers of the Idempotency-Key header.
final class Idempotency {

    private static final int MAX_KEY_LENGTH = 100;

    private Idempotency() {
    }

    // The header is optional: a missing or blank key means a normal creation.
    static String normalizeKey(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        String trimmed = key.trim();
        if (trimmed.length() > MAX_KEY_LENGTH) {
            throw new InvalidRequestException("Idempotency-Key must not exceed " + MAX_KEY_LENGTH + " characters");
        }
        return trimmed;
    }

    // SHA-256 of the request fields. 4200, 4200.0 and 4200.00 are the same amount.
    static String fingerprint(Object... fields) {
        String content = Arrays.stream(fields)
                .map(field -> field instanceof BigDecimal amount
                        ? amount.stripTrailingZeros().toPlainString() : String.valueOf(field))
                .map(text -> text.length() + ":" + text)
                .collect(Collectors.joining("|"));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
