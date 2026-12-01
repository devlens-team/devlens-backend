package com.devlens.backend.review.dto;

import com.devlens.backend.review.entity.Analysis;
import com.devlens.backend.review.entity.AnalysisStatus;
import com.devlens.backend.review.repository.FindingCount;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Liste kaydi. severityCounts her zaman dort seviyeyi de tasir; categoryCounts yalnizca bulgusu olan
 * kategorileri. model ve latencyMs yalnizca COMPLETED, errorCode yalnizca FAILED iken dolu.
 * prTitle, prAuthor ve headBranch GitHub'dan alinamayan kayitlarda bostur.
 */
public record AnalysisSummary(
        UUID id,
        String repo,
        int prNumber,
        String headSha,
        String prTitle,
        String prAuthor,
        String headBranch,
        AnalysisStatus status,
        int findingCount,
        Instant createdAt,
        Map<String, Integer> severityCounts,
        Map<String, Integer> categoryCounts,
        String model,
        Integer latencyMs,
        String errorCode) {

    private static final List<String> SEVERITIES = List.of("critical", "high", "medium", "low");

    /** counts: yalnizca bu analizin bulgu sayimlari. */
    public static AnalysisSummary from(Analysis analysis, List<FindingCount> counts) {
        Map<String, Integer> severities = new LinkedHashMap<>();
        SEVERITIES.forEach(severity -> severities.put(severity, 0));
        Map<String, Integer> categories = new TreeMap<>();
        int total = 0;
        for (FindingCount count : counts) {
            int amount = Math.toIntExact(count.getTotal());
            severities.merge(count.getSeverity(), amount, Integer::sum);
            categories.merge(count.getCategory(), amount, Integer::sum);
            total += amount;
        }
        return new AnalysisSummary(analysis.getId(), analysis.getRepo(), analysis.getPrNumber(),
                analysis.getHeadSha(), analysis.getPrTitle(), analysis.getPrAuthor(), analysis.getHeadBranch(),
                analysis.getStatus(), total, analysis.getCreatedAt(), severities, categories, analysis.getModel(),
                analysis.getLatencyMs(), analysis.getErrorCode());
    }
}
