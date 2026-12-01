package com.devlens.backend.github;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * Arayuzun "Connect a repository" karti ve henuz analiz edilmemis repolar icin GitHub App bilgisi.
 *
 * <p>GitHub'a her sayfa acilisinda gidilmesin diye sonuc kisa sure saklanir. App'in adi (slug)
 * degismedigi icin bir kez alinir.
 */
@Slf4j
@Service
public class InstallationService {

    static final Duration CACHE_FOR = Duration.ofSeconds(30);

    /** Repo listesi; isPrivate yalnizca rozet icindir. */
    public record InstalledRepository(String fullName, boolean isPrivate, String htmlUrl) {
    }

    /**
     * appConfigured false: backend GitHub App yerine token ile calisiyor, kurulum adresi yok.
     * error dolu: GitHub'a ulasilamadi; installUrl yine de verilebilir.
     */
    public record Installations(
            boolean appConfigured,
            String installUrl,
            List<InstalledRepository> repositories,
            String error) {
    }

    private final GitHubClient client;
    private final Clock clock;

    private volatile String installUrl;
    private volatile Installations cached;
    private volatile Instant cachedAt = Instant.MIN;

    @Autowired
    public InstallationService(GitHubClient client) {
        this(client, Clock.systemUTC());
    }

    InstallationService(GitHubClient client, Clock clock) {
        this.client = client;
        this.clock = clock;
    }

    public synchronized Installations current() {
        if (!client.hasApp()) {
            return new Installations(false, null, List.of(), null);
        }
        Instant now = clock.instant();
        if (cached != null && now.isBefore(cachedAt.plus(CACHE_FOR))) {
            return cached;
        }
        try {
            if (installUrl == null) {
                installUrl = client.getApp().htmlUrl() + "/installations/new";
            }
            List<InstalledRepository> repositories = client.listInstalledRepositories().stream()
                    .filter(repository -> repository.fullName() != null)
                    .map(repository -> new InstalledRepository(repository.fullName(),
                            Boolean.TRUE.equals(repository.isPrivate()), repository.htmlUrl()))
                    .distinct()
                    .sorted(Comparator.comparing(InstalledRepository::fullName, String.CASE_INSENSITIVE_ORDER))
                    .toList();
            cached = new Installations(true, installUrl, repositories, null);
            cachedAt = now;
            return cached;
        } catch (GitHubException e) {
            log.warn("GitHub App kurulumlari okunamadi: {}", e.getMessage());
            // Hata saklanmaz; bir sonraki istek yeniden dener.
            return new Installations(true, installUrl, List.of(), "github_error");
        }
    }
}
