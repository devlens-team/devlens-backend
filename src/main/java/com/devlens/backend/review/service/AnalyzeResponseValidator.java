package com.devlens.backend.review.service;

import com.devlens.backend.ai.AiContract;
import com.devlens.backend.ai.AiServiceException;
import com.devlens.backend.review.entity.Finding;
import com.devlens.backend.review.entity.SkippedFile;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Set;

/**
 * AI servisinin yanitini kaydetmeden once tekrar denetler (kontrat kurali 1 ve 2).
 * Yanit butunuyle hataliysa hata firlatir, tek tek hatali bulgulari eler.
 */
@Slf4j
@Component
class AnalyzeResponseValidator {

    private static final Set<String> CATEGORIES = Set.of("sql_injection", "command_injection",
            "path_traversal", "authz", "input_validation", "logic_error", "other");
    private static final Set<String> SEVERITIES = Set.of("low", "medium", "high", "critical");
    private static final Set<String> SKIP_REASONS = Set.of("binary", "too_large", "unsupported_language",
            "generated", "token_limit");

    record Result(String model, int inputTokens, int outputTokens, int latencyMs,
                  List<Finding> findings, List<SkippedFile> skippedFiles) {
    }

    Result validate(AiContract.AnalyzeRequest request, AiContract.AnalyzeResponse response) {
        if (!request.headSha().equals(response.headSha())) {
            throw invalid("Yanittaki head_sha istekle ayni degil");
        }
        AiContract.Usage usage = response.usage();
        if (response.findings() == null || !hasText(response.model()) || usage == null
                || !isCount(usage.inputTokens()) || !isCount(usage.outputTokens()) || !isCount(usage.latencyMs())) {
            throw invalid("Yanitta zorunlu alanlar eksik");
        }

        Map<String, NavigableSet<Integer>> diffLines = new HashMap<>();
        request.files().forEach(file ->
                diffLines.put(file.path(), DiffLines.newFileLineNumbers(file.patch())));

        List<Finding> findings = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        for (AiContract.Finding candidate : response.findings()) {
            if (isValid(candidate, diffLines) && seenIds.add(candidate.id())) {
                findings.add(toEntity(candidate));
            }
        }
        int dropped = response.findings().size() - findings.size();
        if (dropped > 0) {
            log.warn("{} bulgu dogrulamadan gecemedi ve elendi", dropped);
        }

        List<SkippedFile> skipped = Objects.requireNonNullElse(response.skippedFiles(),
                        List.<AiContract.SkippedFile>of())
                .stream()
                .filter(file -> file != null && file.path() != null && diffLines.containsKey(file.path())
                        && file.reason() != null && SKIP_REASONS.contains(file.reason()))
                .map(file -> new SkippedFile(file.path(), file.reason()))
                .toList();

        return new Result(clean(response.model()), usage.inputTokens(), usage.outputTokens(), usage.latencyMs(),
                findings, skipped);
    }

    private boolean isValid(AiContract.Finding finding, Map<String, NavigableSet<Integer>> diffLines) {
        if (finding == null
                || !hasText(finding.id()) || length(finding.id()) > 64
                || !hasText(finding.title()) || length(finding.title()) > 200
                || !hasText(finding.explanation()) || !hasText(finding.evidence())
                || finding.category() == null || !CATEGORIES.contains(finding.category())
                || finding.severity() == null || !SEVERITIES.contains(finding.severity())
                || finding.confidence() == null || !(finding.confidence() >= 0 && finding.confidence() <= 1)
                || finding.file() == null || !diffLines.containsKey(finding.file())
                || finding.lineStart() == null || finding.lineEnd() == null
                || finding.lineStart() < 1 || finding.lineStart() > finding.lineEnd()) {
            return false;
        }
        // Bulgu, diff'te gorunen en az bir satiri kapsamali.
        Integer visible = diffLines.get(finding.file()).ceiling(finding.lineStart());
        return visible != null && visible <= finding.lineEnd();
    }

    private Finding toEntity(AiContract.Finding finding) {
        return Finding.builder()
                .externalId(clean(finding.id()))
                .filePath(finding.file())
                .lineStart(finding.lineStart())
                .lineEnd(finding.lineEnd())
                .category(finding.category())
                .severity(finding.severity())
                .title(clean(finding.title()))
                .explanation(clean(finding.explanation()))
                .evidence(clean(finding.evidence()))
                .confidence(finding.confidence())
                .build();
    }

    private static boolean hasText(String value) {
        return value != null && !clean(value).isBlank();
    }

    /** PostgreSQL metin alanlari NUL karakteri kabul etmez. */
    private static String clean(String value) {
        return value.replace("\u0000", "");
    }

    private static int length(String value) {
        return value.codePointCount(0, value.length());
    }

    private static boolean isCount(Integer value) {
        return value != null && value >= 0;
    }

    private static AiServiceException invalid(String message) {
        return new AiServiceException("invalid_response", message, false);
    }
}
