package com.devlens.backend.ai;

import lombok.Getter;

/**
 * AI servisi cagrisi basarisiz oldu. code: kontrattaki Error kodlarindan biri ya da
 * backend'in kendi tespiti ("unreachable", "invalid_response").
 */
@Getter
public class AiServiceException extends RuntimeException {

    private final String code;
    private final boolean retryable;

    public AiServiceException(String code, String message, boolean retryable) {
        super(message);
        this.code = code;
        this.retryable = retryable;
    }

    public AiServiceException(String code, String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.retryable = retryable;
    }
}
