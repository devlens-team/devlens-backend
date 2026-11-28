package com.devlens.backend.github;

import lombok.Getter;

/** GitHub API cagrisi basarisiz oldu. status: HTTP durum kodu, yanit alinamadiysa 0. */
@Getter
public class GitHubException extends RuntimeException {

    private final int status;

    public GitHubException(String message, int status, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    public GitHubException(String message) {
        super(message);
        this.status = 0;
    }
}
