package com.devlens.backend.patch;

import com.devlens.backend.ai.AiContract;
import com.devlens.backend.github.GitHubApi;
import com.devlens.backend.review.service.DiffLines;
import com.devlens.backend.review.service.ReviewFormatter;

import java.util.ArrayList;
import java.util.List;
import java.util.NavigableSet;

/**
 * Onaylanan duzeltmeyi GitHub incelemesine cevirir. PR diff'inde gorunen satirlara dusen edit'ler
 * "suggestion" yorumu olur (GitHub'da tek tikla commit'lenir); kalanlar ve yeni test dosyalari
 * inceleme metnine diff olarak yazilir. Model metinleri guvenilmezdir ve temizlenir.
 */
final class SuggestionFormatter {

    private SuggestionFormatter() {
    }

    /** Dosyada bir edit'in kapladigi tam satirlar ve onlarin yerine gelecek metin. */
    record Anchor(int startLine, int endLine, String replacement) {
    }

    /**
     * @param content   dosyanin duzeltmenin uretildigi commit'teki hali
     * @param filePatch PR diff'inde bu dosyanin patch'i (yoksa bos)
     */
    static GitHubApi.Review toReview(PatchView patch, String content, String filePatch, String approver) {
        List<NavigableSet<Integer>> hunks = DiffLines.hunks(filePatch == null ? "" : filePatch);
        List<GitHubApi.ReviewComment> comments = new ArrayList<>();
        List<AiContract.Edit> unanchored = new ArrayList<>();
        for (AiContract.Edit edit : patch.edits()) {
            Anchor anchor = anchor(content, edit);
            if (anchor != null && inOneHunk(hunks, anchor)) {
                boolean multiLine = anchor.startLine() < anchor.endLine();
                comments.add(new GitHubApi.ReviewComment(edit.path(),
                        multiLine ? anchor.startLine() : null, multiLine ? "RIGHT" : null,
                        anchor.endLine(), "RIGHT", suggestion(anchor.replacement())));
            } else {
                unanchored.add(edit);
            }
        }
        return new GitHubApi.Review(patch.sourceSha(), "COMMENT",
                body(patch, approver, unanchored, comments.size()), comments);
    }

    /** Satir yorumlari reddedilirse: butun degisiklikler inceleme metninde. */
    static GitHubApi.Review toSummaryOnlyReview(PatchView patch, String approver) {
        return new GitHubApi.Review(patch.sourceSha(), "COMMENT", body(patch, approver, patch.edits(), 0), List.of());
    }

    /**
     * search blogunun dosyada kapladigi satirlar. Satir ortasinda baslayan ya da biten blok, o
     * satirlarin kalan kismi korunarak tam satira genisletilir. Blok dosyada tam bir kez yoksa null.
     */
    static Anchor anchor(String content, AiContract.Edit edit) {
        String text = content.replace("\r\n", "\n");
        String search = edit.search().replace("\r\n", "\n");
        String replace = edit.replace().replace("\r\n", "\n");
        if (search.endsWith("\n")) {
            // Son satirin sonu da degisiyorsa yeni metin de satir sonuyla bitmeli; yoksa sonraki satira kayar.
            if (!replace.endsWith("\n")) {
                return null;
            }
            search = search.substring(0, search.length() - 1);
            replace = replace.substring(0, replace.length() - 1);
        }
        int start = text.indexOf(search);
        if (search.isEmpty() || start < 0 || text.indexOf(search, start + 1) >= 0) {
            return null;
        }
        int end = start + search.length();
        int lineStart = text.lastIndexOf('\n', start - 1) + 1;
        int lineEnd = text.indexOf('\n', end);
        if (lineEnd < 0) {
            lineEnd = text.length();
        }
        int startLine = 1 + count(text, 0, lineStart);
        int endLine = startLine + count(text, lineStart, lineEnd);
        String replacement = text.substring(lineStart, start) + replace + text.substring(end, lineEnd);
        return new Anchor(startLine, endLine, replacement);
    }

    private static boolean inOneHunk(List<NavigableSet<Integer>> hunks, Anchor anchor) {
        return hunks.stream().anyMatch(hunk -> hunk.contains(anchor.startLine()) && hunk.contains(anchor.endLine()));
    }

    private static String suggestion(String replacement) {
        String fence = fence(replacement);
        return "Suggested by DevLens:\n\n" + fence + "suggestion\n"
                + (replacement.isEmpty() ? "" : replacement + "\n") + fence;
    }

    private static String body(PatchView patch, String approver, List<AiContract.Edit> unanchored, int suggested) {
        StringBuilder body = new StringBuilder("## DevLens suggested patch\n\n");
        body.append("**[").append(patch.severity()).append("] ")
                .append(ReviewFormatter.text(patch.findingTitle()).replace('\n', ' ')).append("**\n\n");
        if (patch.explanation() != null && !patch.explanation().isBlank()) {
            body.append(ReviewFormatter.text(patch.explanation())).append("\n\n");
        }
        body.append("Approved in DevLens by ").append(ReviewFormatter.code(approver))
                .append(" · commit `").append(patch.sourceSha(), 0, Math.min(7, patch.sourceSha().length()))
                .append('`');
        if (patch.model() != null) {
            body.append(" · model ").append(ReviewFormatter.code(patch.model()));
        }
        body.append("\n\n");
        if (suggested > 0) {
            body.append(suggested == 1 ? "The change is attached below as a suggestion."
                    : "The changes are attached below as suggestions.")
                    .append(" Review it before committing.");
        } else {
            body.append("Review the change before applying it.");
        }
        body.append(" This patch was generated automatically and may be wrong.");

        for (AiContract.Edit edit : unanchored) {
            body.append("\n\n").append(ReviewFormatter.code(edit.path())).append("\n\n").append(diff(edit));
        }
        for (AiContract.NewFile file : patch.newFiles()) {
            String fence = fence(file.content());
            body.append("\n\nNew test file ").append(ReviewFormatter.code(file.path())).append("\n\n")
                    .append(fence).append("python\n").append(file.content().stripTrailing()).append('\n').append(fence);
        }
        return body.toString();
    }

    private static String diff(AiContract.Edit edit) {
        StringBuilder lines = new StringBuilder();
        for (String line : diffLines(edit.search())) {
            lines.append('-').append(line).append('\n');
        }
        for (String line : diffLines(edit.replace())) {
            lines.append('+').append(line).append('\n');
        }
        String fence = fence(lines.toString());
        return fence + "diff\n" + lines + fence;
    }

    /** Blogun satirlari; sondaki satir sonu bos bir satir sayilmaz. */
    private static List<String> diffLines(String block) {
        String text = block.replace("\r\n", "\n");
        if (text.isEmpty()) {
            return List.of();
        }
        if (text.endsWith("\n")) {
            text = text.substring(0, text.length() - 1);
        }
        return List.of(text.split("\n", -1));
    }

    private static String fence(String content) {
        return "`".repeat(Math.max(3, ReviewFormatter.longestBacktickRun(content) + 1));
    }

    private static int count(String text, int from, int to) {
        int lines = 0;
        for (int i = from; i < to; i++) {
            if (text.charAt(i) == '\n') {
                lines++;
            }
        }
        return lines;
    }
}
