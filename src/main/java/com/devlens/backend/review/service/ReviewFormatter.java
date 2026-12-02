package com.devlens.backend.review.service;

import com.devlens.backend.github.GitHubApi;
import com.devlens.backend.review.dto.AnalysisDetail;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Analiz sonucunu GitHub incelemesine cevirir. Bulgu metinleri LLM'den gelir (ve PR icerigi
 * guvenilmezdir): GitHub'da kimseyi etiketlemeyecek, HTML, resim ya da gizli link olusturmayacak
 * hale getirilir.
 */
public final class ReviewFormatter {

    private static final String ZERO_WIDTH_SPACE = "​";
    private static final int MAX_LISTED_SKIPPED = 20;
    private static final Pattern BACKTICKS = Pattern.compile("`+");

    private ReviewFormatter() {
    }

    /** Diff satirina baglanabilen bulgular satir yorumu olur, kalanlar inceleme metnine yazilir. */
    static GitHubApi.Review toReview(AnalysisDetail analysis, Map<String, String> patches) {
        List<GitHubApi.ReviewComment> comments = new ArrayList<>();
        List<AnalysisDetail.FindingView> unanchored = new ArrayList<>();
        for (AnalysisDetail.FindingView finding : analysis.findings()) {
            GitHubApi.ReviewComment comment = anchor(finding, patches.getOrDefault(finding.file(), ""));
            if (comment == null) {
                unanchored.add(finding);
            } else {
                comments.add(comment);
            }
        }
        return new GitHubApi.Review(analysis.headSha(), "COMMENT", body(analysis, unanchored), comments);
    }

    /** Satir yorumlari reddedilirse: butun bulgular inceleme metninde. */
    static GitHubApi.Review toSummaryOnlyReview(AnalysisDetail analysis) {
        return new GitHubApi.Review(analysis.headSha(), "COMMENT", body(analysis, analysis.findings()), List.of());
    }

    private static GitHubApi.ReviewComment anchor(AnalysisDetail.FindingView finding, String patch) {
        for (NavigableSet<Integer> hunk : DiffLines.hunks(patch)) {
            Integer first = hunk.ceiling(finding.lineStart());
            if (first == null || first > finding.lineEnd()) {
                continue;
            }
            int last = hunk.floor(finding.lineEnd());
            boolean multiLine = first < last;
            return new GitHubApi.ReviewComment(finding.file(),
                    multiLine ? first : null, multiLine ? "RIGHT" : null,
                    last, "RIGHT", describe(finding));
        }
        return null;
    }

    private static String body(AnalysisDetail analysis, List<AnalysisDetail.FindingView> listed) {
        StringBuilder body = new StringBuilder("## DevLens review\n\n");
        int count = analysis.findings().size();
        body.append(count == 0 ? "No findings in this change."
                : count + (count == 1 ? " finding." : " findings."));
        body.append("\n\nModel: `").append(analysis.model()).append("` · commit `")
                .append(analysis.headSha(), 0, Math.min(7, analysis.headSha().length()))
                .append("`\n\nThis review was generated automatically and may be wrong.");

        for (AnalysisDetail.FindingView finding : listed) {
            body.append("\n\n---\n\n")
                    .append(code(finding.file())).append(" lines ").append(finding.lineStart())
                    .append('-').append(finding.lineEnd()).append("\n\n")
                    .append(describe(finding));
        }

        List<AnalysisDetail.SkippedFileView> skipped = analysis.skippedFiles();
        if (!skipped.isEmpty()) {
            body.append("\n\n**Files not reviewed**\n");
            skipped.stream().limit(MAX_LISTED_SKIPPED).forEach(file -> body.append("\n- ")
                    .append(code(file.path())).append(" (").append(file.reason()).append(')'));
            if (skipped.size() > MAX_LISTED_SKIPPED) {
                body.append("\n- and ").append(skipped.size() - MAX_LISTED_SKIPPED).append(" more files");
            }
        }
        return body.toString();
    }

    private static String describe(AnalysisDetail.FindingView finding) {
        String fence = "`".repeat(Math.max(3, longestBacktickRun(finding.evidence()) + 1));
        return "**[" + finding.severity() + "] " + text(finding.title()).replace('\n', ' ') + "**\n\n"
                + text(finding.explanation()) + "\n\n"
                + fence + "\n" + finding.evidence() + "\n" + fence + "\n\n"
                + "<sub>" + finding.category() + " · confidence " + Math.round(finding.confidence() * 100) + "%</sub>";
    }

    /** Kod blogu disinda gosterilecek guvenilmeyen metin. */
    public static String text(String value) {
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("@", "@" + ZERO_WIDTH_SPACE)          // @kullanici etiketlemesin
                .replaceAll("#(?=\\d)", "#" + ZERO_WIDTH_SPACE) // #12 issue'ya baglanmasin
                .replace("![", "!" + ZERO_WIDTH_SPACE + "[")    // resim yuklemesin
                .replace("](", "]" + ZERO_WIDTH_SPACE + "(")    // metnin arkasina link gizlenmesin
                .replace("://", ":" + ZERO_WIDTH_SPACE + "//"); // adresler tiklanabilir olmasin
    }

    public static String code(String value) {
        return "`" + value.replace("`", "'") + "`";
    }

    public static int longestBacktickRun(String value) {
        Matcher matcher = BACKTICKS.matcher(value);
        int longest = 0;
        while (matcher.find()) {
            longest = Math.max(longest, matcher.group().length());
        }
        return longest;
    }
}
