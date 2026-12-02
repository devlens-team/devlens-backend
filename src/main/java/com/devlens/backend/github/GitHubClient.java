package com.devlens.backend.github;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

public class GitHubClient {

    private static final String PULL = "/repos/{owner}/{repo}/pulls/{number}";
    private static final int PAGE_SIZE = 100;
    /** GitHub bir PR icin en fazla 3000 dosya listeler. */
    private static final int MAX_PAGES = 30;
    /** Installation token 1 saat gecerlidir; bitmesine bu kadar kala yenisi alinir. */
    static final Duration TOKEN_REFRESH_MARGIN = Duration.ofMinutes(5);

    private final RestClient restClient;
    private final GitHubProperties properties;
    /** null ise App ayarli degil, kisisel token (varsa) kullanilir. */
    private final GitHubAppAuth appAuth;
    private final Clock clock;

    /** "owner/repo" -> App'in o repodaki kurulum kimligi. */
    private final Map<String, Long> installationIds = new ConcurrentHashMap<>();
    private final Map<Long, InstallationToken> tokens = new ConcurrentHashMap<>();

    private record InstallationToken(String value, Instant expiresAt) {
    }

    private GitHubClient(RestClient restClient, GitHubProperties properties, GitHubAppAuth appAuth, Clock clock) {
        this.restClient = restClient;
        this.properties = properties;
        this.appAuth = appAuth;
        this.clock = clock;
    }

    public static GitHubClient create(RestClient.Builder builder, GitHubProperties properties) {
        Clock clock = Clock.systemUTC();
        return create(builder, properties, GitHubAppAuth.fromProperties(properties, clock), clock);
    }

