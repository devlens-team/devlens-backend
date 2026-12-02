package com.devlens.backend.patch;

import com.devlens.backend.github.GitHubApi;
import com.devlens.backend.github.GitHubClient;
import com.devlens.backend.github.GitHubException;
import com.devlens.backend.patch.PatchRejectedException.Reason;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Insan onayi: hazir duzeltmeyi PR'a GitHub onerisi (suggestion) olarak yazar. Branch'e commit
 * atilmaz; onerileri PR sahibi GitHub'da kendisi commit'ler.
 *
 * <p>Yazmadan once PR'in hala acik oldugu ve basinin duzeltmenin uretildigi commit oldugu
 * denetlenir; aksi halde satir numaralari tutmaz.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PatchApprovalService {

    /** Giris kapaliyken onaylayanin adi. */
    static final String LOCAL_USER = "local";

    private final PatchService patchService;
    private final SuggestedPatchRepository patches;
    private final GitHubClient gitHub;
    private final TransactionTemplate transaction;
    /** Su an PR'a yazilan duzeltmeler; ayni duzeltme iki kez yazilmasin. */
    private final Set<UUID> inProgress = ConcurrentHashMap.newKeySet();

    public PatchView approve(UUID patchId, String approver) {
        String who = approver == null || approver.isBlank() ? LOCAL_USER : approver;
        if (!inProgress.add(patchId)) {
            throw new PatchRejectedException(Reason.ALREADY_APPROVED, "This patch is already being posted");
        }
        try {
            PatchView patch = patchService.get(patchId);
            check(patch);
            String url = post(patch, who);
            transaction.executeWithoutResult(status -> patches.findById(patchId)
                    .ifPresent(entity -> entity.approve(who, url)));
            log.info("Duzeltme {} PR'a yazildi: {}", patchId, url);
            return patchService.get(patchId);
        } finally {
            inProgress.remove(patchId);
        }
    }

    private static void check(PatchView patch) {
        if (patch.approvedAt() != null) {
            throw new PatchRejectedException(Reason.ALREADY_APPROVED, "This patch was already posted");
        }
        if (patch.status() != PatchStatus.READY || patch.edits().isEmpty()) {
            throw new PatchRejectedException(Reason.NOT_READY, "Only a ready patch can be approved");
        }
        if (patch.stale()) {
            throw new PatchRejectedException(Reason.STALE,
                    "A newer commit of this pull request was reviewed; generate the patch again");
        }
    }

    private String post(PatchView patch, String approver) {
        String repo = patch.repo();
        int number = patch.prNumber();
        try {
            GitHubApi.PullRequest pullRequest = gitHub.getPullRequest(repo, number);
            if (!"open".equals(pullRequest.state())) {
                throw new PatchRejectedException(Reason.PULL_REQUEST_CLOSED, "The pull request is closed");
            }
            if (!Objects.equals(pullRequest.head().sha(), patch.sourceSha())) {
                throw new PatchRejectedException(Reason.STALE,
                        "The pull request has a newer commit; generate the patch again");
            }
            String content = gitHub.getFileContent(repo, patch.file(), patch.sourceSha());
            String filePatch = gitHub.listFiles(repo, number).stream()
                    .filter(file -> patch.file().equals(file.filename()))
                    .map(GitHubApi.ChangedFile::patch)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse("");
            try {
                return gitHub.createReview(repo, number,
                        SuggestionFormatter.toReview(patch, content, filePatch, approver));
            } catch (GitHubException e) {
                if (e.getStatus() != 422) {
                    throw e;
                }
                log.warn("GitHub oneri satirlarini reddetti, duzeltme tek metin olarak yaziliyor");
                return gitHub.createReview(repo, number, SuggestionFormatter.toSummaryOnlyReview(patch, approver));
            }
        } catch (GitHubException e) {
            log.warn("Duzeltme PR'a yazilamadi: {} #{} {}", repo, number, e.getMessage());
            throw new PatchRejectedException(Reason.GITHUB_UNAVAILABLE,
                    "GitHub could not be reached or refused the comment");
        }
    }
}
