package com.devlens.backend.github;

import com.devlens.backend.auth.SecurityConfig;
import com.devlens.backend.review.service.PullRequestReviewService;
import com.devlens.backend.review.service.PullRequestReviewService.Submission;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = WebhookController.class,
        properties = {"app.github.webhook-secret=test-secret", "app.auth.github.client-id="})
@Import(SecurityConfig.class)
@EnableConfigurationProperties(GitHubProperties.class)
class WebhookControllerTest {

    private static final String PAYLOAD = """
            {"action":"opened","number":3,"sender":{"login":"x"},
             "pull_request":{"draft":false,"title":"Türkçe başlık","head":{"sha":"abc1234"}},
             "repository":{"full_name":"owner/repo","private":false}}
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PullRequestReviewService reviewService;

    @BeforeEach
    void accept() {
        when(reviewService.submit(any(), anyInt(), any())).thenReturn(Submission.ACCEPTED);
    }

    @Test
    void signedPullRequestIsSubmitted() throws Exception {
        send("pull_request", PAYLOAD)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("accepted"));

        verify(reviewService).submit("owner/repo", 3, "abc1234");
    }

    @Test
    void wrongOrMissingSignatureIsRejected() throws Exception {
        byte[] body = PAYLOAD.getBytes(StandardCharsets.UTF_8);
        for (String signature : new String[]{WebhookSignature.sign("baska-secret", body), "sha256=00", ""}) {
            mockMvc.perform(post("/api/v1/webhooks/github").contentType(MediaType.APPLICATION_JSON)
                            .header("X-GitHub-Event", "pull_request")
                            .header("X-Hub-Signature-256", signature)
                            .content(body))
                    .andExpect(status().isUnauthorized());
        }
        mockMvc.perform(post("/api/v1/webhooks/github").contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "pull_request")
                        .content(body))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(reviewService);
    }

    /** GitHub belgelerindeki ornek: imza hesabi dogru mu? */
    @Test
    void signatureMatchesGitHubExample() {
        byte[] body = "Hello, World!".getBytes(StandardCharsets.UTF_8);

        org.assertj.core.api.Assertions.assertThat(WebhookSignature.sign("It's a Secret to Everybody", body))
                .isEqualTo("sha256=757107ea0eb2509fc211221cce984b8a37570b6d7586c22c46f4379c8b043e17");
    }

    @Test
    void pingIsAnswered() throws Exception {
        send("ping", "{\"zen\":\"x\"}").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("pong"));
    }

    @Test
    void otherEventsActionsAndDraftsAreIgnored() throws Exception {
        send("push", "{}").andExpect(status().isAccepted());
        send("pull_request", PAYLOAD.replace("opened", "closed")).andExpect(status().isAccepted());
        send("pull_request", PAYLOAD.replace("\"draft\":false", "\"draft\":true"))
                .andExpect(jsonPath("$.status").value("draft"));
        verifyNoInteractions(reviewService);
    }

    @Test
    void brokenPayloadIsBadRequest() throws Exception {
        send("pull_request", "{").andExpect(status().isBadRequest());
        send("pull_request", "{\"action\":\"opened\"}").andExpect(status().isBadRequest());
        verifyNoInteractions(reviewService);
    }

    @Test
    void fullQueueAsksGitHubToRetryLater() throws Exception {
        when(reviewService.submit(any(), anyInt(), any())).thenReturn(Submission.BUSY);

        send("pull_request", PAYLOAD).andExpect(status().isServiceUnavailable());
    }

    private ResultActions send(String event, String payload) throws Exception {
        byte[] body = payload.getBytes(StandardCharsets.UTF_8);
        return mockMvc.perform(post("/api/v1/webhooks/github")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-GitHub-Event", event)
                .header("X-Hub-Signature-256", WebhookSignature.sign("test-secret", body))
                .content(body));
    }
}
