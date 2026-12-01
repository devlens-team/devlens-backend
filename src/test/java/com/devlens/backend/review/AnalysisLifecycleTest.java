package com.devlens.backend.review;

import com.devlens.backend.ai.AiClient;
import com.devlens.backend.ai.AiContract;
import com.devlens.backend.review.dto.AnalysisDetail;
import com.devlens.backend.review.dto.CreateAnalysisRequest;
import com.devlens.backend.review.entity.Analysis;
import com.devlens.backend.review.entity.AnalysisStatus;
import com.devlens.backend.review.entity.PullRequestInfo;
import com.devlens.backend.review.repository.AnalysisRepository;
import com.devlens.backend.review.service.AnalysisService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Kayitlar gercekten commit edilir (test transaction'i yok): analiz surerken baskasinin ne gordugu
 * ancak boyle sinanir. Her test kendi kayitlarini siler.
 */
@SpringBootTest
class AnalysisLifecycleTest {

    private static final String REPO = "devlens-test/lifecycle";
    private static final String SHA = "a1b2c3d4";

    @Autowired
    private AnalysisService analysisService;

    @Autowired
    private AnalysisRepository repository;

    @MockitoBean
    private AiClient aiClient;

    @AfterEach
    void deleteOwnRecords() {
        repository.findAll().stream()
                .filter(analysis -> REPO.equals(analysis.getRepo()))
                .forEach(repository::delete);
    }

    @Test
    void isVisibleAsRunningWhileTheModelWorks() {
        List<AnalysisStatus> seenDuringAnalysis = new ArrayList<>();
        when(aiClient.analyze(any())).thenAnswer(invocation -> {
            ownRecords().forEach(analysis -> seenDuringAnalysis.add(analysis.getStatus()));
            return new AiContract.AnalyzeResponse(SHA,
                    List.of(new AiContract.Finding("f-001", "app/db.py", 1, 1, "sql_injection", "high",
                            "Baslik", "Aciklama", "query", 0.9)),
                    List.of(), "test-model", "gemini", "review_v1", new AiContract.Usage(10, 5, 100));
        });

        AnalysisDetail result = analysisService.create(request(),
                new PullRequestInfo("Baslik", "yazar", "dal"), List.of());

        assertThat(seenDuringAnalysis).containsExactly(AnalysisStatus.RUNNING);
        assertThat(result.status()).isEqualTo(AnalysisStatus.COMPLETED);
        assertThat(result.findings()).singleElement().satisfies(finding -> assertThat(finding.id()).isNotNull());
        AnalysisDetail stored = analysisService.get(result.id());
        assertThat(stored.status()).isEqualTo(AnalysisStatus.COMPLETED);
        assertThat(stored.prTitle()).isEqualTo("Baslik");
        assertThat(stored.findings()).hasSize(1);
        assertThat(ownRecords()).hasSize(1);
    }

    @Test
    void unexpectedErrorDoesNotLeaveTheAnalysisRunning() {
        when(aiClient.analyze(any())).thenThrow(new IllegalStateException("beklenmeyen"));

        assertThatThrownBy(() -> analysisService.create(request()))
                .isInstanceOf(IllegalStateException.class);

        assertThat(ownRecords()).singleElement().satisfies(analysis -> {
            assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.FAILED);
            assertThat(analysis.getErrorCode()).isEqualTo("internal");
        });
    }

    @Test
    void analysisLeftRunningIsMarkedAsInterrupted() {
        repository.save(Analysis.running(REPO, 1, SHA, "gemini", "review_v1"));

        analysisService.failInterrupted();

        assertThat(ownRecords()).singleElement().satisfies(analysis -> {
            assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.FAILED);
            assertThat(analysis.getErrorCode()).isEqualTo("interrupted");
        });
    }

    private List<Analysis> ownRecords() {
        return repository.findAll().stream()
                .filter(analysis -> REPO.equals(analysis.getRepo()))
                .toList();
    }

    private static CreateAnalysisRequest request() {
        return new CreateAnalysisRequest(REPO, 1, SHA, List.of(new CreateAnalysisRequest.File(
                "app/db.py", null, "added", "@@ -0,0 +1 @@\n+query", "python", null)));
    }
}
