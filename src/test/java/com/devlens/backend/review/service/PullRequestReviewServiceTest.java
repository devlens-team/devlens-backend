package com.devlens.backend.review.service;

import com.devlens.backend.github.GitHubApi;
import com.devlens.backend.github.GitHubClient;
import com.devlens.backend.github.GitHubException;
import com.devlens.backend.review.dto.AnalysisDetail;
import com.devlens.backend.review.dto.CreateAnalysisRequest;
import com.devlens.backend.review.entity.AnalysisStatus;
import com.devlens.backend.review.entity.PullRequestInfo;
import com.devlens.backend.review.entity.SkippedFile;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PullRequestReviewServiceTest {

    private static final String SHA = "abc1234";
    private static final UUID ID = UUID.randomUUID();
    private static final PullRequestInfo INFO = new PullRequestInfo("Rapor servisi", "yazar", "rapor-dali");

    private final GitHubClient gitHub = mock(GitHubClient.class);
    private final AnalysisService analyses = mock(AnalysisService.class);
    private final PullRequestReviewService service =
            new PullRequestReviewService(gitHub, analyses, new SyncTaskExecutor());

    @Test
    void analyzesAndPostsReview() {
        head(SHA);
        files(new GitHubApi.ChangedFile("app/db.py", null, "modified", "@@ -1 +1 @@\n-a\n+b", 2),
                new GitHubApi.ChangedFile("logo.png", null, "added", null, 0),
                new GitHubApi.ChangedFile("big.json", null, "changed", null, 9000),
                new GitHubApi.ChangedFile("same.py", null, "unchanged", null, 0));
        analysisReturns(AnalysisStatus.COMPLETED);
        when(gitHub.createReview(eq("o/r"), eq(1), any())).thenReturn("https://review");

        service.submit("o/r", 1, SHA);

        ArgumentCaptor<CreateAnalysisRequest> request = ArgumentCaptor.forClass(CreateAnalysisRequest.class);
        verify(analyses).create(request.capture(), eq(INFO), eq(List.of()));
        assertThat(request.getValue().files())
                .extracting(CreateAnalysisRequest.File::path, CreateAnalysisRequest.File::status,
                        CreateAnalysisRequest.File::language, CreateAnalysisRequest.File::truncated)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("app/db.py", "modified", "python", null),
                        org.assertj.core.groups.Tuple.tuple("logo.png", "added", "text", null),
                        org.assertj.core.groups.Tuple.tuple("big.json", "modified", "json", true));
        verify(analyses).markReviewPosted(ID, "https://review");
    }

    @Test
    void skipsOutdatedCommit() {
        head("fff9999");

        service.submit("o/r", 1, SHA);

        verify(gitHub, never()).listFiles(any(), eq(1));
        verify(analyses, never()).create(any(), any(), anyList());
    }

    @Test
    void doesNotPostWhenPullRequestChangesDuringAnalysis() {
        when(gitHub.getPullRequest("o/r", 1)).thenReturn(pullRequest(SHA), pullRequest("fff9999"));
        files(new GitHubApi.ChangedFile("a.py", null, "added", "@@ -0,0 +1 @@\n+a", 1));
        analysisReturns(AnalysisStatus.COMPLETED);

        service.submit("o/r", 1, SHA);

        verify(gitHub, never()).createReview(any(), eq(1), any());
    }

    @Test
    void doesNotPostFailedAnalysis() {
        head(SHA);
        files(new GitHubApi.ChangedFile("a.py", null, "added", "@@ -0,0 +1 @@\n+a", 1));
        analysisReturns(AnalysisStatus.FAILED);

        service.submit("o/r", 1, SHA);

        verify(gitHub, never()).createReview(any(), eq(1), any());
    }

    @Test
    void skipsCommitThatAlreadyHasAReview() {
        when(analyses.isAlreadyReviewed("o/r", 1, SHA)).thenReturn(true);

        service.submit("o/r", 1, SHA);

        verify(gitHub, never()).getPullRequest(any(), eq(1));
    }

    @Test
    void recordsGitHubFailure() {
        when(gitHub.getPullRequest("o/r", 1)).thenThrow(new GitHubException("bulunamadi"));

        service.submit("o/r", 1, SHA);

        verify(analyses).recordFailure("o/r", 1, SHA, PullRequestInfo.UNKNOWN, "github_error", "bulunamadi");
    }

    @Test
    void keepsPullRequestInfoWhenFilesCannotBeRead() {
        head(SHA);
        when(gitHub.listFiles("o/r", 1)).thenThrow(new GitHubException("dosyalar alinamadi"));

        service.submit("o/r", 1, SHA);

        verify(analyses).recordFailure("o/r", 1, SHA, INFO, "github_error", "dosyalar alinamadi");
    }

    @Test
    void fallsBackToSummaryWhenLineCommentsAreRejected() {
        head(SHA);
        files(new GitHubApi.ChangedFile("a.py", null, "added", "@@ -0,0 +1 @@\n+a", 1));
        analysisReturns(AnalysisStatus.COMPLETED);
        when(gitHub.createReview(eq("o/r"), eq(1), any()))
                .thenThrow(new GitHubException("reddedildi", 422, null))
                .thenReturn("https://review");

        service.submit("o/r", 1, SHA);

        ArgumentCaptor<GitHubApi.Review> reviews = ArgumentCaptor.forClass(GitHubApi.Review.class);
        verify(gitHub, times(2)).createReview(eq("o/r"), eq(1), reviews.capture());
        assertThat(reviews.getValue().comments()).isEmpty();
        verify(analyses).markReviewPosted(ID, "https://review");
    }

    @Test
    void filesOverTheLimitAreReportedAsSkipped() {
        head(SHA);
        files(IntStream.range(0, PullRequestReviewService.MAX_FILES + 2)
                .mapToObj(i -> new GitHubApi.ChangedFile("f" + i + ".py", null, "added", "@@ -0,0 +1 @@\n+a", 1))
                .toArray(GitHubApi.ChangedFile[]::new));
        analysisReturns(AnalysisStatus.FAILED);

        service.submit("o/r", 1, SHA);

        ArgumentCaptor<CreateAnalysisRequest> request = ArgumentCaptor.forClass(CreateAnalysisRequest.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SkippedFile>> skipped = ArgumentCaptor.forClass(List.class);
        verify(analyses).create(request.capture(), eq(INFO), skipped.capture());
        assertThat(request.getValue().files()).hasSize(PullRequestReviewService.MAX_FILES);
        assertThat(skipped.getValue()).extracting(SkippedFile::getPath).containsExactly("f300.py", "f301.py");
    }

    @Test
    void sameCommitIsNotQueuedTwiceAndFullQueueIsReported() {
        List<Runnable> queued = new ArrayList<>();
        PullRequestReviewService waiting = new PullRequestReviewService(gitHub, analyses, queued::add);

        assertThat(waiting.submit("o/r", 1, SHA)).isEqualTo(PullRequestReviewService.Submission.ACCEPTED);
        assertThat(waiting.submit("o/r", 1, SHA)).isEqualTo(PullRequestReviewService.Submission.DUPLICATE);
        head("fff9999");
        queued.getFirst().run();
        assertThat(waiting.submit("o/r", 1, SHA)).isEqualTo(PullRequestReviewService.Submission.ACCEPTED);

        TaskExecutor full = task -> {
            throw new TaskRejectedException("dolu");
        };
        PullRequestReviewService busy = new PullRequestReviewService(gitHub, analyses, full);
        assertThat(busy.submit("o/r", 1, SHA)).isEqualTo(PullRequestReviewService.Submission.BUSY);
        assertThat(busy.submit("o/r", 1, SHA)).isEqualTo(PullRequestReviewService.Submission.BUSY);
    }

    @Test
    void rerunAnalysesTheCurrentCommitAndPostsWhenItHasNoReview() {
        head(SHA);
        files(new GitHubApi.ChangedFile("a.py", null, "added", "@@ -0,0 +1 @@\n+a", 1));
        rerunReturns(AnalysisStatus.COMPLETED);
        when(gitHub.createReview(eq("o/r"), eq(1), any())).thenReturn("https://review");

        assertThat(service.rerun("o/r", 1)).isEqualTo(ID);

        ArgumentCaptor<CreateAnalysisRequest> request = ArgumentCaptor.forClass(CreateAnalysisRequest.class);
        verify(analyses).start(request.capture(), eq(INFO));
        assertThat(request.getValue().headSha()).isEqualTo(SHA);
        verify(analyses).markReviewPosted(ID, "https://review");
    }

    @Test
    void rerunDoesNotCommentTwiceOnTheSameCommit() {
        head(SHA);
        files(new GitHubApi.ChangedFile("a.py", null, "added", "@@ -0,0 +1 @@\n+a", 1));
        rerunReturns(AnalysisStatus.COMPLETED);
        when(analyses.isAlreadyReviewed("o/r", 1, SHA)).thenReturn(true);

        service.rerun("o/r", 1);

        verify(analyses).complete(any(), anyList());
        verify(gitHub, never()).createReview(any(), eq(1), any());
    }

    @Test
    void rerunReportsGitHubFailureWithoutRecordingAnAnalysis() {
        when(gitHub.getPullRequest("o/r", 1)).thenThrow(new GitHubException("bulunamadi"));

        assertThatThrownBy(() -> service.rerun("o/r", 1))
                .isInstanceOfSatisfying(RerunRejectedException.class, e -> assertThat(e.getReason())
                        .isEqualTo(RerunRejectedException.Reason.GITHUB_UNAVAILABLE));

        verify(analyses, never()).start(any(), any());
    }

    @Test
    void rerunIsRefusedWhileTheCommitIsRunningAndFullQueueClosesTheRecord() {
        head(SHA);
        files(new GitHubApi.ChangedFile("a.py", null, "added", "@@ -0,0 +1 @@\n+a", 1));
        rerunReturns(AnalysisStatus.COMPLETED);
        List<Runnable> queued = new ArrayList<>();
        PullRequestReviewService waiting = new PullRequestReviewService(gitHub, analyses, queued::add);
        waiting.rerun("o/r", 1);

        assertThatThrownBy(() -> waiting.rerun("o/r", 1))
                .isInstanceOfSatisfying(RerunRejectedException.class, e -> assertThat(e.getReason())
                        .isEqualTo(RerunRejectedException.Reason.ALREADY_RUNNING));

        TaskExecutor full = task -> {
            throw new TaskRejectedException("dolu");
        };
        PullRequestReviewService busy = new PullRequestReviewService(gitHub, analyses, full);
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> busy.rerun("o/r", 1))
                    .isInstanceOfSatisfying(RerunRejectedException.class, e -> assertThat(e.getReason())
                            .isEqualTo(RerunRejectedException.Reason.BUSY));
        }
        verify(analyses, times(2)).abort(any(), eq("busy"), any());
    }

    private void rerunReturns(AnalysisStatus status) {
        when(analyses.start(any(), any())).thenReturn(new AnalysisService.Started(ID, null));
        when(analyses.complete(any(), anyList())).thenReturn(new AnalysisDetail(ID, "o/r", 1, SHA,
                INFO.title(), INFO.author(), INFO.headBranch(), status, "gemini", "review_v2", "m", 1, 1, 1,
                null, null, Instant.now(), null, List.of(), List.of()));
    }

    private void head(String sha) {
        when(gitHub.getPullRequest("o/r", 1)).thenReturn(pullRequest(sha));
    }

    private static GitHubApi.PullRequest pullRequest(String sha) {
        return new GitHubApi.PullRequest("open", false, INFO.title(), new GitHubApi.User(INFO.author()),
                new GitHubApi.Head(sha, INFO.headBranch()));
    }

    private void files(GitHubApi.ChangedFile... files) {
        when(gitHub.listFiles("o/r", 1)).thenReturn(List.of(files));
    }

    private void analysisReturns(AnalysisStatus status) {
        when(analyses.create(any(), any(), anyList())).thenReturn(new AnalysisDetail(ID, "o/r", 1, SHA,
                INFO.title(), INFO.author(), INFO.headBranch(), status, "gemini", "review_v1", "m", 1, 1, 1, null, null, Instant.now(), null, List.of(), List.of()));
    }
}
