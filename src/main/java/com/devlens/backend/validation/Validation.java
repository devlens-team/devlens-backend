package com.devlens.backend.validation;

import com.devlens.backend.patch.SuggestedPatch;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Bir duzeltmenin sandbox'ta test edilmesi. */
@Entity
@Table(name = "validations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Validation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patch_id", nullable = false)
    private SuggestedPatch patch;

    @Column(name = "source_sha", nullable = false)
    private String sourceSha;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ValidationStatus status;

    @Column(name = "deps_installed", nullable = false)
    private boolean depsInstalled;

    @Column(name = "after_exit")
    private Integer afterExit;

    @Column(name = "tests_passed")
    private Integer testsPassed;

    @Column(name = "tests_failed")
    private Integer testsFailed;

    @Column(name = "after_log")
    private String afterLog;

    @Column(name = "before_exit")
    private Integer beforeExit;

    @Column(name = "before_log")
    private String beforeLog;

    @Column(name = "error_code")
    private String errorCode;

    @Column(name = "error_message")
    private String errorMessage;

    @Column(name = "duration_ms")
    private Integer durationMs;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    static Validation running(SuggestedPatch patch) {
        Validation validation = new Validation();
        validation.patch = patch;
        validation.sourceSha = patch.getSourceSha();
        validation.status = ValidationStatus.RUNNING;
        validation.createdAt = now();
        return validation;
    }

    void finish(Outcome outcome) {
        this.status = outcome.status();
        this.depsInstalled = outcome.depsInstalled();
        this.afterExit = outcome.afterExit();
        this.testsPassed = outcome.passed();
        this.testsFailed = outcome.failed();
        this.afterLog = outcome.afterLog();
        this.beforeExit = outcome.beforeExit();
        this.beforeLog = outcome.beforeLog();
        this.errorCode = outcome.errorCode();
        this.errorMessage = outcome.errorMessage();
        done();
    }

    void fail(String code, String message) {
        this.status = ValidationStatus.ERROR;
        this.errorCode = code;
        this.errorMessage = message;
        done();
    }

    private void done() {
        this.finishedAt = now();
        this.durationMs = (int) Math.min(Integer.MAX_VALUE, Duration.between(createdAt, finishedAt).toMillis());
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    /** Arka plandaki isin sonucu. */
    record Outcome(ValidationStatus status, boolean depsInstalled, Integer afterExit, Integer passed, Integer failed,
                   String afterLog, Integer beforeExit, String beforeLog, String errorCode, String errorMessage) {
    }
}
