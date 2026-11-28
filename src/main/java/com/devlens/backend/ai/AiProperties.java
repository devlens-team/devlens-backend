package com.devlens.backend.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;

/** application.yml icindeki app.ai.* ayarlari. */
@ConfigurationProperties("app.ai")
public record AiProperties(
        URI baseUrl,
        String provider,
        String promptVersion,
        Duration connectTimeout,
        Duration readTimeout,
        int maxAttempts,
        Duration retryDelay) {
}
