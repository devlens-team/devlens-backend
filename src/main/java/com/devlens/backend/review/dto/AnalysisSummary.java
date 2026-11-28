package com.devlens.backend.review.dto;

import com.devlens.backend.review.entity.AnalysisStatus;

import java.time.Instant;
import java.util.UUID;

public record AnalysisSummary(
        UUID id,
        String repo,
        int prNumber,
        String headSha,
        AnalysisStatus status,
        int findingCount,
        Instant createdAt) {
}
