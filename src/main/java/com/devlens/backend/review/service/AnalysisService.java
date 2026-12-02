package com.devlens.backend.review.service;

import com.devlens.backend.settings.ModelSettingService;
import com.devlens.backend.ai.AiClient;
import com.devlens.backend.ai.AiContract;
import com.devlens.backend.ai.AiProperties;
import com.devlens.backend.ai.AiServiceException;
import com.devlens.backend.common.exception.ResourceNotFoundException;
import com.devlens.backend.review.dto.AnalysisDetail;
import com.devlens.backend.review.dto.AnalysisSummary;
import com.devlens.backend.review.dto.CreateAnalysisRequest;
import com.devlens.backend.review.entity.Analysis;
import com.devlens.backend.review.entity.AnalysisStatus;
import com.devlens.backend.review.entity.PullRequestInfo;
import com.devlens.backend.review.entity.SkippedFile;
import com.devlens.backend.review.repository.AnalysisRepository;
import com.devlens.backend.review.repository.FindingCount;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisService {

    private static final int LIST_LIMIT = 50;

    /** RUNNING olarak kaydedilmis, sonucu beklenen analiz. */
    public record Started(UUID id, AiContract.AnalyzeRequest request) {
    }

    private final AiClient aiClient;
    private final AiProperties aiProperties;
    private final AnalyzeResponseValidator validator;
    private final AnalysisRepository repository;
    private final TransactionTemplate transaction;
    private final ModelSettingService modelSetting;

    /**
     * Analizi RUNNING olarak kaydeder, diff'i AI servisine gonderir ve sonucu ayni kayda yazar.
     * Hata olursa kayit FAILED olur.
     * Bilerek @Transactional degil: AI cagrisi uzun surer, bu sirada veritabani baglantisi tutulmaz.
     */
    public AnalysisDetail create(CreateAnalysisRequest input) {
        return create(input, PullRequestInfo.UNKNOWN, List.of());
    }

    /** notSent: AI servisine hic gonderilmeyen dosyalar; sonuca atlanan dosya olarak eklenir. */
    public AnalysisDetail create(CreateAnalysisRequest input, PullRequestInfo pullRequest,
                                 List<SkippedFile> notSent) {
        return complete(start(input, pullRequest), notSent);
    }

    /** RUNNING kaydini olusturur; sonucu complete ya da abort yazar. */
    public Started start(CreateAnalysisRequest input, PullRequestInfo pullRequest) {
        AiContract.AnalyzeRequest request = toAiRequest(input);
        Analysis analysis = Analysis.running(request.repo(), request.prNumber(), request.headSha(),
                request.provider(), request.promptVersion());
        analysis.describePullRequest(pullRequest);
        return new Started(repository.save(analysis).getId(), request);
    }

    /** Baslamis analizi AI servisine gonderir ve sonucu yazar. */
    public AnalysisDetail complete(Started started, List<SkippedFile> notSent) {
        UUID id = started.id();
        AiContract.AnalyzeRequest request = started.request();
        try {
            AnalyzeResponseValidator.Result result = validator.validate(request, aiClient.analyze(request));
            List<SkippedFile> skipped = new ArrayList<>(result.skippedFiles());
            skipped.addAll(notSent);
            return finish(id, analysis -> analysis.complete(result.model(), result.inputTokens(),
                    result.outputTokens(), result.latencyMs(), result.findings(), skipped));
        } catch (AiServiceException e) {
            log.warn("Analiz basarisiz: {} PR #{} ({})", request.repo(), request.prNumber(), e.getCode(), e);
            return finish(id, analysis -> analysis.fail(e.getCode(), e.getMessage()));
        } catch (RuntimeException e) {
            // Kayit RUNNING durumunda asili kalmasin.
            finish(id, analysis -> analysis.fail("internal", "Beklenmeyen bir hata olustu"));
            throw e;
        }
    }

    /** Baslamis ama calistirilamayan analiz. */
    public void abort(Started started, String errorCode, String errorMessage) {
        finish(started.id(), analysis -> analysis.fail(errorCode, errorMessage));
    }

    /** AI servisine ulasmadan once olusan hata (ornegin GitHub'dan diff alinamadi). */
    public void recordFailure(String repo, int prNumber, String headSha, PullRequestInfo pullRequest,
                              String errorCode, String errorMessage) {
        Analysis analysis = Analysis.running(repo, prNumber, headSha, aiProperties.provider(),
                aiProperties.promptVersion());
        analysis.describePullRequest(pullRequest);
        analysis.fail(errorCode, errorMessage);
        repository.save(analysis);
    }

    /**
     * Uygulama kapanirken yarim kalan analizleri FAILED yapar; kuyruk bellekte oldugu icin devam
     * ettirilemezler. Yalnizca acilista cagrilir.
     */
    @Transactional
    public int failInterrupted() {
        List<Analysis> interrupted = repository.findByStatus(AnalysisStatus.RUNNING);
        interrupted.forEach(analysis ->
                analysis.fail("interrupted", "Backend kapandigi icin analiz yarim kaldi"));
        return interrupted.size();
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
        List<Analysis> analyses = repository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, LIST_LIMIT));
        Map<UUID, List<FindingCount>> counts = repository
                .countFindings(analyses.stream().map(Analysis::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(FindingCount::getAnalysisId));
        return analyses.stream()
                .map(analysis -> AnalysisSummary.from(analysis,
                        counts.getOrDefault(analysis.getId(), List.of())))
                .toList();
    }

    @Transactional(readOnly = true)
    public AnalysisDetail get(UUID id) {
        return repository.findById(id)
                .map(AnalysisDetail::from)
                .orElseThrow(() -> new ResourceNotFoundException("Analiz bulunamadi: " + id));
    }

    private AnalysisDetail finish(UUID id, Consumer<Analysis> outcome) {
        return transaction.execute(status -> {
            Analysis analysis = repository.findById(id).orElseThrow();
            outcome.accept(analysis);
            // Yeni bulgularin kimligi yanitta dolu olsun.
            repository.flush();
            return AnalysisDetail.from(analysis);
        });
    }

    private AiContract.AnalyzeRequest toAiRequest(CreateAnalysisRequest input) {
        List<AiContract.DiffFile> files = input.files().stream()
                .map(file -> new AiContract.DiffFile(file.path(), file.previousPath(), file.status(),
                        file.patch(), file.language(), file.truncated()))
                .toList();
        return new AiContract.AnalyzeRequest(input.repo(), input.prNumber(), input.headSha(), files,
                "diff", aiProperties.provider(), aiProperties.promptVersion(), modelSetting.selected());
    }
}
