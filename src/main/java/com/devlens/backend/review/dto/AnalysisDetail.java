package com.devlens.backend.review.dto;

import com.devlens.backend.review.entity.Analysis;
import com.devlens.backend.review.entity.AnalysisStatus;
import com.devlens.backend.review.entity.Finding;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AnalysisDetail(
        UUID id,
        String repo,
        int prNumber,
        String headSha,
        String prTitle,
        String prAuthor,
        String headBranch,
        AnalysisStatus status,
        String provider,
        String promptVersion,
        String model,
        Integer inputTokens,
        Integer outputTokens,
        Integer latencyMs,
        String errorCode,
        String errorMessage,
        Instant createdAt,
        String reviewUrl,
        List<FindingView> findings,
        List<SkippedFileView> skippedFiles) {

    public record FindingView(
            UUID id,
            String file,
            int lineStart,
            int lineEnd,
            String category,
            String severity,
            String title,
            String explanation,
            String evidence,
            double confidence) {

        static FindingView from(Finding finding) {
            return new FindingView(finding.getId(), finding.getFilePath(), finding.getLineStart(),
                    finding.getLineEnd(), finding.getCategory(), finding.getSeverity(), finding.getTitle(),
                    finding.getExplanation(), finding.getEvidence(), finding.getConfidence());
        }
    }

    public record SkippedFileView(String path, String reason) {
    }

    /** Lazy koleksiyonlari okudugu icin acik bir transaction icinde ya da yeni olusturulan nesneyle cagrilir. */
    public static AnalysisDetail from(Analysis analysis) {
        return new AnalysisDetail(
                analysis.getId(),
                analysis.getRepo(),
                analysis.getPrNumber(),
                analysis.getHeadSha(),
                analysis.getPrTitle(),
                analysis.getPrAuthor(),
                analysis.getHeadBranch(),
                analysis.getStatus(),
                analysis.getProvider(),
                analysis.getPromptVersion(),
                analysis.getModel(),
                analysis.getInputTokens(),
                analysis.getOutputTokens(),
                analysis.getLatencyMs(),
                analysis.getErrorCode(),
                analysis.getErrorMessage(),
                analysis.getCreatedAt(),
                analysis.getReviewUrl(),
                analysis.getFindings().stream().map(FindingView::from).toList(),
                analysis.getSkippedFiles().stream()
                        .map(file -> new SkippedFileView(file.getPath(), file.getReason()))
                        .toList());
    }
}
