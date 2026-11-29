package com.devlens.backend.github;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

/**
 * GitHub App kimligi. App'in private key'i ile kisa omurlu bir JWT imzalar; bu JWT yalnizca
 * GitHub'dan installation token istemek icin kullanilir (bkz. GitHubClient).
 *
 * <p>GitHub'in indirdigi .pem dosyasi PKCS#1 ("BEGIN RSA PRIVATE KEY") bicimindedir; Java yalnizca
 * PKCS#8 okudugu icin anahtar ek kutuphane olmadan PKCS#8'e sarilir.
 */
public final class GitHubAppAuth {

    /** GitHub en fazla 10 dakika kabul eder; saat farkina karsi pay birakilir. */
    static final Duration JWT_LIFETIME = Duration.ofMinutes(9);
    static final Duration CLOCK_SKEW = Duration.ofSeconds(60);

    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();
    private static final String HEADER = BASE64_URL.encodeToString(
            "{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));

    private final long appId;
    private final PrivateKey privateKey;
    private final Clock clock;

    GitHubAppAuth(long appId, PrivateKey privateKey, Clock clock) {
        this.appId = appId;
        this.privateKey = privateKey;
        this.clock = clock;
    }

    /** App ayarlanmamissa null; ayarlanmis ama anahtar okunamiyorsa uygulama acilmaz. */
    static GitHubAppAuth fromProperties(GitHubProperties properties, Clock clock) {
        if (!properties.hasApp()) {
            return null;
        }
        Path path = Path.of(properties.appPrivateKeyPath().strip());
        String pem;
        try {
            pem = Files.readString(path, StandardCharsets.US_ASCII);
        } catch (IOException e) {
            throw new UncheckedIOException("GITHUB_APP_PRIVATE_KEY_PATH okunamadi: " + path, e);
        }
        return new GitHubAppAuth(properties.appId(), readPrivateKey(pem), clock);
    }

    long appId() {
        return appId;
    }

    /** iat geriye alinir: GitHub'in saati bizimkinden geride olabilir. */
    String createJwt() {
        Instant now = clock.instant();
        String payload = "{\"iat\":" + now.minus(CLOCK_SKEW).getEpochSecond()
                + ",\"exp\":" + now.plus(JWT_LIFETIME).getEpochSecond()
                + ",\"iss\":\"" + appId + "\"}";
        String signingInput = HEADER + "." + BASE64_URL.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(privateKey);
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + BASE64_URL.encodeToString(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("GitHub App JWT imzalanamadi", e);
        }
    }

    static PrivateKey readPrivateKey(String pem) {
        boolean pkcs1 = pem.contains("BEGIN RSA PRIVATE KEY");
        if (!pkcs1 && !pem.contains("BEGIN PRIVATE KEY")) {
            throw new IllegalArgumentException("Private key PEM bicimi taninmadi");
        }
        String base64 = pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
        byte[] der = Base64.getDecoder().decode(base64);
        try {
            return KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(pkcs1 ? pkcs1ToPkcs8(der) : der));
        } catch (GeneralSecurityException e) {
            // Hata mesajina anahtar icerigi yazilmaz.
            throw new IllegalArgumentException("Private key okunamadi", e);
        }
    }

    /** PrivateKeyInfo ::= SEQUENCE { version 0, AlgorithmIdentifier rsaEncryption, OCTET STRING pkcs1 } */
    static byte[] pkcs1ToPkcs8(byte[] pkcs1) {
        byte[] version = {0x02, 0x01, 0x00};
        byte[] rsaAlgorithm = {0x30, 0x0d, 0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7,
                0x0d, 0x01, 0x01, 0x01, 0x05, 0x00};
        return der(0x30, concat(version, rsaAlgorithm, der(0x04, pkcs1)));
    }

    private static byte[] der(int tag, byte[] content) {
        byte[] length = derLength(content.length);
        byte[] out = new byte[1 + length.length + content.length];
        out[0] = (byte) tag;
        System.arraycopy(length, 0, out, 1, length.length);
        System.arraycopy(content, 0, out, 1 + length.length, content.length);
        return out;
    }

    private static byte[] derLength(int length) {
        if (length < 0x80) {
            return new byte[] {(byte) length};
        }
        int bytes = length > 0xffff ? 3 : length > 0xff ? 2 : 1;
        byte[] out = new byte[bytes + 1];
        out[0] = (byte) (0x80 | bytes);
        for (int i = bytes; i > 0; i--) {
            out[i] = (byte) length;
            length >>>= 8;
        }
        return out;
    }

    private static byte[] concat(byte[]... parts) {
        int size = 0;
        for (byte[] part : parts) {
            size += part.length;
        }
        byte[] out = new byte[size];
        int offset = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, out, offset, part.length);
            offset += part.length;
        }
        return out;
    }
}
