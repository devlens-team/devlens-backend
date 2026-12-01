package com.devlens.backend.review.controller;

import com.devlens.backend.review.dto.AnalysisDetail;
import com.devlens.backend.review.dto.CreateAnalysisRequest;
import com.devlens.backend.review.service.AnalysisService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * Elle analiz tetikleme; yalnizca local profilinde acik, gelistirme icindir. GitHub girisi
 * ayarliysa oturum ve CSRF token'i ister. Asil tetikleyici GitHub webhook'udur.
 */
@RestController
@RequestMapping("/api/v1/analyses")
@Profile("local")
@RequiredArgsConstructor
public class ManualAnalysisController {

    private final AnalysisService analysisService;

    @PostMapping
    public ResponseEntity<AnalysisDetail> create(@Valid @RequestBody CreateAnalysisRequest request) {
        AnalysisDetail analysis = analysisService.create(request);
        return ResponseEntity.created(URI.create("/api/v1/analyses/" + analysis.id())).body(analysis);
    }
}
