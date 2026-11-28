package com.devlens.backend.review.service;

import com.devlens.backend.ai.AiClient;
import com.devlens.backend.ai.AiContract;
import com.devlens.backend.ai.AiProperties;
import com.devlens.backend.ai.AiServiceException;
import com.devlens.backend.common.exception.ResourceNotFoundException;
import com.devlens.backend.review.dto.AnalysisDetail;
import com.devlens.backend.review.dto.AnalysisSummary;
import com.devlens.backend.review.dto.CreateAnalysisRequest;
import com.devlens.backend.review.entity.Analysis;
import com.devlens.backend.review.entity.SkippedFile;
import com.devlens.backend.review.repository.AnalysisRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisService {

    private static final int LIST_LIMIT = 50;

    private final AiClient aiClient;
    private final AiProperties aiProperties;
    private final AnalyzeResponseValidator validator;
    private final AnalysisRepository repository;

    /**
     * Diff'i AI servisine gonderir ve sonucu kaydeder. AI hatasinda da kayit olusur (status = FAILED).
     * Bilerek @Transactional degil: AI cagrisi uzun surer, bu sirada veritabani baglantisi tutulmaz.
     */
    public AnalysisDetail create(CreateAnalysisRequest input) {
        return create(input, List.of());
    }

    /** notSent: AI servisine hic gonderilmeyen dosyalar; sonuca atlanan dosya olarak eklenir. */
    public AnalysisDetail create(CreateAnalysisRequest input, List<SkippedFile> notSent) {
        AiContract.AnalyzeRequest request = toAiRequest(input);
        Analysis analysis;
        try {
            AnalyzeResponseValidator.Result result = validator.validate(request, aiClient.analyze(request));
            List<SkippedFile> skipped = new ArrayList<>(result.skippedFiles());
            skipped.addAll(notSent);
            analysis = Analysis.completed(request.repo(), request.prNumber(), request.headSha(),
                    request.provider(), request.promptVersion(), result.model(), result.inputTokens(),
                    result.outputTokens(), result.latencyMs(), result.findings(), skipped);
        } catch (AiServiceException e) {
            log.warn("Analiz basarisiz: {} PR #{} ({})", request.repo(), request.prNumber(), e.getCode(), e);
            analysis = Analysis.failed(request.repo(), request.prNumber(), request.headSha(),
                    request.provider(), request.promptVersion(), e.getCode(), e.getMessage());
        }
        return AnalysisDetail.from(repository.save(analysis));
    }

    /** AI servisine ulasmadan once olusan hata (ornegin GitHub'dan diff alinamadi). */
    public void recordFailure(String repo, int prNumber, String headSha, String errorCode, String errorMessage) {
        repository.save(Analysis.failed(repo, prNumber, headSha, aiProperties.provider(),
                aiProperties.promptVersion(), errorCode, errorMessage));
    }

    public boolean isAlreadyReviewed(String repo, int prNumber, String headSha) {
        return repository.existsByRepoAndPrNumberAndHeadShaAndReviewUrlIsNotNull(repo, prNumber, headSha);
    }

    @Transactional
    public void markReviewPosted(UUID id, String reviewUrl) {
        repository.findById(id).ifPresent(analysis -> analysis.reviewPosted(reviewUrl));
    }

    /** En yeni analizler once. */
    @Transactional(readOnly = true)
    public List<AnalysisSummary> list() {
        return repository.findSummaries(PageRequest.of(0, LIST_LIMIT));
    }

    @Transactional(readOnly = true)
    public AnalysisDetail get(UUID id) {
        return repository.findById(id)
                .map(AnalysisDetail::from)
                .orElseThrow(() -> new ResourceNotFoundException("Analiz bulunamadi: " + id));
    }

    private AiContract.AnalyzeRequest toAiRequest(CreateAnalysisRequest input) {
        List<AiContract.DiffFile> files = input.files().stream()
                .map(file -> new AiContract.DiffFile(file.path(), file.previousPath(), file.status(),
                        file.patch(), file.language(), file.truncated()))
                .toList();
        return new AiContract.AnalyzeRequest(input.repo(), input.prNumber(), input.headSha(), files,
                "diff", aiProperties.provider(), aiProperties.promptVersion());
    }
}
