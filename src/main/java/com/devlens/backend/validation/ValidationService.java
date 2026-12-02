package com.devlens.backend.validation;

import com.devlens.backend.common.exception.ResourceNotFoundException;
import com.devlens.backend.github.GitHubClient;
import com.devlens.backend.github.GitHubException;
import com.devlens.backend.patch.PatchService;
import com.devlens.backend.patch.PatchStatus;
import com.devlens.backend.patch.PatchView;
import com.devlens.backend.patch.SuggestedPatch;
import com.devlens.backend.patch.SuggestedPatchRepository;
import com.devlens.backend.review.entity.Analysis;
import com.devlens.backend.review.entity.Finding;
import com.devlens.backend.validation.ValidationRejectedException.Reason;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Duzeltmeyi sandbox'ta test eder: depo duzeltmenin uretildigi commit'ten indirilir, duzeltme uygulanir
 * ve testler ag kapali bir kapsayicida calistirilir. Duzeltmeyle yeni bir test geldiyse o test
 * duzeltilmemis kodda da calistirilir; basarisiz olmasi testin hatayi yakaladigini gosterir.
 */
@Slf4j
@Service
public class ValidationService {

    static final int LIST_LIMIT = 50;
    private static final Pattern COUNT = Pattern.compile("(\\d+) (passed|failed|errors?)\\b");

    private final ValidationRepository validations;
    private final SuggestedPatchRepository patches;
    private final PatchService patchService;
    private final GitHubClient gitHub;
    private final SandboxRunner sandbox;
    private final SandboxProperties properties;
    private final TaskExecutor executor;
    private final TransactionTemplate transaction;

    private final Set<UUID> inProgress = ConcurrentHashMap.newKeySet();

    public ValidationService(ValidationRepository validations, SuggestedPatchRepository patches,
                             PatchService patchService, GitHubClient gitHub, SandboxRunner sandbox,
                             SandboxProperties properties, @Qualifier("sandboxExecutor") TaskExecutor executor,
                             TransactionTemplate transaction) {
        this.validations = validations;
        this.patches = patches;
        this.patchService = patchService;
        this.gitHub = gitHub;
        this.sandbox = sandbox;
        this.properties = properties;
        this.executor = executor;
        this.transaction = transaction;
    }

    private record Job(UUID validationId, PatchView patch) {
    }

    /** RUNNING kaydini olusturur, testleri arka plana birakir ve kaydi dondurur. */
    public ValidationView start(UUID patchId) {
        if (!inProgress.add(patchId)) {
            throw new ValidationRejectedException(Reason.ALREADY_RUNNING, "This patch is already being validated");
        }
        boolean queued = false;
        try {
            PatchView patch = transaction.execute(status -> patchService.get(patchId));
            if (patch.status() != PatchStatus.READY) {
                throw new ValidationRejectedException(Reason.NOT_READY, "Only a ready patch can be validated");
            }
            if (!sandbox.available()) {
                throw new ValidationRejectedException(Reason.SANDBOX_UNAVAILABLE,
                        "Docker is not running or the sandbox image is missing");
            }
            UUID id = transaction.execute(status -> validations.save(
                    Validation.running(patches.getReferenceById(patchId))).getId());
            Job job = new Job(id, patch);
            try {
                executor.execute(() -> {
                    try {
                        run(job);
                    } catch (RuntimeException e) {
                        log.error("Dogrulama beklenmedik sekilde durdu: {}", id, e);
                        update(id, validation -> validation.fail("internal", "Unexpected error"));
                    } finally {
                        inProgress.remove(patchId);
                    }
                });
                queued = true;
            } catch (TaskRejectedException e) {
                update(id, validation -> validation.fail("busy", "Too many validations are waiting"));
                throw new ValidationRejectedException(Reason.BUSY, "Too many validations are waiting, try again later");
            }
            return get(id);
        } finally {
            if (!queued) {
                inProgress.remove(patchId);
            }
        }
    }

    void run(Job job) {
        Path workspace = null;
        try {
            workspace = Files.createTempDirectory("devlens-validation-");
            Validation.Outcome outcome = test(job.patch(), workspace);
            update(job.validationId(), validation -> validation.finish(outcome));
        } catch (SandboxException e) {
            log.warn("Dogrulama tamamlanamadi: {} ({})", job.validationId(), e.getCode());
            update(job.validationId(), validation -> validation.fail(e.getCode(), e.getMessage()));
        } catch (GitHubException e) {
            log.warn("Dogrulama icin depo indirilemedi: {}", job.patch().repo());
            update(job.validationId(), validation -> validation.fail("github_error",
                    "The repository could not be downloaded from GitHub"));
        } catch (IOException | UncheckedIOException e) {
            log.warn("Dogrulama klasoru hazirlanamadi: {}", job.validationId(), e);
            update(job.validationId(), validation -> validation.fail("workspace_error",
                    "The sandbox files could not be prepared"));
        } finally {
            SourceTree.delete(workspace);
        }
    }