    static GitHubClient create(RestClient.Builder builder, GitHubProperties properties,
                               GitHubAppAuth appAuth, Clock clock) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());

        builder.baseUrl(properties.apiUrl().toString())
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeader(HttpHeaders.USER_AGENT, "devlens-backend")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28");
        return new GitHubClient(builder.build(), properties, appAuth, clock);
    }

    /** Loglarda hangi kimligin kullanildigini gostermek icin. */
    public String authMode() {
        if (appAuth != null) {
            return "github-app (id " + appAuth.appId() + ")";
        }
        return properties.hasToken() ? "personal-token" : "none";
    }

    public GitHubApi.PullRequest getPullRequest(String repo, int number) {
        RepoName name = RepoName.parse(repo);
        String authorization = authorization(name);
        GitHubApi.PullRequest pullRequest = call("PR bilgisi alinamadi", () -> restClient.get()
                .uri(PULL, name.owner(), name.repo(), number)
                .headers(headers -> setAuthorization(headers, authorization))
                .retrieve()
                .body(GitHubApi.PullRequest.class));
        if (pullRequest == null || pullRequest.head() == null || pullRequest.head().sha() == null) {
            throw new GitHubException("GitHub PR yaniti eksik");
        }
        return pullRequest;
    }

    public List<GitHubApi.ChangedFile> listFiles(String repo, int number) {
        RepoName name = RepoName.parse(repo);
        String authorization = authorization(name);
        List<GitHubApi.ChangedFile> files = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            int current = page;
            List<GitHubApi.ChangedFile> batch = call("PR dosyalari alinamadi", () -> restClient.get()
                    .uri(PULL + "/files?per_page={size}&page={page}",
                            name.owner(), name.repo(), number, PAGE_SIZE, current)
                    .headers(headers -> setAuthorization(headers, authorization))
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<GitHubApi.ChangedFile>>() {
                    }));
            if (batch == null) {
                break;
            }
            files.addAll(batch);
            if (batch.size() < PAGE_SIZE) {
                break;
            }
        }
        return files;
    }

    /** Dosyanin verilen commit'teki ham icerigi. Dosya yoksa 404 durumlu GitHubException. */
    public String getFileContent(String repo, String path, String ref) {
        RepoName name = RepoName.parse(repo);
        // Suslu parantez URI sablonu sanilir; boyle dosya adlari desteklenmez.
        if (path.isBlank() || path.startsWith("/") || path.contains("\\") || path.contains("{") || path.contains("}")
                || java.util.Arrays.asList(path.split("/")).contains("..")) {
            throw new GitHubException("Gecersiz dosya yolu");
        }
        String authorization = authorization(name);
        String content = call("Dosya icerigi alinamadi", () -> restClient.get()
                .uri(uriBuilder -> uriBuilder.path("/repos/{owner}/{repo}/contents/")
                        .path(path)
                        .queryParam("ref", ref)
                        .build(name.owner(), name.repo()))
                .headers(headers -> {
                    setAuthorization(headers, authorization);
                    headers.set(HttpHeaders.ACCEPT, "application/vnd.github.raw+json");
                })
                .retrieve()
                .body(String.class));
        return content == null ? "" : content;
    }

    /** PR'a satir yorumlu bir inceleme yazar ve adresini dondurur. */
    public String createReview(String repo, int number, GitHubApi.Review review) {
        if (appAuth == null && !properties.hasToken()) {
            throw new GitHubException("GitHub App ya da GITHUB_TOKEN tanimli degil, yorum yazilamaz");
        }
        RepoName name = RepoName.parse(repo);
        String authorization = authorization(name);
        GitHubApi.CreatedReview created = call("PR yorumu yazilamadi", () -> restClient.post()
                .uri(PULL + "/reviews", name.owner(), name.repo(), number)
                .headers(headers -> setAuthorization(headers, authorization))
                .contentType(MediaType.APPLICATION_JSON)
                .body(review)
                .retrieve()
                .body(GitHubApi.CreatedReview.class));
        if (created == null || created.htmlUrl() == null) {
            throw new GitHubException("GitHub inceleme yaniti eksik");
        }
        return created.htmlUrl();
    }

    /**
     * Deponun verilen commit'teki zip arsivi. GitHub arsivi gecici bir codeload adresine yonlendirir;
     * o adres kimlik bilgisi tasidigi icin ikinci istege Authorization eklenmez. maxBytes asilirsa durur.
     */
    public byte[] downloadArchive(String repo, String sha, long maxBytes) {
        RepoName name = RepoName.parse(repo);
        if (!sha.matches("[0-9a-f]{7,64}")) {
            throw new GitHubException("Gecersiz commit");
        }
        String authorization = authorization(name);
        ResponseEntity<Void> redirect = call("Arsiv adresi alinamadi", () -> restClient.get()
                .uri("/repos/{owner}/{repo}/zipball/{sha}", name.owner(), name.repo(), sha)
                .headers(headers -> setAuthorization(headers, authorization))
                .retrieve()
                .toBodilessEntity());
        URI location = redirect.getHeaders().getLocation();
        if (location == null || !"https".equals(location.getScheme()) && !location.getHost()
                .equals(properties.apiUrl().getHost())) {
            throw new GitHubException("GitHub arsiv adresi vermedi");
        }
        HttpClient http = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        HttpRequest request = HttpRequest.newBuilder(location)
                .timeout(Duration.ofMinutes(2))
                .header(HttpHeaders.USER_AGENT, "devlens-backend")
                .GET().build();
        try {
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() != 200) {
                    throw new GitHubException("Arsiv indirilemedi (HTTP " + response.statusCode() + ")",
                            response.statusCode(), null);
                }
                byte[] bytes = body.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, maxBytes + 1));
                if (bytes.length > maxBytes) {
                    throw new GitHubException("Arsiv izin verilen boyuttan buyuk");
                }
                return bytes;
            }
        } catch (IOException e) {
            throw new GitHubException("Arsiv indirilemedi (GitHub'a ulasilamadi)", 0, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GitHubException("Arsiv indirme kesildi", 0, e);
        }
    }

    /** Istegin Authorization degeri; kimlik yoksa null. */
    private String authorization(RepoName name) {
        if (appAuth != null) {
            return "Bearer " + installationToken(name);
        }
        return properties.hasToken() ? "Bearer " + properties.token().strip() : null;
    }

    private static void setAuthorization(HttpHeaders headers, String authorization) {
        if (authorization != null) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
    }

    /**
     * App JWT ile repoya ait kurulumu bulur, o kuruluma ozel kisa omurlu token alir.
     * Token yalnizca kullanicinin App'e izin verdigi repolarda gecerlidir.
     */
    private String installationToken(RepoName name) {
        long installationId = installationIds.computeIfAbsent(name.fullName(), key -> findInstallation(name));
        try {
            return tokenFor(installationId);
        } catch (GitHubException e) {
            // App kaldirilip yeniden kurulduysa kurulum kimligi degismistir; sonraki istek yeniden arar.
            installationIds.remove(name.fullName());
            throw e;
        }
    }

    private String tokenFor(long installationId) {
        InstallationToken cached = tokens.get(installationId);
        if (cached != null && clock.instant().isBefore(cached.expiresAt().minus(TOKEN_REFRESH_MARGIN))) {
            return cached.value();
        }
        try {
            InstallationToken fresh = requestToken(installationId);
            tokens.put(installationId, fresh);
            return fresh.value();
        } catch (GitHubException e) {
            tokens.remove(installationId);
            throw e;
        }
    }

    /** GitHub App ayarli mi; degilse kurulum bilgisi verilemez. */
    public boolean hasApp() {
        return appAuth != null;
    }

    /** App'in kendisi (slug, adres). App ayarli olmalidir. */
    public GitHubApi.App getApp() {
        requireApp();
        GitHubApi.App app = call("GitHub App bilgisi alinamadi", () -> restClient.get()
                .uri("/app")
                .headers(headers -> setAuthorization(headers, "Bearer " + appAuth.createJwt()))
                .retrieve()
                .body(GitHubApi.App.class));
        if (app == null || app.slug() == null) {
            throw new GitHubException("GitHub App yaniti eksik");
        }
        return app;
    }

    /** App'in kuruldugu hesaplarin izin verdigi butun repolar. App ayarli olmalidir. */
    public List<GitHubApi.Repository> listInstalledRepositories() {
        requireApp();
        List<GitHubApi.Installation> installations = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            int current = page;
            List<GitHubApi.Installation> batch = call("GitHub App kurulumlari alinamadi", () -> restClient.get()
                    .uri("/app/installations?per_page={size}&page={page}", PAGE_SIZE, current)
                    .headers(headers -> setAuthorization(headers, "Bearer " + appAuth.createJwt()))
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<GitHubApi.Installation>>() {
                    }));
            if (batch == null) {
                break;
            }
            installations.addAll(batch);
            if (batch.size() < PAGE_SIZE) {
                break;
            }
        }

        List<GitHubApi.Repository> repositories = new ArrayList<>();
        for (GitHubApi.Installation installation : installations) {
            if (installation.id() == null) {
                continue;
            }
            String authorization = "Bearer " + tokenFor(installation.id());
            for (int page = 1; page <= MAX_PAGES; page++) {
                int current = page;
                GitHubApi.InstallationRepositories batch = call("Kurulu repolar alinamadi", () -> restClient.get()
                        .uri("/installation/repositories?per_page={size}&page={page}", PAGE_SIZE, current)
                        .headers(headers -> setAuthorization(headers, authorization))
                        .retrieve()
                        .body(GitHubApi.InstallationRepositories.class));
                if (batch == null || batch.repositories() == null) {
                    break;
                }
                repositories.addAll(batch.repositories());
                if (batch.repositories().size() < PAGE_SIZE) {
                    break;
                }
            }
        }
        return repositories;
    }

    private void requireApp() {
        if (appAuth == null) {
            throw new GitHubException("GitHub App ayarli degil");
        }
    }

    private long findInstallation(RepoName name) {
        GitHubApi.Installation installation;
        try {
            installation = call("GitHub App kurulumu bulunamadi", () -> restClient.get()
                    .uri("/repos/{owner}/{repo}/installation", name.owner(), name.repo())
                    .headers(headers -> setAuthorization(headers, "Bearer " + appAuth.createJwt()))
                    .retrieve()
                    .body(GitHubApi.Installation.class));
        } catch (GitHubException e) {
            if (e.getStatus() == 404) {
                throw new GitHubException("DevLens GitHub App bu repoya kurulu degil", 404, e);
            }
            throw e;
        }
        if (installation == null || installation.id() == null) {
            throw new GitHubException("GitHub kurulum yaniti eksik");
        }
        return installation.id();
    }

    private InstallationToken requestToken(long installationId) {
        GitHubApi.AccessToken token = call("Installation token alinamadi", () -> restClient.post()
                .uri("/app/installations/{id}/access_tokens", installationId)
                .headers(headers -> setAuthorization(headers, "Bearer " + appAuth.createJwt()))
                .retrieve()
                .body(GitHubApi.AccessToken.class));
        if (token == null || token.token() == null || token.expiresAt() == null) {
            throw new GitHubException("GitHub token yaniti eksik");
        }
        try {
            return new InstallationToken(token.token(), Instant.parse(token.expiresAt()));
        } catch (DateTimeParseException e) {
            throw new GitHubException("GitHub token yaniti okunamadi");
        }
    }

    private static <T> T call(String failure, Supplier<T> request) {
        try {
            return request.get();
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            throw new GitHubException(failure + " (HTTP " + status + ")", status, e);
        } catch (RestClientException e) {
            throw new GitHubException(failure + " (GitHub'a ulasilamadi veya yanit okunamadi)", 0, e);
        }
    }

    private record RepoName(String owner, String repo) {

        static RepoName parse(String fullName) {
            String[] parts = fullName.split("/", -1);
            if (parts.length != 2 || !valid(parts[0]) || !valid(parts[1])) {
                throw new GitHubException("Gecersiz repo adi");
            }
            return new RepoName(parts[0], parts[1]);
        }

        String fullName() {
            return owner + "/" + repo;
        }

        private static boolean valid(String part) {
            return part.matches("[A-Za-z0-9_.-]+") && !part.equals(".") && !part.equals("..");
        }
    }
}
