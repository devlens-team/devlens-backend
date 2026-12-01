package com.devlens.backend.review.controller;

import com.devlens.backend.review.dto.AnalysisDetail;
import com.devlens.backend.review.dto.AnalysisSummary;
import com.devlens.backend.review.service.AnalysisService;
import com.devlens.backend.review.service.PullRequestReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/analyses")
@RequiredArgsConstructor
public class AnalysisController {

    private final AnalysisService analysisService;
    private final PullRequestReviewService reviewService;

    @GetMapping
    public List<AnalysisSummary> list() {
        return analysisService.list();
    }

    @GetMapping("/{id}")
    public AnalysisDetail get(@PathVariable UUID id) {
        return analysisService.get(id);
    }

    /** Analizin ait oldugu PR'in guncel commit'ini yeniden analiz eder; yeni kaydin kimligini dondurur. */
    @PostMapping("/{id}/rerun")
    public ResponseEntity<Map<String, UUID>> rerun(@PathVariable UUID id) {
        AnalysisDetail analysis = analysisService.get(id);
        UUID started = reviewService.rerun(analysis.repo(), analysis.prNumber());
        return ResponseEntity.accepted().body(Map.of("id", started));
    }
}
