package com.devlens.backend.review.service;

import lombok.Getter;

/** Tekrar analiz baslatilamadi; neden arayuze tur olarak iletilir. */
@Getter
public class RerunRejectedException extends RuntimeException {

    public enum Reason {
        ALREADY_RUNNING, GITHUB_UNAVAILABLE, NOTHING_TO_ANALYZE, BUSY
    }

    private final Reason reason;

    public RerunRejectedException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }
}
