package com.devlens.backend.validation;

import com.devlens.backend.ai.AiClient;
import com.devlens.backend.ai.AiContract;
import com.devlens.backend.github.GitHubClient;
import com.devlens.backend.patch.PatchService;
import com.devlens.backend.patch.PatchStatus;
import com.devlens.backend.patch.PatchView;
import com.devlens.backend.review.dto.AnalysisDetail;
import com.devlens.backend.review.dto.CreateAnalysisRequest;
import com.devlens.backend.review.repository.AnalysisRepository;
import com.devlens.backend.review.service.AnalysisService;
import com.devlens.backend.validation.ValidationRejectedException.Reason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Testler gercek Docker sandbox'inda calisir; Docker ya da devlens-sandbox imaji yoksa atlanir.
 * GitHub ve AI sahtedir. Kayitlar commit edilir; her test kendi analizlerini siler.
 */
@SpringBootTest
class ValidationServiceTest {

    private static final String REPO = "devlens-test/validation";
    private static final String SHA = "a1b2c3d4";
    private static final String FILE = "app/calc.py";
    private static final String BUGGY = "def add(a, b):\n    return a - b\n";
    private static final String EVIDENCE = "return a - b";
    private static final AiContract.NewFile TEST = new AiContract.NewFile("tests/test_calc.py",
            "from app.calc import add\n\n\ndef test_add():\n    assert add(2, 3) == 5\n");

    @Autowired
    private ValidationService validationService;

    @Autowired
    private PatchService patchService;

    @Autowired
    private AnalysisService analysisService;

    @Autowired
    private AnalysisRepository analyses;

    @Autowired
    private SandboxRunner sandbox;

    @MockitoBean
    private AiClient aiClient;

    @MockitoBean
    private GitHubClient gitHub;

    @AfterEach
    void deleteOwnRecords() {
        analyses.findAll().stream()
                .filter(analysis -> REPO.equals(analysis.getRepo()))
                .forEach(analyses::delete);
    }

    @Test
    void fixedCodePassesAndTheNewTestCatchesTheBug() throws IOException {
        assumeThat(sandbox.available()).as("Docker ve devlens-sandbox imaji").isTrue();
        PatchView patch = readyPatch(List.of(new AiContract.Edit(FILE, EVIDENCE, "return a + b")), List.of(TEST));
        repository(Map.of(FILE, BUGGY));

        ValidationView started = validationService.start(patch.id());
        assertThat(started.status()).isIn(ValidationStatus.RUNNING, ValidationStatus.PASSED);

        ValidationView done = awaitDone(patch.id());
        assertThat(done.status()).as(done.afterLog()).isEqualTo(ValidationStatus.PASSED);
        assertThat(done.testsPassed()).isEqualTo(1);
        assertThat(done.testsFailed()).isZero();
        assertThat(done.testCatchesBug()).as(done.beforeLog()).isTrue();
        assertThat(done.durationMs()).isNotNull();
        assertThat(validationService.list()).extracting(ValidationView::id).contains(done.id());
    }

    @Test
    void wrongFixFailsTheTests() throws IOException {
        assumeThat(sandbox.available()).as("Docker ve devlens-sandbox imaji").isTrue();
        PatchView patch = readyPatch(List.of(new AiContract.Edit(FILE, EVIDENCE, "return a * b")), List.of(TEST));
        repository(Map.of(FILE, BUGGY));

        validationService.start(patch.id());

        ValidationView done = awaitDone(patch.id());
        assertThat(done.status()).isEqualTo(ValidationStatus.FAILED);
        assertThat(done.testsFailed()).isEqualTo(1);
        assertThat(done.afterLog()).contains("assert");
    }

    @Test
    void repositoryWithoutTestsReportsNoTests() throws IOException {
        assumeThat(sandbox.available()).as("Docker ve devlens-sandbox imaji").isTrue();
        PatchView patch = readyPatch(List.of(new AiContract.Edit(FILE, EVIDENCE, "return a + b")), List.of());
        repository(Map.of(FILE, BUGGY));

        validationService.start(patch.id());

        ValidationView done = awaitDone(patch.id());
        assertThat(done.status()).isEqualTo(ValidationStatus.NO_TESTS);
        assertThat(done.testCatchesBug()).isNull();
    }

    @Test
    void sandboxDoesNotReachTheNetwork() throws IOException {
        assumeThat(sandbox.available()).as("Docker ve devlens-sandbox imaji").isTrue();
        AiContract.NewFile network = new AiContract.NewFile("tests/test_network.py", """
                import socket


                def test_no_network():
                    socket.create_connection(("1.1.1.1", 53), timeout=3)
                """);
        PatchView patch = readyPatch(List.of(new AiContract.Edit(FILE, EVIDENCE, "return a + b")), List.of(network));
        repository(Map.of(FILE, BUGGY));

        validationService.start(patch.id());

        ValidationView done = awaitDone(patch.id());
        assertThat(done.status()).isEqualTo(ValidationStatus.FAILED);
        assertThat(done.afterLog()).containsAnyOf("Network is unreachable", "OSError", "timed out");
    }

