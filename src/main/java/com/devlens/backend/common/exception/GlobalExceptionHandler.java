package com.devlens.backend.common.exception;

import com.devlens.backend.patch.PatchRejectedException;
import com.devlens.backend.review.service.RerunRejectedException;
import com.devlens.backend.settings.ModelSelectionException;
import com.devlens.backend.validation.ValidationRejectedException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Tum API hatalarini RFC 9457 ProblemDetail formatinda dondurur.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ResourceNotFoundException.class)
    public ProblemDetail handleNotFound(ResourceNotFoundException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(RerunRejectedException.class)
    public ProblemDetail handleRerunRejected(RerunRejectedException ex) {
        HttpStatus status = switch (ex.getReason()) {
            case ALREADY_RUNNING -> HttpStatus.CONFLICT;
            case GITHUB_UNAVAILABLE -> HttpStatus.BAD_GATEWAY;
            case NOTHING_TO_ANALYZE -> HttpStatus.UNPROCESSABLE_CONTENT;
            case BUSY -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return ProblemDetail.forStatusAndDetail(status, ex.getMessage());
    }

    @ExceptionHandler(PatchRejectedException.class)
    public ProblemDetail handlePatchRejected(PatchRejectedException ex) {
        HttpStatus status = switch (ex.getReason()) {
            case ALREADY_RUNNING, ALREADY_APPROVED, STALE, PULL_REQUEST_CLOSED -> HttpStatus.CONFLICT;
            case NOT_COMPLETED, NOT_READY -> HttpStatus.UNPROCESSABLE_CONTENT;
            case BUSY -> HttpStatus.SERVICE_UNAVAILABLE;
            case GITHUB_UNAVAILABLE -> HttpStatus.BAD_GATEWAY;
        };
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, ex.getMessage());
        problem.setProperty("reason", ex.getReason().name());
        return problem;
    }

    @ExceptionHandler(ValidationRejectedException.class)
    public ProblemDetail handleValidationRejected(ValidationRejectedException ex) {
        HttpStatus status = switch (ex.getReason()) {
            case NOT_READY -> HttpStatus.UNPROCESSABLE_CONTENT;
            case ALREADY_RUNNING -> HttpStatus.CONFLICT;
            case BUSY, SANDBOX_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, ex.getMessage());
        problem.setProperty("reason", ex.getReason().name());
        return problem;
    }

    @ExceptionHandler(ModelSelectionException.class)
    public ProblemDetail handleModelSelection(ModelSelectionException ex) {
        HttpStatus status = ex.isUnavailable() ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.UNPROCESSABLE_CONTENT;
        return ProblemDetail.forStatusAndDetail(status, ex.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Validation failed");
        Map<String, String> errors = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors()
                .forEach(e -> errors.put(e.getField(), e.getDefaultMessage()));
        problem.setProperty("errors", errors);
        return problem;
    }
}
