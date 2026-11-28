package com.devlens.backend.github;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/** GitHub'in X-Hub-Signature-256 basligi: "sha256=" + HMAC-SHA256(secret, ham govde). */
public final class WebhookSignature {

    private static final String ALGORITHM = "HmacSHA256";

    private WebhookSignature() {
    }

    public static boolean matches(String secret, byte[] body, String header) {
        if (header == null) {
            return false;
        }
        // Sabit zamanli karsilastirma: imza deneme yanilma ile bulunamasin.
        return MessageDigest.isEqual(
                sign(secret, body).getBytes(StandardCharsets.UTF_8),
                header.getBytes(StandardCharsets.UTF_8));
    }

    static String sign(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM));
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC hesaplanamadi", e);
        }
    }
}
