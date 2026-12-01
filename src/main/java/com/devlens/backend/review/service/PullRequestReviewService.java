package com.devlens.backend.review.service;

import com.devlens.backend.github.GitHubApi;
import com.devlens.backend.github.GitHubClient;
import com.devlens.backend.github.GitHubException;
import com.devlens.backend.review.dto.AnalysisDetail;
import com.devlens.backend.review.dto.CreateAnalysisRequest;
import com.devlens.backend.review.entity.AnalysisStatus;
import com.devlens.backend.review.entity.PullRequestInfo;
import com.devlens.backend.review.entity.SkippedFile;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** GitHub'daki bir PR'i bastan sona isler: dosyalari ceker, analiz ettirir, yorum yazar. */
@Slf4j
@Service
public class PullRequestReviewService {

    /** Kontrattaki AnalyzeRequest.files ust siniri. */
    static final int MAX_FILES = 300;

    private static final Map<String, String> LANGUAGES = Map.ofEntries(
            Map.entry("py", "python"), Map.entry("java", "java"), Map.entry("js", "javascript"),
            Map.entry("jsx", "javascript"), Map.entry("ts", "typescript"), Map.entry("tsx", "typescript"),
            Map.entry("sql", "sql"), Map.entry("go", "go"), Map.entry("rb", "ruby"), Map.entry("php", "php"),
            Map.entry("cs", "csharp"), Map.entry("yml", "yaml"), Map.entry("yaml", "yaml"),
            Map.entry("json", "json"), Map.entry("md", "markdown"));

    public enum Submission {
        ACCEPTED, DUPLICATE, BUSY
    }

    private final GitHubClient gitHub;
    private final AnalysisService analysisService;
    private final TaskExecutor executor;
    /** Su an islenen commit'ler. Uygulama tek kopya calistigi icin bellekte tutmak yeterli. */
    private final Set<String> inProgress = ConcurrentHashMap.newKeySet();

    public PullRequestReviewService(GitHubClient gitHub, AnalysisService analysisService,
                                    @Qualifier("reviewExecutor") TaskExecutor executor) {
        this.gitHub = gitHub;
        this.analysisService = analysisService;
        this.executor = executor;
    }

    /** Analizi arka plana birakir. */
    public Submission submit(String repo, int prNumber, String headSha) {
        String key = repo + "#" + prNumber + "@" + headSha;
        if (!inProgress.add(key)) {
            return Submission.DUPLICATE;
        }
        try {
            executor.execute(() -> {
                try {
                    review(repo, prNumber, headSha);
                } catch (RuntimeException e) {
                    log.error("PR incelemesi beklenmedik sekilde durdu: {}", key, e);
                } finally {
                    inProgress.remove(key);
                }
            });
        } catch (TaskRejectedException e) {
            inProgress.remove(key);
            return Submission.BUSY;
        }
        return Submission.ACCEPTED;
    }

    void review(String repo, int prNumber, String headSha) {
        if (analysisService.isAlreadyReviewed(repo, prNumber, headSha)) {
            log.info("{} PR #{} bu commit icin zaten yorumlanmis", repo, prNumber);
            return;
        }

        PullRequestInfo info = PullRequestInfo.UNKNOWN;
        List<GitHubApi.ChangedFile> changed;
        try {
            GitHubApi.PullRequest pullRequest = gitHub.getPullRequest(repo, prNumber);
            if (!hasHead(pullRequest, headSha)) {
                log.info("{} PR #{} icin daha yeni bir commit var, eskisi atlandi", repo, prNumber);
                return;
            }
            info = toInfo(pullRequest);
            changed = gitHub.listFiles(repo, prNumber).stream()
                    .filter(file -> !"unchanged".equals(file.status()))
                    .toList();
        } catch (GitHubException e) {
            log.warn("{} PR #{}: {}", repo, prNumber, e.getMessage(), e);
            analysisService.recordFailure(repo, prNumber, headSha, info, "github_error", e.getMessage());
            return;
        }
        if (changed.isEmpty()) {
            return;
        }

        List<CreateAnalysisRequest.File> files = changed.stream()
                .limit(MAX_FILES)
                .map(PullRequestReviewService::toDiffFile)
                .toList();
        List<SkippedFile> overLimit = new ArrayList<>(changed.stream()
                .skip(MAX_FILES)
                .map(file -> new SkippedFile(file.filename(), "token_limit"))
                .toList());

        AnalysisDetail analysis = analysisService.create(
                new CreateAnalysisRequest(repo, prNumber, headSha, files), info, overLimit);
        if (analysis.status() != AnalysisStatus.COMPLETED) {
            return;
        }
        postReview(analysis, files);
    }

    private void postReview(AnalysisDetail analysis, List<CreateAnalysisRequest.File> files) {
        String repo = analysis.repo();
        int prNumber = analysis.prNumber();
        try {
            // Kontrat kurali 2: PR bu arada degistiyse sonuc eskimistir, yazilmaz.
            if (!hasHead(gitHub.getPullRequest(repo, prNumber), analysis.headSha())) {
                log.info("{} PR #{} analiz sirasinda degisti, yorum yazilmadi", repo, prNumber);
                return;
            }
            Map<String, String> patches = files.stream().collect(Collectors.toMap(
                    CreateAnalysisRequest.File::path, CreateAnalysisRequest.File::patch, (first, second) -> first));
            String url;
            try {
                url = gitHub.createReview(repo, prNumber, ReviewFormatter.toReview(analysis, patches));
            } catch (GitHubException e) {
                if (e.getStatus() != 422) {
                    throw e;
                }
                log.warn("GitHub satir yorumlarini reddetti, bulgular tek metin olarak yaziliyor");
                url = gitHub.createReview(repo, prNumber, ReviewFormatter.toSummaryOnlyReview(analysis));
            }
            analysisService.markReviewPosted(analysis.id(), url);
            log.info("{} PR #{} yorumlandi: {}", repo, prNumber, url);
        } catch (GitHubException e) {
            log.warn("{} PR #{}: {}", repo, prNumber, e.getMessage(), e);
        }
    }

    private static boolean hasHead(GitHubApi.PullRequest pullRequest, String headSha) {
        return Objects.equals(pullRequest.head().sha(), headSha);
    }

    private static PullRequestInfo toInfo(GitHubApi.PullRequest pullRequest) {
        String author = pullRequest.user() == null ? null : pullRequest.user().login();
        return new PullRequestInfo(pullRequest.title(), author, pullRequest.head().ref());
    }

    private static CreateAnalysisRequest.File toDiffFile(GitHubApi.ChangedFile file) {
        String status = switch (file.status()) {
            case "added", "copied" -> "added";
            case "removed" -> "removed";
            case "renamed" -> "renamed";
            default -> "modified";
        };
        String patch = Objects.requireNonNullElse(file.patch(), "");
        // Patch yok ama degisen satir var: GitHub buyuk diff'i gondermemis. Binary dosyada sayi 0'dir.
        boolean truncated = patch.isEmpty() && file.changes() != null && file.changes() > 0;
        return new CreateAnalysisRequest.File(file.filename(),
                "renamed".equals(status) ? file.previousFilename() : null,
                status, patch, language(file.filename()), truncated ? true : null);
    }

    private static String language(String path) {
        String extension = path.substring(path.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.ROOT);
        return LANGUAGES.getOrDefault(extension, "text");
    }
}
