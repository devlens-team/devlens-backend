package com.devlens.backend.review.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Bir PR diff'i icin analiz istegi. Sinirlar AI kontratindaki AnalyzeRequest ile aynidir. */
public record CreateAnalysisRequest(
        @NotNull @Size(max = 255) @Pattern(regexp = "^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$") String repo,
        @NotNull @Min(1) Integer prNumber,
        @NotNull @Pattern(regexp = "^[0-9a-f]{7,64}$") String headSha,
        @NotEmpty @Size(max = 300) List<@NotNull @Valid File> files) {

    public record File(
            @NotNull @Size(min = 1, max = 1024) @Pattern(regexp = REPO_PATH) String path,
            @Size(min = 1, max = 1024) @Pattern(regexp = REPO_PATH) String previousPath,
            @NotNull @Pattern(regexp = "added|modified|removed|renamed") String status,
            @NotNull String patch,
            @NotBlank String language,
            Boolean truncated) {
    }

    private static final String REPO_PATH = "^(?!/)(?!(?:.*/)?\\.\\.(?:/|$)).+$";
}