    @Test
    void codeThatChangedSinceThePatchIsReported() throws IOException {
        assumeThat(sandbox.available()).as("Docker ve devlens-sandbox imaji").isTrue();
        PatchView patch = readyPatch(List.of(new AiContract.Edit(FILE, EVIDENCE, "return a + b")), List.of(TEST));
        repository(Map.of(FILE, "def add(a, b):\n    return b - a\n"));

        validationService.start(patch.id());

        ValidationView done = awaitDone(patch.id());
        assertThat(done.status()).isEqualTo(ValidationStatus.ERROR);
        assertThat(done.errorCode()).isEqualTo("patch_mismatch");
    }

    @Test
    void onlyAReadyPatchCanBeValidated() {
        UUID findingId = reviewedFinding();
        when(gitHub.getFileContent(REPO, FILE, SHA)).thenReturn(BUGGY);
        when(aiClient.patch(any())).thenReturn(new AiContract.Patch("f-001", SHA, "no_patch", "No safe fix",
                List.of(), List.of(), null, "test-model", new AiContract.Usage(1, 1, 1)));
        patchService.generate(findingId);
        PatchView patch = awaitPatch(findingId);

        assertThatThrownBy(() -> validationService.start(patch.id()))
                .isInstanceOfSatisfying(ValidationRejectedException.class,
                        e -> assertThat(e.getReason()).isEqualTo(Reason.NOT_READY));
    }

    @Test
    void pytestSummaryIsCounted() {
        assertThat(ValidationService.counts("..F\n1 failed, 2 passed in 0.05s\n")).containsExactly(2, 1);
        assertThat(ValidationService.counts("E\n1 error in 0.01s")).containsExactly(0, 1);
        assertThat(ValidationService.counts("no tests ran in 0.01s")).containsExactly(0, 0);
    }

    private PatchView readyPatch(List<AiContract.Edit> edits, List<AiContract.NewFile> newFiles) {
        UUID findingId = reviewedFinding();
        when(gitHub.getFileContent(REPO, FILE, SHA)).thenReturn(BUGGY);
        when(aiClient.patch(any())).thenReturn(new AiContract.Patch("f-001", SHA, "ok", null, edits, newFiles,
                "Adds the numbers", "test-model", new AiContract.Usage(20, 10, 300)));
        patchService.generate(findingId);
        PatchView patch = awaitPatch(findingId);
        assertThat(patch.status()).as(patch.errorMessage()).isEqualTo(PatchStatus.READY);
        return patch;
    }

    private UUID reviewedFinding() {
        when(aiClient.analyze(any())).thenReturn(new AiContract.AnalyzeResponse(SHA,
                List.of(new AiContract.Finding("f-001", FILE, 2, 2, "logic_error", "high",
                        "Wrong operator", "add subtracts", EVIDENCE, 0.9)),
                List.of(), "test-model", "gemini", "review_v1", new AiContract.Usage(10, 5, 100)));
        AnalysisDetail detail = analysisService.create(new CreateAnalysisRequest(REPO, 1, SHA,
                List.of(new CreateAnalysisRequest.File(FILE, null, "added",
                        "@@ -0,0 +1,2 @@\n+def add(a, b):\n+    " + EVIDENCE, "python", null))));
        return detail.findings().getFirst().id();
    }

    /** GitHub'in zipball yaniti gibi: tum dosyalar tek bir ust klasorun altinda. */
    private void repository(Map<String, String> files) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("devlens-test-validation-" + SHA + "/"));
            for (Map.Entry<String, String> file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry("devlens-test-validation-" + SHA + "/" + file.getKey()));
                zip.write(file.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
        when(gitHub.downloadArchive(eq(REPO), eq(SHA), anyLong())).thenReturn(bytes.toByteArray());
    }

    private PatchView awaitPatch(UUID findingId) {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            PatchView view = patchService.latestFor(findingId);
            if (view.status() != PatchStatus.RUNNING) {
                return view;
            }
            sleep();
        }
        throw new AssertionError("Patch did not finish in time");
    }

    private ValidationView awaitDone(UUID patchId) {
        long deadline = System.currentTimeMillis() + 120_000;
        while (System.currentTimeMillis() < deadline) {
            ValidationView view = validationService.latestFor(patchId);
            if (view.status() != ValidationStatus.RUNNING) {
                return view;
            }
            sleep();
        }
        throw new AssertionError("Validation did not finish in time");
    }

    private static void sleep() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
