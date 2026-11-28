package com.devlens.backend.github;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/** GitHub REST API'sinin kullandigimiz alanlari. */
public final class GitHubApi {

    private GitHubApi() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PullRequest(String state, Boolean draft, Head head) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Head(String sha) {
    }

    /** patch: binary ya da cok buyuk dosyada GitHub bu alani gondermez. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChangedFile(
            String filename,
            String previousFilename,
            String status,
            String patch,
            Integer changes) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Review(String commitId, String event, String body, List<ReviewComment> comments) {
    }

    /** line ve start_line yeni dosyanin satirlaridir (side = RIGHT). */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReviewComment(
            String path,
            Integer startLine,
            String startSide,
            int line,
            String side,
            String body) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreatedReview(String htmlUrl) {
    }
}
