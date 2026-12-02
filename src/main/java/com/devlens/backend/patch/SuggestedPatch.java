package com.devlens.backend.patch;

import com.devlens.backend.review.entity.Analysis;
import com.devlens.backend.review.entity.Finding;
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

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Bir bulgu icin uretilen duzeltme onerisi. edits ve newFiles AI sozlesmesindeki JSON'dur. */
@Entity
@Table(name = "patches")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SuggestedPatch {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "finding_id", nullable = false)
    private Finding finding;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_id", nullable = false)
    private Analysis analysis;

    @Column(name = "source_sha", nullable = false)
    private String sourceSha;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PatchStatus status;

    private String reason;

    private String explanation;

    private String edits;

    @Column(name = "new_files")
    private String newFiles;

    private String model;

    @Column(name = "input_tokens")
    private Integer inputTokens;

    @Column(name = "output_tokens")
    private Integer outputTokens;

    @Column(name = "latency_ms")
    private Integer latencyMs;

    @Column(name = "error_code")
    private String errorCode;

    @Column(name = "error_message")
    private String errorMessage;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** Onaylayan GitHub kullanicisi; giris kapaliysa "local". */
    @Column(name = "approved_by")
    private String approvedBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    /** Onayla PR'a yazilan incelemenin adresi. */
    @Column(name = "review_url")
    private String reviewUrl;

    static SuggestedPatch running(Finding finding, Analysis analysis) {
        SuggestedPatch patch = new SuggestedPatch();
        patch.finding = finding;
        patch.analysis = analysis;
        patch.sourceSha = analysis.getHeadSha();
        patch.status = PatchStatus.RUNNING;
        // Veritabani mikrosaniye saklar; okunan deger yazilanla ayni olsun.
        patch.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        return patch;
    }

    void ready(String explanation, String edits, String newFiles, Usage usage) {
        this.status = PatchStatus.READY;
        this.explanation = explanation;
        this.edits = edits;
        this.newFiles = newFiles;
        record(usage);
    }

    void noPatch(String reason, String explanation, Usage usage) {
        this.status = PatchStatus.NO_PATCH;
        this.reason = reason;
        this.explanation = explanation;
        record(usage);
    }

    void fail(String errorCode, String errorMessage) {
        this.status = PatchStatus.FAILED;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
    }

    void approve(String approvedBy, String reviewUrl) {
        this.approvedBy = approvedBy;
        this.reviewUrl = reviewUrl;
        this.approvedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private void record(Usage usage) {
        this.model = usage.model();
        this.inputTokens = usage.inputTokens();
        this.outputTokens = usage.outputTokens();
        this.latencyMs = usage.latencyMs();
    }

    record Usage(String model, Integer inputTokens, Integer outputTokens, Integer latencyMs) {
    }
}
