package com.devlens.backend.patch;

import com.devlens.backend.ai.AiClient;
import com.devlens.backend.ai.AiContract;
import com.devlens.backend.ai.AiServiceException;
import com.devlens.backend.common.exception.ResourceNotFoundException;
import com.devlens.backend.github.GitHubApi;
import com.devlens.backend.github.GitHubClient;
import com.devlens.backend.github.GitHubException;
import com.devlens.backend.review.dto.AnalysisDetail;
import com.devlens.backend.review.dto.CreateAnalysisRequest;
import com.devlens.backend.review.repository.AnalysisRepository;
import com.devlens.backend.review.service.AnalysisService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Kayitlar gercekten commit edilir; her test kendi analizlerini (ve bagli duzeltmeleri) siler. */
@SpringBootTest
class PatchServiceTest {

    private static final String REPO = "devlens-test/patch";
    private static final String SHA = "a1b2c3d4";
    private static final String FILE = "app/db.py";
    private static final String CONTENT = "def find(name):\n    return db.execute(\"select \" + name)\n";
    private static final String EVIDENCE = "db.execute(\"select \" + name)";

    @Autowired
    private PatchService patchService;

    @Autowired
    private PatchApprovalService approvalService;

    @Autowired
    private AnalysisService analysisService;

    @Autowired
    private AnalysisRepository analyses;

    @MockitoBean
    private AiClient aiClient;

    @MockitoBean
    private GitHubClient gitHub;

    @AfterEach
    void deleteOwnRecords() {
        analyses.findAll().stream()
                .filter(analysis -> REPO.equals(analysis.getRepo()))
                .forEach(analyses::delete);
    }

    @Test
    void readyPatchIsStoredAndBecomesStaleAfterANewCommit() {
        UUID findingId = reviewedFinding(SHA);
        when(gitHub.getFileContent(REPO, FILE, SHA)).thenReturn(CONTENT);
        when(aiClient.patch(any())).thenReturn(patch("ok", List.of(
                new AiContract.Edit(FILE, EVIDENCE, "db.execute(\"select ?\", (name,))"))));

        PatchView started = patchService.generate(findingId);
        assertThat(started.status()).isIn(PatchStatus.RUNNING, PatchStatus.READY);

        PatchView done = awaitDone(findingId);
        assertThat(done.status()).isEqualTo(PatchStatus.READY);
        assertThat(done.sourceSha()).isEqualTo(SHA);
        assertThat(done.stale()).isFalse();
        assertThat(done.edits()).singleElement().satisfies(edit -> assertThat(edit.path()).isEqualTo(FILE));
        assertThat(done.model()).isEqualTo("test-model");
        assertThat(patchService.list()).extracting(PatchView::id).contains(done.id());

        reviewedFinding("ffff0000");

        assertThat(patchService.latestFor(findingId).stale()).isTrue();
    }

    @Test
    void editThatDoesNotMatchTheFileIsDiscarded() {
        UUID findingId = reviewedFinding(SHA);
        when(gitHub.getFileContent(REPO, FILE, SHA)).thenReturn(CONTENT);
        when(aiClient.patch(any())).thenReturn(patch("ok", List.of(
                new AiContract.Edit(FILE, "not in the file", "x"))));

        patchService.generate(findingId);

        PatchView done = awaitDone(findingId);
        assertThat(done.status()).isEqualTo(PatchStatus.NO_PATCH);
        assertThat(done.reason()).isEqualTo(PatchService.UNUSABLE_REASON);
        assertThat(done.edits()).isEmpty();
    }

    @Test
    void modelWithoutPatchIsRecordedAsNoPatch() {
        UUID findingId = reviewedFinding(SHA);
        when(gitHub.getFileContent(REPO, FILE, SHA)).thenReturn(CONTENT);
        when(aiClient.patch(any())).thenReturn(new AiContract.Patch("f-001", SHA, "no_patch",
                "Needs a design change", List.of(), List.of(), "Explained", "test-model", null));

        patchService.generate(findingId);

        PatchView done = awaitDone(findingId);
        assertThat(done.status()).isEqualTo(PatchStatus.NO_PATCH);
        assertThat(done.reason()).isEqualTo("Needs a design change");
    }

    @Test
    void unreadableFileFailsThePatch() {
        UUID findingId = reviewedFinding(SHA);
        when(gitHub.getFileContent(anyString(), anyString(), anyString()))
                .thenThrow(new GitHubException("Not Found"));

        patchService.generate(findingId);

        PatchView done = awaitDone(findingId);
        assertThat(done.status()).isEqualTo(PatchStatus.FAILED);
        assertThat(done.errorCode()).isEqualTo("github_error");
    }

