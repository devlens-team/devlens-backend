package com.devlens.backend.github;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InstallationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    private final GitHubClient client = mock(GitHubClient.class);
    private final AtomicReference<Instant> now = new AtomicReference<>(NOW);
    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    };

    @Test
    void withoutAppThereIsNothingToInstall() {
        when(client.hasApp()).thenReturn(false);

        InstallationService.Installations result = new InstallationService(client, clock).current();

        assertThat(result.appConfigured()).isFalse();
        assertThat(result.installUrl()).isNull();
        assertThat(result.repositories()).isEmpty();
    }

    @Test
    void listsRepositoriesSortedAndCachesThemBriefly() {
        when(client.hasApp()).thenReturn(true);
        when(client.getApp()).thenReturn(new GitHubApi.App("devlens-dev", "https://github.com/apps/devlens-dev"));
        when(client.listInstalledRepositories()).thenReturn(List.of(
                new GitHubApi.Repository("takim/zeta", false, "https://github.com/takim/zeta"),
                new GitHubApi.Repository("kisi/Alfa", null, "https://github.com/kisi/Alfa")));
        InstallationService service = new InstallationService(client, clock);

        InstallationService.Installations first = service.current();
        service.current();
        now.set(NOW.plus(InstallationService.CACHE_FOR).plusSeconds(1));
        service.current();

        assertThat(first.installUrl()).isEqualTo("https://github.com/apps/devlens-dev/installations/new");
        assertThat(first.repositories()).extracting(InstallationService.InstalledRepository::fullName)
                .containsExactly("kisi/Alfa", "takim/zeta");
        assertThat(first.error()).isNull();
        verify(client, times(2)).listInstalledRepositories();
        verify(client, times(1)).getApp();
    }

    @Test
    void reportsGitHubFailureWithoutCachingIt() {
        when(client.hasApp()).thenReturn(true);
        when(client.getApp()).thenReturn(new GitHubApi.App("devlens-dev", "https://github.com/apps/devlens-dev"));
        when(client.listInstalledRepositories()).thenThrow(new GitHubException("kapali"))
                .thenReturn(List.of());
        InstallationService service = new InstallationService(client, clock);

        InstallationService.Installations failed = service.current();
        InstallationService.Installations retried = service.current();

        assertThat(failed.error()).isEqualTo("github_error");
        assertThat(failed.installUrl()).endsWith("/installations/new");
        assertThat(retried.error()).isNull();
    }

    @Test
    void jsonUsesTheNamesTheFrontendReads() {
        String json = JsonMapper.builder().build().writeValueAsString(new InstallationService.Installations(
                true, "u", List.of(new InstallationService.InstalledRepository("a/b", true, "h")), null));

        assertThat(json).contains("\"appConfigured\":true", "\"installUrl\":\"u\"", "\"fullName\":\"a/b\"",
                "\"isPrivate\":true", "\"htmlUrl\":\"h\"");
    }
}
