package com.devlens.backend.github;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** GitHub yerine kucuk bir test sunucusu. */
class GitHubClientTest {

    private record Received(String method, URI uri, String authorization, String body) {
    }

    private record Reply(int status, String body) {
    }

    private final List<Received> received = new ArrayList<>();
    private Function<URI, Reply> handler = uri -> new Reply(404, "{}");
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI(),
                    exchange.getRequestHeaders().getFirst("Authorization"), body));
            Reply reply = handler.apply(exchange.getRequestURI());
            byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply.status(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void readsPullRequest() {
        handler = uri -> new Reply(200, """
                {"number":7,"state":"open","draft":false,"title":"Başlık","user":{"login":"yazar","id":5},"head":{"sha":"abc1234","ref":"x"},"extra":1}
                """);

        GitHubApi.PullRequest pullRequest = client("tok").getPullRequest("owner/repo", 7);

        assertThat(pullRequest.head().sha()).isEqualTo("abc1234");
        assertThat(pullRequest.head().ref()).isEqualTo("x");
        assertThat(pullRequest.title()).isEqualTo("Başlık");
        assertThat(pullRequest.user().login()).isEqualTo("yazar");
        assertThat(received.getFirst().uri().getPath()).isEqualTo("/repos/owner/repo/pulls/7");
        assertThat(received.getFirst().authorization()).isEqualTo("Bearer tok");
    }

    @Test
    void readsAllFilePages() {
        String fullPage = IntStream.range(0, 100)
                .mapToObj(i -> "{\"filename\":\"f" + i + ".py\",\"status\":\"added\",\"changes\":1}")
                .collect(Collectors.joining(",", "[", "]"));
        handler = uri -> new Reply(200, uri.getQuery().endsWith("page=1") ? fullPage : """
                [{"filename":"b.py","previous_filename":"a.py","status":"renamed","patch":"@@","changes":2}]
                """);

        List<GitHubApi.ChangedFile> files = client("tok").listFiles("owner/repo", 1);

        assertThat(files).hasSize(101);
        assertThat(files.getLast().previousFilename()).isEqualTo("a.py");
        assertThat(received).hasSize(2);
    }

    @Test
    void sendsReviewWithSnakeCaseAndWithoutNulls() {
        handler = uri -> new Reply(200, "{\"html_url\":\"https://github.com/o/r/pull/1#review\"}");
        GitHubApi.Review review = new GitHubApi.Review("abc1234", "COMMENT", "metin",
                List.of(new GitHubApi.ReviewComment("a.py", null, null, 5, "RIGHT", "yorum")));

        String url = client("tok").createReview("owner/repo", 1, review);

        assertThat(url).endsWith("#review");
        JsonNode json = JsonMapper.shared().readTree(received.getFirst().body());
        assertThat(json.propertyNames()).containsExactlyInAnyOrder("commit_id", "event", "body", "comments");
        assertThat(json.get("comments").get(0).propertyNames())
                .containsExactlyInAnyOrder("path", "line", "side", "body");
    }

    @Test
    void reportsHttpStatus() {
        handler = uri -> new Reply(422, "{\"message\":\"Unprocessable\"}");

        GitHubException failure = catchThrowableOfType(GitHubException.class,
                () -> client("tok").getPullRequest("owner/repo", 1));

        assertThat(failure.getStatus()).isEqualTo(422);
        assertThat(failure.getMessage()).doesNotContain("tok");
    }

    @Test
    void doesNotPostWithoutToken() {
        GitHubException failure = catchThrowableOfType(GitHubException.class, () -> client("")
                .createReview("owner/repo", 1, new GitHubApi.Review("a", "COMMENT", "b", List.of())));

        assertThat(failure.getMessage()).contains("GITHUB_TOKEN");
        assertThat(received).isEmpty();
    }

    @Test
    void rejectsRepoNamesThatChangeThePath() {
        for (String repo : List.of("../x", "o/..", "o/r/extra", "o")) {
            assertThat(catchThrowableOfType(GitHubException.class, () -> client("tok").getPullRequest(repo, 1)))
                    .as(repo).isNotNull();
        }
        assertThat(received).isEmpty();
    }

    @Test
    void propertiesDoNotPrintSecrets() {
        assertThat(properties("gizli-token").toString()).doesNotContain("gizli-token", "gizli-secret");
    }

    @Test
    void usesInstallationTokenWhenAppIsConfigured() {
        handler = uri -> switch (uri.getPath()) {
            case "/repos/owner/repo/installation" -> new Reply(200, "{\"id\":42,\"account\":{}}");
            case "/app/installations/42/access_tokens" -> new Reply(201,
                    "{\"token\":\"ghs_kurulum\",\"expires_at\":\"" + NOW.plus(Duration.ofHours(1)) + "\"}");
            default -> new Reply(200, "{\"head\":{\"sha\":\"abc1234\"}}");
        };

        GitHubClient client = appClient(NOW);
        client.getPullRequest("owner/repo", 7);
        client.getPullRequest("owner/repo", 8);

        assertThat(received).extracting(r -> r.uri().getPath()).containsExactly(
                "/repos/owner/repo/installation",
                "/app/installations/42/access_tokens",
                "/repos/owner/repo/pulls/7",
                "/repos/owner/repo/pulls/8");
        // Kurulum ve token istekleri App JWT'si ile, PR istekleri kurulum token'i ile gider.
        assertThat(received.get(0).authorization()).startsWith("Bearer ey");
        assertThat(received.get(1).method()).isEqualTo("POST");
        assertThat(received.get(1).authorization()).startsWith("Bearer ey");
        assertThat(received.get(2).authorization()).isEqualTo("Bearer ghs_kurulum");
        assertThat(received.get(3).authorization()).isEqualTo("Bearer ghs_kurulum");
    }

    @Test
    void renewsInstallationTokenBeforeItExpires() {
        handler = uri -> switch (uri.getPath()) {
            case "/repos/owner/repo/installation" -> new Reply(200, "{\"id\":42}");
            case "/app/installations/42/access_tokens" -> new Reply(201,
                    "{\"token\":\"ghs_kurulum\",\"expires_at\":\"" + NOW.plus(Duration.ofMinutes(4)) + "\"}");
            default -> new Reply(200, "{\"head\":{\"sha\":\"abc1234\"}}");
        };

        GitHubClient client = appClient(NOW);
        client.getPullRequest("owner/repo", 7);
        client.getPullRequest("owner/repo", 7);

        assertThat(received).extracting(r -> r.uri().getPath())
                .filteredOn(path -> path.endsWith("/access_tokens")).hasSize(2);
    }

    @Test
    void explainsWhenAppIsNotInstalled() {
        handler = uri -> new Reply(404, "{\"message\":\"Not Found\"}");

        GitHubException failure = catchThrowableOfType(GitHubException.class,
                () -> appClient(NOW).getPullRequest("owner/repo", 1));

        assertThat(failure.getMessage()).contains("kurulu degil");
        assertThat(failure.getStatus()).isEqualTo(404);
    }

    @Test
    void appTakesPrecedenceOverPersonalToken() {
        assertThat(appClient(NOW).authMode()).startsWith("github-app");
        assertThat(client("tok").authMode()).isEqualTo("personal-token");
        assertThat(client("").authMode()).isEqualTo("none");
    }

    @Test
    void readsAppAndRepositoriesOfEveryInstallation() {
        handler = uri -> switch (uri.getPath()) {
            case "/app" -> new Reply(200,
                    "{\"slug\":\"devlens-dev\",\"html_url\":\"https://github.com/apps/devlens-dev\"}");
            case "/app/installations" -> new Reply(200,
                    "[{\"id\":1,\"account\":{\"login\":\"takim\"}},{\"id\":2,\"account\":{\"login\":\"kisi\"}}]");
            case "/app/installations/1/access_tokens" -> new Reply(201,
                    "{\"token\":\"ghs_bir\",\"expires_at\":\"" + NOW.plus(Duration.ofHours(1)) + "\"}");
            case "/app/installations/2/access_tokens" -> new Reply(201,
                    "{\"token\":\"ghs_iki\",\"expires_at\":\"" + NOW.plus(Duration.ofHours(1)) + "\"}");
            case "/installation/repositories" -> new Reply(200, """
                    {"total_count":1,"repositories":[{"full_name":"takim/a","private":true,"html_url":"https://github.com/takim/a"}]}
                    """);
            default -> new Reply(404, "{}");
        };

        GitHubClient client = appClient(NOW);
        GitHubApi.App app = client.getApp();
        List<GitHubApi.Repository> repositories = client.listInstalledRepositories();

        assertThat(app.slug()).isEqualTo("devlens-dev");
        assertThat(app.htmlUrl()).isEqualTo("https://github.com/apps/devlens-dev");
        assertThat(repositories).hasSize(2);
        assertThat(repositories.getFirst().fullName()).isEqualTo("takim/a");
        assertThat(repositories.getFirst().isPrivate()).isTrue();
        // Her kurulumun repolari kendi token'i ile istenir.
        assertThat(received).filteredOn(r -> r.uri().getPath().equals("/installation/repositories"))
                .extracting(Received::authorization).containsExactly("Bearer ghs_bir", "Bearer ghs_iki");
    }

    @Test
    void refusesInstallationListWithoutApp() {
        assertThat(client("tok").hasApp()).isFalse();
        assertThat(catchThrowableOfType(GitHubException.class, () -> client("tok").listInstalledRepositories()))
                .hasMessageContaining("ayarli degil");
    }

    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");

    private GitHubClient appClient(Instant now) {
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        GitHubAppAuth auth = new GitHubAppAuth(12345, GitHubAppAuthTest.KEYS.getPrivate(), clock);
        return GitHubClient.create(RestClient.builder(), properties("tok"), auth, clock);
    }

    private GitHubClient client(String token) {
        return GitHubClient.create(RestClient.builder(), properties(token));
    }

    private GitHubProperties properties(String token) {
        return new GitHubProperties(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), token,
                "gizli-secret", Duration.ofSeconds(2), Duration.ofSeconds(5), null, null);
    }
}
