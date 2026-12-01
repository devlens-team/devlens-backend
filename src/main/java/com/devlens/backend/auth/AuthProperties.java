package com.devlens.backend.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.List;
import java.util.Objects;

/**
 * GitHub ile giris ayarlari.
 *
 * @param frontendUrl  giristen sonra donulen ve callback adresinin kuruldugu arayuz adresi
 * @param allowedUsers girebilecek GitHub kullanici adlari
 */
@ConfigurationProperties("app.auth")
public record AuthProperties(URI frontendUrl, List<String> allowedUsers, Github github) {

    public AuthProperties {
        allowedUsers = Objects.requireNonNullElse(allowedUsers, List.<String>of()).stream()
                .map(String::strip)
                .filter(user -> !user.isEmpty())
                .toList();
        github = Objects.requireNonNullElse(github, new Github(null, null));
    }

    /** Iki deger de doluysa giris zorunludur. */
    public boolean enabled() {
        return hasText(github.clientId()) && hasText(github.clientSecret());
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public record Github(String clientId, String clientSecret) {

        /** Secret loglara dusmesin. */
        @Override
        public String toString() {
            return "Github[clientId=" + clientId + "]";
        }
    }
}
