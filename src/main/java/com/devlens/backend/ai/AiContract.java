package com.devlens.backend.ai;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * AI servisi kontratinin Java karsiligi. Tek kaynak: devlens-ai/contracts/devlens.schema.json
 * Istege bagli alanlar null ise gonderilmez; AI servisi null kabul etmez.
 */
public final class AiContract {

    private AiContract() {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DiffFile(
            String path,
            String previousPath,
            String status,
            String patch,
            String language,
            Boolean truncated) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AnalyzeRequest(
            String repo,
            int prNumber,
            String headSha,
            List<DiffFile> files,
            String contextLevel,
            String provider,
            String promptVersion,
            /** Secilen model; null ise AI servisinin varsayilani. */
            String model) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Finding(
            String id,
            String file,
            Integer lineStart,
            Integer lineEnd,
            String category,
            String severity,
            String title,
            String explanation,
            String evidence,
            Double confidence) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SkippedFile(String path, String reason) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Usage(Integer inputTokens, Integer outputTokens, Integer latencyMs) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record AnalyzeResponse(
            String headSha,
            List<Finding> findings,
            List<SkippedFile> skippedFiles,
            String model,
            String provider,
            String promptVersion,
            Usage usage) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ContextFile(String path, String content, String role) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PatchRequest(
            Finding finding,
            String headSha,
            List<ContextFile> fileContents,
            String provider,
            String promptVersion,
            String model) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Edit(String path, String search, String replace) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record NewFile(String path, String content) {
    }

    /** status: "ok" ya da "no_patch". */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Patch(
            String findingId,
            String sourceSha,
            String status,
            String reason,
            List<Edit> edits,
            List<NewFile> newFiles,
            String explanation,
            String model,
            Usage usage) {
    }

    public record ErrorBody(ErrorDetail error) {
    }

    public record ErrorDetail(String code, String message, Boolean retryable) {
    }

    /** AI servisinin GET /v1/models yaniti. fake: sahte modda secim etkisizdir. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ModelList(String provider, @JsonProperty("default") String defaultModel, List<String> models,
                            boolean fake) {
    }
}
