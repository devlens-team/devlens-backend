package com.devlens.backend.review.entity;

/** PR'in analiz anindaki bilgileri. Elle baslatilan analizde ve GitHub'a ulasilamadiginda bostur. */
public record PullRequestInfo(String title, String author, String headBranch) {

    public static final PullRequestInfo UNKNOWN = new PullRequestInfo(null, null, null);
}
