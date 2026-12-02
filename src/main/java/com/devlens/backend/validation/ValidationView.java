package com.devlens.backend.validation;

import java.time.Instant;
import java.util.UUID;

/**
 * Arayuzun gordugu dogrulama. testCatchesBug: duzeltmeyle yeni test geldiyse, o testin duzeltilmemis
 * kodda basarisiz olup olmadigi; yeni test yoksa ya da calistirilamadiysa null.
 */
public record ValidationView(
        UUID id,
        UUID patchId,
        UUID findingId,
        UUID analysisId,
        String repo,
        int prNumber,
        String file,
        String findingTitle,
        String severity,
        String sourceSha,
        ValidationStatus status,
        boolean depsInstalled,
        Integer testsPassed,
        Integer testsFailed,
        Integer afterExit,
        String afterLog,
        Boolean testCatchesBug,
        Integer beforeExit,
        String beforeLog,
        String errorCode,
        String errorMessage,
        Integer durationMs,
        Instant createdAt,
        Instant finishedAt) {
}