    @Test
    void aiErrorFailsThePatch() {
        UUID findingId = reviewedFinding(SHA);
        when(gitHub.getFileContent(REPO, FILE, SHA)).thenReturn(CONTENT);
        when(aiClient.patch(any())).thenThrow(new AiServiceException("provider_timeout", "Timed out", true));

        patchService.generate(findingId);

        PatchView done = awaitDone(findingId);
        assertThat(done.status()).isEqualTo(PatchStatus.FAILED);
        assertThat(done.errorCode()).isEqualTo("provider_timeout");
    }

    @Test
    void secondRequestWhileRunningIsRejected() throws InterruptedException {
        UUID findingId = reviewedFinding(SHA);
        CountDownLatch release = new CountDownLatch(1);
        when(gitHub.getFileContent(REPO, FILE, SHA)).thenAnswer(invocation -> {
            release.await(5, TimeUnit.SECONDS);
            return CONTENT;
        });
        when(aiClient.patch(any())).thenReturn(patch("no_patch", List.of()));

        patchService.generate(findingId);
        assertThatThrownBy(() -> patchService.generate(findingId))
                .isInstanceOfSatisfying(PatchRejectedException.class,
                        e -> assertThat(e.getReason()).isEqualTo(PatchRejectedException.Reason.ALREADY_RUNNING));

        release.countDown();
        awaitDone(findingId);
    }

