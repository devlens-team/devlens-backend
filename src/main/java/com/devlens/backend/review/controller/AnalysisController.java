package com.devlens.backend.review.controller;

import com.devlens.backend.review.dto.AnalysisDetail;
import com.devlens.backend.review.dto.AnalysisSummary;
import com.devlens.backend.review.service.AnalysisService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/analyses")
@RequiredArgsConstructor
public class AnalysisController {

    private final AnalysisService analysisService;

    @GetMapping
    public List<AnalysisSummary> list() {
        return analysisService.list();
    }

    @GetMapping("/{id}")
    public AnalysisDetail get(@PathVariable UUID id) {
        return analysisService.get(id);
    }
}
