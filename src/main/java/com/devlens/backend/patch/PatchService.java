package com.devlens.backend.patch;

import com.devlens.backend.ai.AiClient;
import com.devlens.backend.ai.AiContract;
import com.devlens.backend.settings.ModelSettingService;
import com.devlens.backend.ai.AiProperties;
import com.devlens.backend.ai.AiServiceException;
import com.devlens.backend.common.exception.ResourceNotFoundException;
import com.devlens.backend.github.GitHubClient;
import com.devlens.backend.github.GitHubException;
import com.devlens.backend.patch.PatchRejectedException.Reason;
import com.devlens.backend.review.entity.Analysis;
import com.devlens.backend.review.entity.AnalysisStatus;
import com.devlens.backend.review.entity.Finding;
import com.devlens.backend.review.repository.FindingRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Bir bulgu icin duzeltme onerisi uretir. Dosya PR'in analiz edilen commit'inden okunur, AI servisine
 * gonderilir, donen edit'ler o dosyaya uygulanarak bir kez daha denetlenir ve kaydedilir.
 *
 * <p>AI cagrisi dakikalar surebildigi icin is arka planda calisir; arayuz kaydi RUNNING olarak gorur
 * ve sonucu bekler.
 */
@Slf4j
@Service
public class PatchService {

    static final int LIST_LIMIT = 50;
    /** AI servisinin tek istekteki siniriyla ayni. */
    static final int MAX_FILE_CHARS = 400_000;

    static final String UNUSABLE_REASON =
            "The suggested patch did not match the current code, so it was discarded. Try again.";
    static final String NO_PATCH_REASON = "The model did not suggest a patch.";

    private static final Pattern TEST_FILE = Pattern.compile("^tests?/[A-Za-z0-9_./-]+\\.py$");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<AiContract.Edit>> EDITS = new TypeReference<>() {
    };
    private static final TypeReference<List<AiContract.NewFile>> NEW_FILES = new TypeReference<>() {
    };

    /** Arka plana birakilan isin ihtiyaci; entity'ler transaction disina tasinmaz. */
    record Job(UUID patchId, String repo, String sha, String file, AiContract.Finding finding) {
    }

    private final SuggestedPatchRepository patches;
    private final FindingRepository findings;
    private final GitHubClient gitHub;
    private final AiClient aiClient;
    private final AiProperties aiProperties;
    private final TaskExecutor executor;
    private final TransactionTemplate transaction;
    private final ModelSettingService modelSetting;
    /** Su an duzeltmesi uretilen bulgular. */
    private final Set<UUID> inProgress = ConcurrentHashMap.newKeySet();

    public PatchService(SuggestedPatchRepository patches, FindingRepository findings, GitHubClient gitHub,
                        AiClient aiClient, AiProperties aiProperties,
                        @Qualifier("reviewExecutor") TaskExecutor executor, TransactionTemplate transaction,
                        ModelSettingService modelSetting) {
        this.patches = patches;
        this.findings = findings;
        this.gitHub = gitHub;
        this.aiClient = aiClient;
        this.aiProperties = aiProperties;
        this.executor = executor;
        this.transaction = transaction;
        this.modelSetting = modelSetting;
    }

    /** RUNNING kaydini olusturur, uretimi arka plana birakir ve kaydi dondurur. */
    public PatchView generate(UUID findingId) {
        if (!inProgress.add(findingId)) {
            throw new PatchRejectedException(Reason.ALREADY_RUNNING, "A patch is already being generated");
        }
        boolean queued = false;
        try {
            Job job = transaction.execute(status -> start(findingId));
            try {
                executor.execute(() -> {
                    try {
                        run(job);
                    } catch (RuntimeException e) {
                        log.error("Duzeltme uretimi beklenmedik sekilde durdu: {}", job.patchId(), e);
                        finish(job.patchId(), patch -> patch.fail("internal", "Unexpected error"));
                    } finally {
                        inProgress.remove(findingId);
                    }
                });
                queued = true;
            } catch (TaskRejectedException e) {
                finish(job.patchId(), patch -> patch.fail("busy", "Too many jobs are waiting"));
                throw new PatchRejectedException(Reason.BUSY, "Too many jobs are waiting, try again later");
            }
            // Ayni siniftan cagrildigi icin get'in @Transactional'i devreye girmez.
            return transaction.execute(status -> get(job.patchId()));
        } finally {
            if (!queued) {
                inProgress.remove(findingId);
            }
        }
    }

