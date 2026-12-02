package com.devlens.backend.validation;

import com.devlens.backend.ai.AiContract;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Deponun indirilen kopyasi uzerindeki dosya islemleri. */
final class SourceTree {

    /** Acilan dosyalarin toplam boyutu ve sayisi icin ust sinirlar. */
    static final long MAX_EXTRACTED_BYTES = 200L * 1024 * 1024;
    static final int MAX_ENTRIES = 20_000;

    private SourceTree() {
    }

    /** GitHub zip arsivini acar; arsivdeki tek ust klasor atlanir. */
    static void extract(byte[] zip, Path destination) {
        Path root = destination.toAbsolutePath().normalize();
        long total = 0;
        int entries = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES) {
                    throw new SandboxException("too_large", "The repository has too many files for the sandbox");
                }
                String name = entry.getName();
                int slash = name.indexOf('/');
                String relative = slash < 0 ? "" : name.substring(slash + 1);
                if (relative.isEmpty()) {
                    continue;
                }
                Path target = root.resolve(relative).normalize();
                if (!target.startsWith(root) || relative.contains("\\")) {
                    throw new SandboxException("bad_archive", "The repository archive has an unsafe path");
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                    continue;
                }
                Files.createDirectories(target.getParent());
                total += copyLimited(in, target, MAX_EXTRACTED_BYTES - total);
            }
        } catch (IOException e) {
            throw new SandboxException("bad_archive", "The repository archive could not be read");
        }
    }

    private static long copyLimited(InputStream in, Path target, long remaining) throws IOException {
        long written = 0;
        byte[] buffer = new byte[8192];
        try (var out = Files.newOutputStream(target)) {
            int count;
            while ((count = in.read(buffer)) >= 0) {
                written += count;
                if (written > remaining) {
                    throw new SandboxException("too_large", "The repository is too large for the sandbox");
                }
                out.write(buffer, 0, count);
            }
        }
        return written;
    }

    /**
     * Duzeltmeyi uygular. Her search metni dosyada tam bir kez bulunmalidir; uretim sirasinda da
     * ayni kural denetlenir, burada yeniden bakilir.
     */
    static void applyEdits(Path root, List<AiContract.Edit> edits) {
        for (AiContract.Edit edit : edits) {
            Path file = resolve(root, edit.path());
            String content;
            try {
                content = Files.readString(file, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new SandboxException("patch_mismatch", "A file in the patch was not found: " + edit.path());
            }
            int first = content.indexOf(edit.search());
            if (first < 0 || content.indexOf(edit.search(), first + 1) >= 0) {
                throw new SandboxException("patch_mismatch", "The patch no longer matches " + edit.path());
            }
            String patched = content.substring(0, first) + edit.replace()
                    + content.substring(first + edit.search().length());
            write(file, patched);
        }
    }

    static void addFiles(Path root, List<AiContract.NewFile> files) {
        for (AiContract.NewFile file : files) {
            Path target = resolve(root, file.path());
            try {
                Files.createDirectories(target.getParent());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            write(target, file.content());
        }
    }

    static void copy(Path from, Path to) {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                Path target = to.resolve(from.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(path, target);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void delete(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    Files.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // Gecici klasor; silinemezse isletim sistemi temizler.
        }
    }

    private static Path resolve(Path root, String relative) {
        Path base = root.toAbsolutePath().normalize();
        Path target = base.resolve(relative).normalize();
        if (relative.startsWith("/") || relative.contains("\\") || !target.startsWith(base)) {
            throw new SandboxException("patch_mismatch", "The patch has an unsafe path");
        }
        return target;
    }

    private static void write(Path file, String content) {
        try {
            Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
