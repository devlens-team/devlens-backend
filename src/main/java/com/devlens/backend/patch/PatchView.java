package com.devlens.backend.patch;

import com.devlens.backend.ai.AiContract;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Arayuzun gordugu duzeltme. stale: PR'a bu yama uretildikten sonra yeni commit gelmis ve analiz
 * edilmis; yama eski koda gore yazildigi icin uygulanmamalidir.
 */
public record PatchView(
        UUID id,
        UUID findingId,
        UUID analysisId,
        String repo,
        int prNumber,
        String file,
        String findingTitle,
        String severity,
        String sourceSha,
        PatchStatus status,
        boolean stale,
        String reason,
        String explanation,
        List<AiContract.Edit> edits,
        List<AiContract.NewFile> newFiles,
        String model,
        Integer latencyMs,
        String errorCode,
        String errorMessage,
        Instant createdAt,
        String approvedBy,
        Instant approvedAt,
        String reviewUrl) {
}
