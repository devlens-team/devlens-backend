package com.devlens.backend.ai;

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
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** Gercek HTTP uzerinden, AI servisi yerine kucuk bir test sunucusuyla. */
class AiClientTest {

    private static final String OK_BODY = """
            {"head_sha":"abcdef1","findings":[{"id":"f-001","file":"app/db.py","line_start":42,"line_end":43,
            "category":"sql_injection","severity":"high","title":"t","explanation":"e","evidence":"q",
            "confidence":0.8}],"skipped_files":[],"model":"fake","provider":"gemini","prompt_version":"review_v1",
            "usage":{"input_tokens":1,"output_tokens":2,"latency_ms":3}}
            """;

    private record Reply(int status, String body, long delayMillis) {
        Reply(int status, String body) {
            this(status, body, 0);
        }
    }

    private record Received(String body, String upgradeHeader, String path) {
    }

    private final Queue<Reply> replies = new ArrayDeque<>();
    private final List<Received> received = new ArrayList<>();
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Reply reply;
            synchronized (replies) {
                received.add(new Received(body, exchange.getRequestHeaders().getFirst("Upgrade"),
                        exchange.getRequestURI().getPath()));
                reply = replies.size() > 1 ? replies.poll() : replies.peek();
            }
            try {
                Thread.sleep(reply.delayMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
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
    void sendsContractJsonOverHttp11AndReadsResponse() {
        replies.add(new Reply(200, OK_BODY));

        AiContract.AnalyzeResponse response = client(Duration.ofSeconds(5)).analyze(request());

        assertThat(response.headSha()).isEqualTo("abcdef1");
        assertThat(response.findings()).singleElement()
                .satisfies(finding -> assertThat(finding.lineStart()).isEqualTo(42));
        assertThat(response.usage().latencyMs()).isEqualTo(3);

        Received sent = received.getFirst();
        assertThat(sent.path()).isEqualTo("/v1/analyze");
        assertThat(sent.upgradeHeader()).isNull();
        JsonNode json = JsonMapper.shared().readTree(sent.body());
        assertThat(json.propertyNames()).containsExactlyInAnyOrder(
                "repo", "pr_number", "head_sha", "files", "context_level", "provider", "prompt_version");
        // null olan istege bagli alanlar hic gonderilmez
        assertThat(json.get("files").get(0).propertyNames())
                .containsExactlyInAnyOrder("path", "status", "patch", "language");
    }

    @Test
    void readsModelList() {
        replies.add(new Reply(200, """
                {"provider":"gemini","default":"gemini-2.5-flash","models":["gemini-2.5-flash","gemini-2.5-pro"],
                "fake":false}
                """));

        AiContract.ModelList list = client(Duration.ofSeconds(5)).listModels();

        assertThat(list.defaultModel()).isEqualTo("gemini-2.5-flash");
        assertThat(list.models()).containsExactly("gemini-2.5-flash", "gemini-2.5-pro");
        assertThat(list.fake()).isFalse();
        assertThat(received.getFirst().path()).isEqualTo("/v1/models");
    }

    @Test
    void retriesRetryableErrorThenSucceeds() {
        replies.add(new Reply(429, error("rate_limited", true)));
        replies.add(new Reply(200, OK_BODY));

        assertThat(client(Duration.ofSeconds(5)).analyze(request()).model()).isEqualTo("fake");
        assertThat(received).hasSize(2);
    }

    @Test
    void givesUpAfterMaxAttempts() {
        replies.add(new Reply(503, error("model_error", true)));

        AiServiceException failure = failureOf(client(Duration.ofSeconds(5)));

        assertThat(failure.getCode()).isEqualTo("model_error");
        assertThat(received).hasSize(3);
    }

    @Test
    void doesNotRetryNonRetryableError() {
        replies.add(new Reply(501, error("model_error", false)));

        AiServiceException failure = failureOf(client(Duration.ofSeconds(5)));

        assertThat(failure.getCode()).isEqualTo("model_error");
        assertThat(failure.getMessage()).isEqualTo("hata mesaji");
        assertThat(received).hasSize(1);
    }

    @Test
    void handlesErrorBodyOutsideContract() {
        replies.add(new Reply(502, "<html>bad gateway</html>"));

        AiServiceException failure = failureOf(client(Duration.ofSeconds(5)));

        assertThat(failure.getCode()).isEqualTo("internal");
        assertThat(failure.isRetryable()).isTrue();
    }

    @Test
    void reportsUnreadableResponse() {
        replies.add(new Reply(200, "bu json degil"));

        AiServiceException failure = failureOf(client(Duration.ofSeconds(5)));

        assertThat(failure.getCode()).isEqualTo("invalid_response");
        assertThat(received).hasSize(1);
    }

    @Test
    void reportsTimeout() {
        replies.add(new Reply(200, OK_BODY, 800));

        assertThat(failureOf(client(Duration.ofMillis(150))).getCode()).isEqualTo("timeout");
    }

    @Test
    void reportsUnreachableService() {
        AiClient client = client(Duration.ofSeconds(5));
        server.stop(0);

        assertThat(failureOf(client).getCode()).isEqualTo("unreachable");
    }

    private AiClient client(Duration readTimeout) {
        URI baseUrl = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        return AiClient.create(RestClient.builder(), new AiProperties(baseUrl, "gemini", "review_v1",
                Duration.ofSeconds(2), readTimeout, 3, Duration.ofMillis(1), "patch_v1"));
    }

    private static AiServiceException failureOf(AiClient client) {
        return catchThrowableOfType(AiServiceException.class, () -> client.analyze(request()));
    }

    private static AiContract.AnalyzeRequest request() {
        return new AiContract.AnalyzeRequest("o/r", 1, "abcdef1",
                List.of(new AiContract.DiffFile("app/db.py", null, "modified", "@@ -1 +1 @@\n-a\n+b",
                        "python", null)),
                "diff", "gemini", "review_v1", null);
    }

    private static String error(String code, boolean retryable) {
        return """
                {"error":{"code":"%s","message":"hata mesaji","retryable":%s}}
                """.formatted(code, retryable);
    }
}
