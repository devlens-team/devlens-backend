package com.devlens.backend.review.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Entity
@Table(name = "findings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Finding {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_id", nullable = false)
    private Analysis analysis;

    /** AI servisinin verdigi, analiz icinde benzersiz kimlik. */
    @Column(name = "external_id", nullable = false)
    private String externalId;

    @Column(name = "file_path", nullable = false)
    private String filePath;

    @Column(name = "line_start", nullable = false)
    private int lineStart;

    @Column(name = "line_end", nullable = false)
    private int lineEnd;

    @Column(nullable = false)
    private String category;

    @Column(nullable = false)
    private String severity;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String explanation;

    @Column(nullable = false)
    private String evidence;

    @Column(nullable = false)
    private double confidence;

    @Builder
    private Finding(String externalId, String filePath, int lineStart, int lineEnd, String category,
                    String severity, String title, String explanation, String evidence, double confidence) {
        this.externalId = externalId;
        this.filePath = filePath;
        this.lineStart = lineStart;
        this.lineEnd = lineEnd;
        this.category = category;
        this.severity = severity;
        this.title = title;
        this.explanation = explanation;
        this.evidence = evidence;
        this.confidence = confidence;
    }

    void attachTo(Analysis owner) {
        this.analysis = owner;
    }
}
