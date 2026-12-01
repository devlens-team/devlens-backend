package com.devlens.backend.github;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/** GitHub REST API'sinin kullandigimiz alanlari. */
public final class GitHubApi {

    private GitHubApi() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PullRequest(String state, Boolean draft, String title, User user, Head head) {
    }

    /** ref: PR'in kaynak dalinin adi. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Head(String sha, String ref) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record User(String login) {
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

    /** GET /repos/{owner}/{repo}/installation ve GET /app/installations */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Installation(Long id, User account) {
    }

    /** GET /app: App'in kendisi. slug kurulum adresinde kullanilir. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record App(String slug, String htmlUrl) {
    }

    /** GET /installation/repositories */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InstallationRepositories(Integer totalCount, List<Repository> repositories) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Repository(String fullName, @JsonProperty("private") Boolean isPrivate, String htmlUrl) {
    }

    /** POST /app/installations/{id}/access_tokens; expiresAt ISO-8601 (or. 2026-11-29T12:00:00Z). */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AccessToken(String token, String expiresAt) {

        /** Token loglara dusmesin. */
        @Override
        public String toString() {
            return "AccessToken[expiresAt=" + expiresAt + "]";
        }
    }
}