    private Job start(UUID findingId) {
        Finding finding = findings.findWithAnalysis(findingId)
                .orElseThrow(() -> new ResourceNotFoundException("Finding not found: " + findingId));
        Analysis analysis = finding.getAnalysis();
        if (analysis.getStatus() != AnalysisStatus.COMPLETED) {
            throw new PatchRejectedException(Reason.NOT_COMPLETED, "The review of this finding is not completed");
        }
        SuggestedPatch patch = patches.save(SuggestedPatch.running(finding, analysis));
        AiContract.Finding aiFinding = new AiContract.Finding(finding.getExternalId(), finding.getFilePath(),
                finding.getLineStart(), finding.getLineEnd(), finding.getCategory(), finding.getSeverity(),
                finding.getTitle(), finding.getExplanation(), finding.getEvidence(), finding.getConfidence());
        return new Job(patch.getId(), analysis.getRepo(), analysis.getHeadSha(), finding.getFilePath(), aiFinding);
    }

    void run(Job job) {
        String content;
        try {
            content = gitHub.getFileContent(job.repo(), job.file(), job.sha());
        } catch (GitHubException e) {
            log.warn("Duzeltme icin dosya okunamadi: {} {}", job.repo(), e.getMessage());
            finish(job.patchId(), patch -> patch.fail("github_error", e.getMessage()));
            return;
        }
        if (content.length() > MAX_FILE_CHARS) {
            finish(job.patchId(), patch -> patch.fail("too_large", "The file is too large for a patch"));
            return;
        }

        AiContract.Patch result;
        try {
            result = aiClient.patch(new AiContract.PatchRequest(job.finding(), job.sha(),
                    List.of(new AiContract.ContextFile(job.file(), content, "full_file")),
                    aiProperties.provider(), aiProperties.patchPromptVersion(), modelSetting.selected()));
        } catch (AiServiceException e) {
            log.warn("Duzeltme uretilemedi: {} ({})", job.repo(), e.getCode());
            finish(job.patchId(), patch -> patch.fail(e.getCode(), e.getMessage()));
            return;
        }

        AiContract.Usage usage = result.usage();
        SuggestedPatch.Usage recorded = new SuggestedPatch.Usage(result.model(),
                usage == null ? null : usage.inputTokens(), usage == null ? null : usage.outputTokens(),
                usage == null ? null : usage.latencyMs());
        List<AiContract.Edit> edits = result.edits() == null ? List.of() : result.edits();
        List<AiContract.NewFile> newFiles = result.newFiles() == null ? List.of() : result.newFiles();

        if (!"ok".equals(result.status())) {
            String reason = blankToNull(result.reason());
            finish(job.patchId(), patch -> patch.noPatch(reason == null ? NO_PATCH_REASON : reason,
                    result.explanation(), recorded));
        } else if (!applies(edits, newFiles, job.file(), content)) {
            // Kontrat kurali: AI denetlemis olsa da backend uygulanabilirligi tekrar kontrol eder.
            log.warn("AI'in onerdigi duzeltme dosyaya uymadi: {}", job.patchId());
            finish(job.patchId(), patch -> patch.noPatch(UNUSABLE_REASON, UNUSABLE_REASON, recorded));
        } else {
            String editsJson = JSON.writeValueAsString(edits);
            String newFilesJson = JSON.writeValueAsString(newFiles);
            finish(job.patchId(), patch -> patch.ready(result.explanation(), editsJson, newFilesJson, recorded));
        }
    }

