package com.devlens.backend.github;

import com.devlens.backend.review.service.PullRequestReviewService;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.Set;

/**
 * GitHub webhook'u. GitHub hizli yanit bekledigi icin analiz arka planda calisir.
 * Imzasi dogrulanmayan istek islenmez.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class WebhookController {

    private static final Set<String> ANALYZED_ACTIONS =
            Set.of("opened", "reopened", "synchronize", "ready_for_review");

    private final GitHubProperties properties;
    private final PullRequestReviewService reviewService;
    private final JsonMapper jsonMapper;

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Payload(String action, Integer number, PullRequest pullRequest, Repository repository) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PullRequest(Boolean draft, GitHubApi.Head head) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Repository(String fullName) {
    }

    @PostMapping("/api/v1/webhooks/github")
    public ResponseEntity<Map<String, String>> receive(
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
            @RequestHeader(value = "X-GitHub-Event", required = false) String event,
            @RequestBody byte[] body) {

        String secret = properties.webhookSecret();
        if (secret == null || secret.isBlank()) {
            log.warn("Webhook reddedildi: GITHUB_WEBHOOK_SECRET tanimli degil");
            return reply(HttpStatus.SERVICE_UNAVAILABLE, "webhook secret tanimli degil");
        }
        if (!WebhookSignature.matches(secret, body, signature)) {
            log.warn("Webhook reddedildi: imza gecersiz");
            return reply(HttpStatus.UNAUTHORIZED, "imza gecersiz");
        }
        if ("ping".equals(event)) {
            return reply(HttpStatus.OK, "pong");
        }
        if (!"pull_request".equals(event)) {
            log.info("Webhook yok sayildi: olay pull_request degil");
            return reply(HttpStatus.ACCEPTED, "ignored");
        }

        Payload payload;
        try {
            payload = jsonMapper.readValue(body, Payload.class);
        } catch (JacksonException e) {
            return reply(HttpStatus.BAD_REQUEST, "govde okunamadi");
        }
        if (payload.action() == null || !ANALYZED_ACTIONS.contains(payload.action())) {
            return reply(HttpStatus.ACCEPTED, "ignored");
        }
        PullRequest pullRequest = payload.pullRequest();
        if (payload.number() == null || pullRequest == null || pullRequest.head() == null
                || pullRequest.head().sha() == null || payload.repository() == null
                || payload.repository().fullName() == null) {
            return reply(HttpStatus.BAD_REQUEST, "govde eksik");
        }
        if (Boolean.TRUE.equals(pullRequest.draft())) {
            return reply(HttpStatus.ACCEPTED, "draft");
        }

        PullRequestReviewService.Submission submission = reviewService.submit(
                payload.repository().fullName(), payload.number(), pullRequest.head().sha());
        // Repo adi imzali govdeden gelir; yine de log satiri bolunemesin.
        log.info("Webhook: {} PR #{} -> {}", payload.repository().fullName().replaceAll("[\\r\\n]", ""),
                payload.number(), submission);
        return switch (submission) {
            case ACCEPTED -> reply(HttpStatus.ACCEPTED, "accepted");
            case DUPLICATE -> reply(HttpStatus.ACCEPTED, "duplicate");
            case BUSY -> reply(HttpStatus.SERVICE_UNAVAILABLE, "kuyruk dolu");
        };
    }

    private static ResponseEntity<Map<String, String>> reply(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("status", message));
    }
}