    @Test
    void unknownFindingAndMissingPatchAreNotFound() {
        assertThatThrownBy(() -> patchService.generate(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> patchService.latestFor(reviewedFinding(SHA)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void interruptedPatchIsMarkedFailed() throws InterruptedException {
        UUID findingId = reviewedFinding(SHA);
        CountDownLatch release = new CountDownLatch(1);
        when(gitHub.getFileContent(REPO, FILE, SHA)).thenAnswer(invocation -> {
            release.await(5, TimeUnit.SECONDS);
            throw new GitHubException("late");
        });
        patchService.generate(findingId);

        assertThat(patchService.failInterrupted()).isGreaterThanOrEqualTo(1);
        assertThat(patchService.latestFor(findingId).errorCode()).isEqualTo("interrupted");

        release.countDown();
        Thread.sleep(200);
    }

    @Test
    void appliesChecksEveryEditInOrder() {
        AiContract.Edit good = new AiContract.Edit(FILE, EVIDENCE, "safe()");
        assertThat(PatchService.applies(List.of(good), List.of(), FILE, CONTENT)).isTrue();
        // Ilk edit'ten sonra blok artik bulunmaz.
        assertThat(PatchService.applies(List.of(good, good), List.of(), FILE, CONTENT)).isFalse();
        assertThat(PatchService.applies(List.of(), List.of(), FILE, CONTENT)).isFalse();
        assertThat(PatchService.applies(List.of(new AiContract.Edit("other.py", EVIDENCE, "x")), List.of(),
                FILE, CONTENT)).isFalse();
        assertThat(PatchService.applies(List.of(new AiContract.Edit(FILE, "name", "x")), List.of(),
                FILE, CONTENT)).isFalse();
        assertThat(PatchService.applies(List.of(good),
                List.of(new AiContract.NewFile("tests/test_db.py", "def test(): pass\n")), FILE, CONTENT)).isTrue();
        assertThat(PatchService.applies(List.of(good),
                List.of(new AiContract.NewFile("app/evil.py", "x")), FILE, CONTENT)).isFalse();
        assertThat(PatchService.applies(List.of(good),
                List.of(new AiContract.NewFile("tests/../app/x.py", "x")), FILE, CONTENT)).isFalse();
    }

    @Test
    void approvedPatchIsPostedAsSuggestion() {
        PatchView ready = readyPatch();
        openPullRequest(SHA);
        when(gitHub.listFiles(REPO, 1)).thenReturn(List.of(new GitHubApi.ChangedFile(FILE, null, "added",
                "@@ -0,0 +1,2 @@\n+def find(name):\n+    return " + EVIDENCE, 2)));
        when(gitHub.createReview(eq(REPO), eq(1), any())).thenReturn("https://github.com/review/1");

        PatchView approved = approvalService.approve(ready.id(), "batuhanylmz60");

        assertThat(approved.approvedBy()).isEqualTo("batuhanylmz60");
        assertThat(approved.approvedAt()).isNotNull();
        assertThat(approved.reviewUrl()).isEqualTo("https://github.com/review/1");
        verify(gitHub).createReview(eq(REPO), eq(1), org.mockito.ArgumentMatchers.argThat(review ->
                review.comments().size() == 1 && review.comments().getFirst().body().contains("```suggestion")));

        assertThatThrownBy(() -> approvalService.approve(ready.id(), "batuhanylmz60"))
                .isInstanceOfSatisfying(PatchRejectedException.class,
                        e -> assertThat(e.getReason()).isEqualTo(PatchRejectedException.Reason.ALREADY_APPROVED));
    }

    @Test
    void approvalIsRefusedWhenThePullRequestMovedOn() {
        PatchView ready = readyPatch();
        openPullRequest("ffff0000");

        assertThatThrownBy(() -> approvalService.approve(ready.id(), null))
                .isInstanceOfSatisfying(PatchRejectedException.class,
                        e -> assertThat(e.getReason()).isEqualTo(PatchRejectedException.Reason.STALE));
        verify(gitHub, never()).createReview(anyString(), anyInt(), any());
        assertThat(patchService.latestFor(ready.findingId()).approvedAt()).isNull();
    }

    @Test
    void rejectedLineCommentsFallBackToSummary() {
        PatchView ready = readyPatch();
        openPullRequest(SHA);
        when(gitHub.listFiles(REPO, 1)).thenReturn(List.of());
        when(gitHub.createReview(eq(REPO), eq(1), any())).thenReturn("https://github.com/review/2");

        PatchView approved = approvalService.approve(ready.id(), null);

        assertThat(approved.approvedBy()).isEqualTo(PatchApprovalService.LOCAL_USER);
        verify(gitHub).createReview(eq(REPO), eq(1), org.mockito.ArgumentMatchers.argThat(review ->
                review.comments().isEmpty() && review.body().contains("```diff")));
    }

    @Test
    void onlyReadyPatchCanBeApproved() {
        UUID findingId = reviewedFinding(SHA);
        when(gitHub.getFileContent(anyString(), anyString(), anyString())).thenThrow(new GitHubException("Not Found"));
        patchService.generate(findingId);
        PatchView failed = awaitDone(findingId);

        assertThatThrownBy(() -> approvalService.approve(failed.id(), null))
                .isInstanceOfSatisfying(PatchRejectedException.class,
                        e -> assertThat(e.getReason()).isEqualTo(PatchRejectedException.Reason.NOT_READY));
    }

    private PatchView readyPatch() {
        UUID findingId = reviewedFinding(SHA);
        when(gitHub.getFileContent(REPO, FILE, SHA)).thenReturn(CONTENT);
        when(aiClient.patch(any())).thenReturn(patch("ok", List.of(
                new AiContract.Edit(FILE, EVIDENCE, "db.execute(\"select ?\", (name,))"))));
        patchService.generate(findingId);
        PatchView done = awaitDone(findingId);
        assertThat(done.status()).isEqualTo(PatchStatus.READY);
        return done;
    }

    private void openPullRequest(String headSha) {
        when(gitHub.getPullRequest(REPO, 1)).thenReturn(new GitHubApi.PullRequest("open", false, "Title",
                new GitHubApi.User("someone"), new GitHubApi.Head(headSha, "feature")));
    }

    private UUID reviewedFinding(String sha) {
        when(aiClient.analyze(any())).thenReturn(new AiContract.AnalyzeResponse(sha,
                List.of(new AiContract.Finding("f-001", FILE, 2, 2, "sql_injection", "high",
                        "SQL injection", "User input reaches the query", EVIDENCE, 0.9)),
                List.of(), "test-model", "gemini", "review_v1", new AiContract.Usage(10, 5, 100)));
        AnalysisDetail detail = analysisService.create(new CreateAnalysisRequest(REPO, 1, sha,
                List.of(new CreateAnalysisRequest.File(FILE, null, "added", "@@ -0,0 +1,2 @@\n+def find(name):\n+    " + EVIDENCE, "python", null))));
        return detail.findings().getFirst().id();
    }

    private static AiContract.Patch patch(String status, List<AiContract.Edit> edits) {
        return new AiContract.Patch("f-001", SHA, status, "ok".equals(status) ? null : "No safe fix",
                edits, List.of(), "Uses a parameterized query", "test-model", new AiContract.Usage(20, 10, 300));
    }

    private PatchView awaitDone(UUID findingId) {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            PatchView view = patchService.latestFor(findingId);
            if (view.status() != PatchStatus.RUNNING) {
                return view;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new AssertionError("Patch did not finish in time");
    }
}
