package com.devlens.backend.github;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;

/**
 * application.yml icindeki app.github.* ayarlari.
 *
 * <p>Kimlik dogrulama sirasi: GitHub App (appId + appPrivateKeyPath) ayarliysa o kullanilir,
 * yoksa kisisel token, o da yoksa istekler kimliksiz gider (yalnizca public repo okunabilir).
 */
@ConfigurationProperties("app.github")
public record GitHubProperties(
        URI apiUrl,
        String token,
        String webhookSecret,
        Duration connectTimeout,
        Duration readTimeout,
        Long appId,
        String appPrivateKeyPath) {

    public boolean hasToken() {
        return token != null && !token.isBlank();
    }

    public boolean hasApp() {
        return appId != null && appPrivateKeyPath != null && !appPrivateKeyPath.isBlank();
    }

    /** Token, secret ve anahtar yolu loglara dusmesin. */
    @Override
    public String toString() {
        return "GitHubProperties[apiUrl=" + apiUrl + ", appId=" + appId + "]";
    }
}
