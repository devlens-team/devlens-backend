package com.devlens.backend.github;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GitHubAppAuthTest {

    static final KeyPair KEYS = generateKeys();
    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");

    @Test
    void signsJwtThatGitHubAccepts() throws Exception {
        GitHubAppAuth auth = new GitHubAppAuth(12345, KEYS.getPrivate(), Clock.fixed(NOW, ZoneOffset.UTC));

        String[] parts = auth.createJwt().split("\\.");

        assertThat(parts).hasSize(3);
        JsonNode header = JsonMapper.shared().readTree(Base64.getUrlDecoder().decode(parts[0]));
        JsonNode payload = JsonMapper.shared().readTree(Base64.getUrlDecoder().decode(parts[1]));
        assertThat(header.get("alg").asString()).isEqualTo("RS256");
        assertThat(payload.get("iss").asString()).isEqualTo("12345");
        assertThat(payload.get("iat").asLong()).isEqualTo(NOW.getEpochSecond() - 60);
        // GitHub 10 dakikadan uzun JWT'yi reddeder.
        assertThat(payload.get("exp").asLong() - NOW.getEpochSecond()).isLessThanOrEqualTo(600);

        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(KEYS.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verifier.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();
    }

    @Test
    void readsPkcs1KeyAsDownloadedFromGitHub() {
        String pem = pem("RSA PRIVATE KEY", pkcs1Of(KEYS.getPrivate().getEncoded()));

        assertThat(GitHubAppAuth.readPrivateKey(pem).getEncoded()).isEqualTo(KEYS.getPrivate().getEncoded());
    }

    @Test
    void readsPkcs8Key() {
        String pem = pem("PRIVATE KEY", KEYS.getPrivate().getEncoded());

        assertThat(GitHubAppAuth.readPrivateKey(pem).getEncoded()).isEqualTo(KEYS.getPrivate().getEncoded());
    }

    @Test
    void rejectsUnknownPem() {
        assertThatThrownBy(() -> GitHubAppAuth.readPrivateKey("-----BEGIN CERTIFICATE-----\nAAAA\n"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }

    /** Java PKCS#8 uretir; GitHub'in verdigi PKCS#1 icindeki son OCTET STRING'dir. */
    static byte[] pkcs1Of(byte[] pkcs8) {
        int[] position = {0};
        readHeader(pkcs8, position);                         // SEQUENCE
        skip(pkcs8, position);                               // version
        skip(pkcs8, position);                               // AlgorithmIdentifier
        int length = readHeader(pkcs8, position);            // OCTET STRING
        return Arrays.copyOfRange(pkcs8, position[0], position[0] + length);
    }

    private static int readHeader(byte[] der, int[] position) {
        position[0]++;
        int first = der[position[0]++] & 0xff;
        if (first < 0x80) {
            return first;
        }
        int length = 0;
        for (int i = 0; i < (first & 0x7f); i++) {
            length = (length << 8) | (der[position[0]++] & 0xff);
        }
        return length;
    }

    private static void skip(byte[] der, int[] position) {
        int length = readHeader(der, position);
        position[0] += length;
    }

    private static KeyPair generateKeys() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
