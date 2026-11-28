package com.devlens.backend.review.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "analyses")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Analysis {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String repo;

    @Column(name = "pr_number", nullable = false)
    private int prNumber;

    @Column(name = "head_sha", nullable = false)
    private String headSha;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AnalysisStatus status;

    @Column(nullable = false)
    private String provider;

    @Column(name = "prompt_version", nullable = false)
    private String promptVersion;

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

    @Column(name = "review_url")
    private String reviewUrl;

    @OneToMany(mappedBy = "analysis", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("filePath, lineStart")
    private List<Finding> findings = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "analysis_skipped_files", joinColumns = @JoinColumn(name = "analysis_id"))
    private List<SkippedFile> skippedFiles = new ArrayList<>();

    private Analysis(String repo, int prNumber, String headSha, String provider, String promptVersion,
                     AnalysisStatus status) {
        this.repo = repo;
        this.prNumber = prNumber;
        this.headSha = headSha;
        this.provider = provider;
        this.promptVersion = promptVersion;
        this.status = status;
        // PostgreSQL mikrosaniye saklar; yazilan ve okunan deger ayni olsun.
        this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public void reviewPosted(String url) {
        this.reviewUrl = url;
    }

    public static Analysis completed(String repo, int prNumber, String headSha, String provider,
                                     String promptVersion, String model, int inputTokens, int outputTokens,
                                     int latencyMs, List<Finding> findings, List<SkippedFile> skippedFiles) {
        Analysis analysis = new Analysis(repo, prNumber, headSha, provider, promptVersion, AnalysisStatus.COMPLETED);
        analysis.model = model;
        analysis.inputTokens = inputTokens;
        analysis.outputTokens = outputTokens;
        analysis.latencyMs = latencyMs;
        findings.forEach(finding -> {
            finding.attachTo(analysis);
            analysis.findings.add(finding);
        });
        analysis.skippedFiles.addAll(skippedFiles);
        return analysis;
    }

    public static Analysis failed(String repo, int prNumber, String headSha, String provider,
                                  String promptVersion, String errorCode, String errorMessage) {
        Analysis analysis = new Analysis(repo, prNumber, headSha, provider, promptVersion, AnalysisStatus.FAILED);
        analysis.errorCode = errorCode;
        analysis.errorMessage = errorMessage;
        return analysis;
    }
}
