package com.devlens.backend.patch;

import com.devlens.backend.ai.AiContract;
import com.devlens.backend.github.GitHubApi;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SuggestionFormatterTest {

    private static final String FILE = "app/db.py";
    private static final String CONTENT = "import os\n\ndef find(name):\n    q = \"select \" + name\n    return db.execute(q)\n";
    /** Yeni dosya, butun satirlar diff'te. */
    private static final String FILE_PATCH = "@@ -0,0 +1,5 @@\n+import os\n+\n+def find(name):\n+    q = \"select \" + name\n+    return db.execute(q)";

    @Test
    void wholeLineEditBecomesSuggestion() {
        AiContract.Edit edit = new AiContract.Edit(FILE, "    q = \"select \" + name\n    return db.execute(q)\n",
                "    return db.execute(\"select ?\", (name,))\n");

        GitHubApi.Review review = SuggestionFormatter.toReview(patch(List.of(edit), List.of()), CONTENT, FILE_PATCH,
                "batuhanylmz60");

        assertThat(review.commitId()).isEqualTo("abcdef1234");
        assertThat(review.comments()).singleElement().satisfies(comment -> {
            assertThat(comment.path()).isEqualTo(FILE);
            assertThat(comment.startLine()).isEqualTo(4);
            assertThat(comment.line()).isEqualTo(5);
            assertThat(comment.side()).isEqualTo("RIGHT");
            assertThat(comment.body()).contains("```suggestion\n    return db.execute(\"select ?\", (name,))\n```");
        });
        assertThat(review.body()).contains("Approved in DevLens by `batuhanylmz60`").doesNotContain("```diff");
    }

    @Test
    void partialLineEditKeepsTheRestOfTheLine() {
        SuggestionFormatter.Anchor anchor = SuggestionFormatter.anchor(CONTENT,
                new AiContract.Edit(FILE, "db.execute(q)", "db.execute(q, ())"));

        assertThat(anchor).isEqualTo(new SuggestionFormatter.Anchor(5, 5, "    return db.execute(q, ())"));
    }

    @Test
    void crlfFileIsAnchoredByLines() {
        String crlf = CONTENT.replace("\n", "\r\n");

        SuggestionFormatter.Anchor anchor = SuggestionFormatter.anchor(crlf,
                new AiContract.Edit(FILE, "import os\r\n", "import os\r\nimport sqlite3\r\n"));

        assertThat(anchor).isEqualTo(new SuggestionFormatter.Anchor(1, 1, "import os\nimport sqlite3"));
    }

    @Test
    void editOutsideTheDiffGoesToTheBodyAsDiff() {
        AiContract.Edit edit = new AiContract.Edit(FILE, "import os\n", "import subprocess\n");
        String onlyLastLine = "@@ -4,1 +5,1 @@\n-x\n+    return db.execute(q)";

        GitHubApi.Review review = SuggestionFormatter.toReview(patch(List.of(edit), List.of()), CONTENT, onlyLastLine,
                "local");

        assertThat(review.comments()).isEmpty();
        assertThat(review.body()).contains("```diff\n-import os\n+import subprocess\n```");
    }

    @Test
    void ambiguousOrMissingBlockIsNotAnchored() {
        assertThat(SuggestionFormatter.anchor(CONTENT, new AiContract.Edit(FILE, "name", "x"))).isNull();
        assertThat(SuggestionFormatter.anchor(CONTENT, new AiContract.Edit(FILE, "missing", "x"))).isNull();
    }

    @Test
    void modelTextCannotMentionOrLink() {
        PatchView view = patch(List.of(new AiContract.Edit(FILE, "import os\n", "\n")), List.of(
                new AiContract.NewFile("tests/test_db.py", "def test():\n    assert True\n")));
        PatchView noisy = new PatchView(view.id(), view.findingId(), view.analysisId(), view.repo(), view.prNumber(),
                view.file(), "Ping @octocat #12", view.severity(), view.sourceSha(), view.status(), false,
                null, "See ![x](https://evil.example)", view.edits(), view.newFiles(), view.model(), null, null, null,
                view.createdAt(), null, null, null);

        GitHubApi.Review review = SuggestionFormatter.toSummaryOnlyReview(noisy, "local");

        assertThat(review.comments()).isEmpty();
        assertThat(review.body()).doesNotContain("@octocat", "#12", "![", "https://")
                .contains("New test file `tests/test_db.py`", "```python\ndef test():\n    assert True\n```");
    }

    private static PatchView patch(List<AiContract.Edit> edits, List<AiContract.NewFile> newFiles) {
        return new PatchView(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "devlens-test/patch", 1, FILE,
                "SQL injection", "high", "abcdef1234", PatchStatus.READY, false, null,
                "Uses a parameterized query.", edits, newFiles, "test-model", 100, null, null, Instant.now(),
                null, null, null);
    }
}