    /** Her edit tek dosyaya ait olmali ve sirayla uygulandiginda blogu tam bir kez bulmali. */
    static boolean applies(List<AiContract.Edit> edits, List<AiContract.NewFile> newFiles, String file,
                           String content) {
        if (edits.isEmpty()) {
            return false;
        }
        String current = content;
        for (AiContract.Edit edit : edits) {
            if (edit == null || !file.equals(edit.path()) || edit.search() == null || edit.search().isEmpty()
                    || edit.replace() == null) {
                return false;
            }
            int first = current.indexOf(edit.search());
            if (first < 0 || current.indexOf(edit.search(), first + 1) >= 0) {
                return false;
            }
            current = current.substring(0, first) + edit.replace() + current.substring(first + edit.search().length());
        }
        for (AiContract.NewFile newFile : newFiles) {
            if (newFile == null || newFile.path() == null || !TEST_FILE.matcher(newFile.path()).matches()
                    || List.of(newFile.path().split("/")).contains("..") || newFile.content() == null) {
                return false;
            }
        }
        return true;
    }

    @Transactional(readOnly = true)
    public PatchView get(UUID patchId) {
        SuggestedPatch patch = patches.findById(patchId)
                .orElseThrow(() -> new ResourceNotFoundException("Patch not found: " + patchId));
        return toView(patch, heads(List.of(patch)));
    }

    /** Bulgunun en yeni duzeltmesi. */
    @Transactional(readOnly = true)
    public PatchView latestFor(UUID findingId) {
        SuggestedPatch patch = patches.findFirstByFindingIdOrderByCreatedAtDesc(findingId)
                .orElseThrow(() -> new ResourceNotFoundException("No patch for finding: " + findingId));
        return toView(patch, heads(List.of(patch)));
    }

    /** En yeni duzeltmeler once (Patch history). */
    @Transactional(readOnly = true)
    public List<PatchView> list() {
        List<SuggestedPatch> recent = patches.findRecent(PageRequest.of(0, LIST_LIMIT));
        Map<String, String> heads = heads(recent);
        return recent.stream().map(patch -> toView(patch, heads)).toList();
    }

    /** Yarim kalan uretimleri FAILED yapar; kuyruk bellekte oldugu icin devam ettirilemezler. */
    @Transactional
    public int failInterrupted() {
        List<SuggestedPatch> interrupted = patches.findByStatus(PatchStatus.RUNNING);
        interrupted.forEach(patch -> patch.fail("interrupted", "The backend stopped while the patch was generated"));
        return interrupted.size();
    }

    /** PR basina en son analiz edilen commit: "repo#pr" -> sha. */
    private Map<String, String> heads(Collection<SuggestedPatch> list) {
        Set<String> repos = list.stream().map(patch -> patch.getAnalysis().getRepo()).collect(Collectors.toSet());
        Map<String, String> heads = new HashMap<>();
        if (repos.isEmpty()) {
            return heads;
        }
        for (SuggestedPatchRepository.PullRequestHead head : patches.findHeads(repos)) {
            heads.putIfAbsent(head.getRepo() + "#" + head.getPrNumber(), head.getHeadSha());
        }
        return heads;
    }

    private static PatchView toView(SuggestedPatch patch, Map<String, String> heads) {
        Analysis analysis = patch.getAnalysis();
        Finding finding = patch.getFinding();
        String head = heads.get(analysis.getRepo() + "#" + analysis.getPrNumber());
        boolean stale = head != null && !head.equals(patch.getSourceSha());
        return new PatchView(patch.getId(), finding.getId(), analysis.getId(), analysis.getRepo(),
                analysis.getPrNumber(), finding.getFilePath(), finding.getTitle(), finding.getSeverity(),
                patch.getSourceSha(), patch.getStatus(), stale, patch.getReason(), patch.getExplanation(),
                read(patch.getEdits(), EDITS), read(patch.getNewFiles(), NEW_FILES), patch.getModel(),
                patch.getLatencyMs(), patch.getErrorCode(), patch.getErrorMessage(), patch.getCreatedAt(),
                patch.getApprovedBy(), patch.getApprovedAt(), patch.getReviewUrl());
    }

    private static <T> List<T> read(String json, TypeReference<List<T>> type) {
        return json == null || json.isBlank() ? List.of() : JSON.readValue(json, type);
    }

    private void finish(UUID patchId, Consumer<SuggestedPatch> change) {
        transaction.executeWithoutResult(status -> patches.findById(patchId).ifPresent(change));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