    private Validation.Outcome test(PatchView patch, Path workspace) throws IOException {
        byte[] archive = gitHub.downloadArchive(patch.repo(), patch.sourceSha(), properties.maxArchiveBytes());
        Path original = workspace.resolve("original");
        Path patched = workspace.resolve("patched");
        Files.createDirectories(original);
        SourceTree.extract(archive, original);
        SourceTree.copy(original, patched);
        SourceTree.applyEdits(patched, patch.edits());
        SourceTree.addFiles(patched, patch.newFiles());

        Path deps = null;
        boolean depsInstalled = false;
        String depsProblem = null;
        Path requirements = original.resolve("requirements.txt");
        if (Files.isRegularFile(requirements)) {
            Path target = workspace.resolve("deps");
            SandboxRunner.Run install = sandbox.install(requirements, target);
            if (install.exitCode() == 0 && !install.timedOut() && Files.isDirectory(target)) {
                deps = target;
                depsInstalled = true;
            } else {
                depsProblem = "Dependencies could not be installed; only prebuilt packages (wheels) are allowed.";
            }
        }

        SandboxRunner.Run after = sandbox.test(patched, deps, List.of());
        if (after.timedOut()) {
            throw new SandboxException("timeout", "The tests did not finish in "
                    + properties.testTimeout().toSeconds() + " seconds");
        }

        Integer beforeExit = null;
        String beforeLog = null;
        if (!patch.newFiles().isEmpty()) {
            // Yeni test duzeltilmemis koda eklenir; yalnizca o test calistirilir.
            SourceTree.addFiles(original, patch.newFiles());
            List<String> paths = patch.newFiles().stream().map(file -> file.path()).toList();
            SandboxRunner.Run before = sandbox.test(original, deps, paths);
            beforeExit = before.timedOut() ? null : before.exitCode();
            beforeLog = before.output();
        }

        int[] counts = counts(after.output());
        ValidationStatus status = switch (after.exitCode()) {
            case 0 -> ValidationStatus.PASSED;
            case 5 -> ValidationStatus.NO_TESTS;
            default -> ValidationStatus.FAILED;
        };
        String errorCode = null;
        String message = depsProblem;
        if (after.exitCode() >= 2 && after.exitCode() <= 4) {
            errorCode = "not_collected";
            message = "pytest could not collect or run the tests." + (depsProblem == null ? "" : " " + depsProblem);
        } else if (depsProblem != null) {
            errorCode = "deps_failed";
        }
        return new Validation.Outcome(status, depsInstalled, after.exitCode(), counts[0], counts[1], after.output(),
                beforeExit, beforeLog, errorCode, message);
    }

    /** pytest ozet satirindan gecen ve basarisiz (hata dahil) test sayilari. */
    static int[] counts(String output) {
        int passed = 0;
        int failed = 0;
        String[] lines = output.strip().split("\n");
        String summary = lines.length == 0 ? "" : lines[lines.length - 1];
        Matcher matcher = COUNT.matcher(summary);
        while (matcher.find()) {
            int value = Integer.parseInt(matcher.group(1));
            if (matcher.group(2).equals("passed")) {
                passed += value;
            } else {
                failed += value;
            }
        }
        return new int[]{passed, failed};
    }

    @Transactional(readOnly = true)
    public ValidationView get(UUID id) {
        return validations.findWithPatch(id).map(ValidationService::toView)
                .orElseThrow(() -> new ResourceNotFoundException("Validation not found: " + id));
    }

    /** Duzeltmenin en yeni dogrulamasi. */
    @Transactional(readOnly = true)
    public ValidationView latestFor(UUID patchId) {
        return validations.findByPatch(patchId, PageRequest.of(0, 1)).stream().findFirst()
                .map(ValidationService::toView)
                .orElseThrow(() -> new ResourceNotFoundException("No validation for patch: " + patchId));
    }

    @Transactional(readOnly = true)
    public List<ValidationView> list() {
        return validations.findRecent(PageRequest.of(0, LIST_LIMIT)).stream().map(ValidationService::toView).toList();
    }

    /** Yarim kalan dogrulamalari ERROR yapar; kuyruk bellekte oldugu icin devam ettirilemezler. */
    @Transactional
    public int failInterrupted() {
        List<Validation> interrupted = validations.findByStatus(ValidationStatus.RUNNING);
        interrupted.forEach(validation -> validation.fail("interrupted",
                "The backend stopped while the patch was being validated"));
        return interrupted.size();
    }

    private void update(UUID id, Consumer<Validation> change) {
        transaction.executeWithoutResult(status -> validations.findById(id).ifPresent(change));
    }

    private static ValidationView toView(Validation validation) {
        SuggestedPatch patch = validation.getPatch();
        Analysis analysis = patch.getAnalysis();
        Finding finding = patch.getFinding();
        Integer before = validation.getBeforeExit();
        Boolean catches = before == null ? null : before == 1 ? Boolean.TRUE : before == 0 ? Boolean.FALSE : null;
        return new ValidationView(validation.getId(), patch.getId(), finding.getId(), analysis.getId(),
                analysis.getRepo(), analysis.getPrNumber(), finding.getFilePath(), finding.getTitle(),
                finding.getSeverity(), validation.getSourceSha(), validation.getStatus(),
                validation.isDepsInstalled(), validation.getTestsPassed(), validation.getTestsFailed(),
                validation.getAfterExit(), validation.getAfterLog(), catches, validation.getBeforeExit(),
                validation.getBeforeLog(), validation.getErrorCode(), validation.getErrorMessage(),
                validation.getDurationMs(), validation.getCreatedAt(), validation.getFinishedAt());
    }
}
