package com.devlens.backend.github;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;

/** application.yml icindeki app.github.* ayarlari. */
@ConfigurationProperties("app.github")
public record GitHubProperties(
        URI apiUrl,
        String token,
        String webhookSecret,
        Duration connectTimeout,
        Duration readTimeout) {

    public boolean hasToken() {
        return token != null && !token.isBlank();
    }

    /** Token ve secret loglara dusmesin. */
    @Override
    public String toString() {
        return "GitHubProperties[apiUrl=" + apiUrl + "]";
    }
}
