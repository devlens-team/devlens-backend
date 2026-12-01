package com.devlens.backend.review.service;

import com.devlens.backend.github.GitHubApi;
import com.devlens.backend.github.GitHubClient;
import com.devlens.backend.github.GitHubException;
import com.devlens.backend.review.dto.AnalysisDetail;
import com.devlens.backend.review.dto.CreateAnalysisRequest;
import com.devlens.backend.review.entity.AnalysisStatus;
import com.devlens.backend.review.entity.PullRequestInfo;
import com.devlens.backend.review.entity.SkippedFile;
import com.devlens.backend.review.service.RerunRejectedException.Reason;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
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
        String key = key(repo, prNumber, headSha);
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

    /**
     * Kullanicinin istegiyle PR'in <b>guncel</b> commit'ini yeniden analiz eder. GitHub okunduktan
     * sonra RUNNING kaydinin kimligini dondurur, analiz arka planda surer. Commit'e daha once yorum
     * yazildiysa ikinci yorum yazilmaz.
     */
    public UUID rerun(String repo, int prNumber) {
        GitHubApi.PullRequest pullRequest = readGitHub(repo, prNumber, () -> gitHub.getPullRequest(repo, prNumber));
        String headSha = pullRequest.head().sha();
        String key = key(repo, prNumber, headSha);
        if (!inProgress.add(key)) {
            throw new RerunRejectedException(Reason.ALREADY_RUNNING, "Bu commit zaten analiz ediliyor");
        }
        boolean queued = false;
        try {
            Diff diff = Diff.of(readGitHub(repo, prNumber, () -> changedFiles(repo, prNumber)));
            if (diff.files().isEmpty()) {
                throw new RerunRejectedException(Reason.NOTHING_TO_ANALYZE, "PR'da analiz edilecek dosya yok");
            }
            AnalysisService.Started started = analysisService.start(
                    new CreateAnalysisRequest(repo, prNumber, headSha, diff.files()), toInfo(pullRequest));
            try {
                executor.execute(() -> {
                    try {
                        AnalysisDetail analysis = analysisService.complete(started, diff.overLimit());
                        if (analysis.status() == AnalysisStatus.COMPLETED
                                && !analysisService.isAlreadyReviewed(repo, prNumber, headSha)) {
                            postReview(analysis, diff.files());
                        }
                    } catch (RuntimeException e) {
                        log.error("Tekrar analiz beklenmedik sekilde durdu: {}", key, e);
                    } finally {
                        inProgress.remove(key);
                    }
                });
                queued = true;
            } catch (TaskRejectedException e) {
                analysisService.abort(started, "busy", "Analiz kuyrugu dolu");
                throw new RerunRejectedException(Reason.BUSY, "Analiz kuyrugu dolu");
            }
            return started.id();
        } finally {
            // Kuyruga giren isin anahtarini is bitince kendisi birakir.
            if (!queued) {
                inProgress.remove(key);
            }
        }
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
            changed = changedFiles(repo, prNumber);
        } catch (GitHubException e) {
            log.warn("{} PR #{}: {}", repo, prNumber, e.getMessage(), e);
            analysisService.recordFailure(repo, prNumber, headSha, info, "github_error", e.getMessage());
            return;
        }
        Diff diff = Diff.of(changed);
        if (diff.files().isEmpty()) {
            return;
        }

        AnalysisDetail analysis = analysisService.create(
                new CreateAnalysisRequest(repo, prNumber, headSha, diff.files()), info, diff.overLimit());
        if (analysis.status() != AnalysisStatus.COMPLETED) {
            return;
        }
        postReview(analysis, diff.files());
    }

    private List<GitHubApi.ChangedFile> changedFiles(String repo, int prNumber) {
        return gitHub.listFiles(repo, prNumber).stream()
                .filter(file -> !"unchanged".equals(file.status()))
                .toList();
    }

    /** Tekrar analizde GitHub okunamazsa kayit olusturulmaz, kullaniciya soylenir. */
    private static <T> T readGitHub(String repo, int prNumber, Supplier<T> request) {
        try {
            return request.get();
        } catch (GitHubException e) {
            log.warn("{} PR #{}: {}", repo, prNumber, e.getMessage(), e);
            throw new RerunRejectedException(Reason.GITHUB_UNAVAILABLE, "GitHub'dan PR okunamadi");
        }
    }

    /** AI servisine gonderilecek dosyalar ve sinir yuzunden gonderilmeyenler. */
    private record Diff(List<CreateAnalysisRequest.File> files, List<SkippedFile> overLimit) {

        static Diff of(List<GitHubApi.ChangedFile> changed) {
            return new Diff(
                    changed.stream().limit(MAX_FILES).map(PullRequestReviewService::toDiffFile).toList(),
                    changed.stream().skip(MAX_FILES)
                            .map(file -> new SkippedFile(file.filename(), "token_limit"))
                            .toList());
        }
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

    private static String key(String repo, int prNumber, String headSha) {
        return repo + "#" + prNumber + "@" + headSha;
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
