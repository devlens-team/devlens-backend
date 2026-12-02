package com.devlens.backend.validation;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** application.yml icindeki app.sandbox.* ayarlari. */
@ConfigurationProperties("app.sandbox")
public record SandboxProperties(
        String docker,
        String image,
        String memory,
        String cpus,
        int pidsLimit,
        Duration installTimeout,
        Duration testTimeout,
        long maxArchiveBytes,
        int maxLogChars) {

    public SandboxProperties {
        docker = docker == null || docker.isBlank() ? "docker" : docker;
        image = image == null || image.isBlank() ? "devlens-sandbox:1" : image;
        memory = memory == null || memory.isBlank() ? "512m" : memory;
        cpus = cpus == null || cpus.isBlank() ? "1" : cpus;
        pidsLimit = pidsLimit <= 0 ? 256 : pidsLimit;
        installTimeout = installTimeout == null ? Duration.ofMinutes(3) : installTimeout;
        testTimeout = testTimeout == null ? Duration.ofMinutes(2) : testTimeout;
        maxArchiveBytes = maxArchiveBytes <= 0 ? 50L * 1024 * 1024 : maxArchiveBytes;
        maxLogChars = maxLogChars <= 0 ? 20_000 : maxLogChars;
    }
}
