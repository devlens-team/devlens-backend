package com.devlens.backend.review.service;

import com.devlens.backend.github.GitHubApi;
import com.devlens.backend.review.dto.AnalysisDetail;
import com.devlens.backend.review.entity.AnalysisStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ReviewFormatterTest {

    /** Iki hunk: yeni dosyada 10-12 ve 40-41. satirlar gorunur. */
    private static final Map<String, String> PATCHES = Map.of("app/db.py",
            "@@ -10,2 +10,3 @@\n a\n+b\n c\n@@ -39,2 +40,2 @@\n-x\n+y\n z");

    @Test
    void multiLineFindingBecomesMultiLineComment() {
        GitHubApi.ReviewComment comment = onlyComment(10, 12);

        assertThat(comment.startLine()).isEqualTo(10);
        assertThat(comment.line()).isEqualTo(12);
        assertThat(comment.side()).isEqualTo("RIGHT");
        assertThat(comment.startSide()).isEqualTo("RIGHT");
    }

    @Test
    void singleVisibleLineHasNoStartLine() {
        GitHubApi.ReviewComment comment = onlyComment(11, 11);

        assertThat(comment.startLine()).isNull();
        assertThat(comment.startSide()).isNull();
        assertThat(comment.line()).isEqualTo(11);
    }

    @Test
    void rangeIsCutToVisibleLinesOfOneHunk() {
        GitHubApi.ReviewComment comment = onlyComment(5, 41);

        assertThat(comment.startLine()).isEqualTo(10);
        assertThat(comment.line()).isEqualTo(12);
    }

    @Test
    void findingOutsideTheDiffGoesToTheBody() {
        GitHubApi.Review review = ReviewFormatter.toReview(analysis(finding(100, 101, "baslik", "e")), PATCHES);

        assertThat(review.comments()).isEmpty();
        assertThat(review.body()).contains("app/db.py", "lines 100-101", "baslik");
        assertThat(review.event()).isEqualTo("COMMENT");
        assertThat(review.commitId()).isEqualTo("abcdef1234");
    }

    @Test
    void emptyResultAndSkippedFilesAreReported() {
        GitHubApi.Review review = ReviewFormatter.toReview(analysis(), PATCHES);

        assertThat(review.body()).contains("No findings", "assets/logo.png", "binary", "abcdef1");
    }

    @Test
    void untrustedTextCannotMentionLinkOrInjectHtml() {
        String hostile = "@octocat fixes #12 <img src=x> ![p](http://evil.test/a) [tikla](http://evil.test)";

        String body = ReviewFormatter.toReview(analysis(finding(11, 11, hostile, "kod")), PATCHES)
                .comments().getFirst().body();

        assertThat(body).doesNotContain("@octocat", "#12", "<img", "![", "](", "http://");
        assertThat(body).contains("octocat");
    }

    @Test
    void evidenceCannotBreakOutOfTheCodeBlock() {
        String body = onlyBody("```\n@octocat\n````");

        assertThat(body).contains("`````\n```\n@octocat\n````\n`````");
    }

    private static String onlyBody(String evidence) {
        return ReviewFormatter.toReview(analysis(finding(11, 11, "t", evidence)), PATCHES)
                .comments().getFirst().body();
    }

    private static GitHubApi.ReviewComment onlyComment(int start, int end) {
        return ReviewFormatter.toReview(analysis(finding(start, end, "t", "e")), PATCHES)
                .comments().getFirst();
    }

    private static AnalysisDetail.FindingView finding(int start, int end, String title, String evidence) {
        return new AnalysisDetail.FindingView(UUID.randomUUID(), "app/db.py", start, end, "logic_error",
                "high", title, "aciklama", evidence, 0.9);
    }

    private static AnalysisDetail analysis(AnalysisDetail.FindingView... findings) {
        return new AnalysisDetail(UUID.randomUUID(), "o/r", 1, "abcdef1234", null, null, null,
                AnalysisStatus.COMPLETED, "gemini", "review_v1", "model-x", 1, 1, 1, null, null, Instant.now(), null,
                List.of(findings), List.of(new AnalysisDetail.SkippedFileView("assets/logo.png", "binary")));
    }
}
