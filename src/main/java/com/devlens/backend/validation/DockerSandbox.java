package com.devlens.backend.validation;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Docker CLI ile calisir. Her calistirma icin yeni bir kapsayici olusturulur, dosyalar docker cp ile
 * kopyalanir (klasor baglanmaz) ve is bitince kapsayici silinir.
 */
@Slf4j
@RequiredArgsConstructor
public class DockerSandbox implements SandboxRunner {

    /** docker create/cp/rm gibi kisa komutlarin suresi. */
    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(60);

    private final SandboxProperties properties;

    @Override
    public boolean available() {
        try {
            return exec(List.of(properties.docker(), "image", "inspect", properties.image()), COMMAND_TIMEOUT)
                    .exitCode() == 0;
        } catch (SandboxException e) {
            return false;
        }
    }

    @Override
    public Run install(Path requirements, Path target) {
        List<String> create = new ArrayList<>(limits());
        create.addAll(List.of(properties.image(), "pip", "install", "--no-cache-dir", "--disable-pip-version-check",
                "--only-binary=:all:", "--target", "/deps", "-r", "/tmp/requirements.txt"));
        String id = create(create);
        try {
            copy(requirements.toString(), id + ":/tmp/requirements.txt");
            Run run = start(id, properties.installTimeout());
            if (run.exitCode() == 0 && !run.timedOut()) {
                copy(id + ":/deps", target.toString());
            }
            return run;
        } finally {
            remove(id);
        }
    }

    @Override
    public Run test(Path workDir, Path deps, List<String> paths) {
        List<String> create = new ArrayList<>(limits());
        create.addAll(List.of("--network", "none", properties.image(),
                "python", "-m", "pytest", "-q", "-p", "no:cacheprovider", "--color=no"));
        create.addAll(paths);
        String id = create(create);
        try {
            copy(workDir.toString() + java.io.File.separator + ".", id + ":/work");
            if (deps != null) {
                copy(deps.toString() + java.io.File.separator + ".", id + ":/deps");
            }
            return start(id, properties.testTimeout());
        } finally {
            remove(id);
        }
    }

    /** Tum kapsayicilarda ortak sinirlar. */
    private List<String> limits() {
        return List.of(properties.docker(), "create",
                "--memory", properties.memory(), "--memory-swap", properties.memory(),
                "--cpus", properties.cpus(), "--pids-limit", String.valueOf(properties.pidsLimit()),
                "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                "--label", "devlens.sandbox=1");
    }

    private String create(List<String> command) {
        Run run = exec(command, COMMAND_TIMEOUT);
        String id = run.output().strip();
        if (run.exitCode() != 0 || id.isEmpty() || id.contains("\n")) {
            throw new SandboxException("container_failed", "The sandbox container could not be created");
        }
        return id;
    }

    private void copy(String from, String to) {
        Run run = exec(List.of(properties.docker(), "cp", from, to), COMMAND_TIMEOUT);
        if (run.exitCode() != 0) {
            throw new SandboxException("container_failed", "Files could not be copied into the sandbox");
        }
    }

    private Run start(String id, Duration timeout) {
        Run run = exec(List.of(properties.docker(), "start", "--attach", id), timeout);
        if (run.timedOut()) {
            // start --attach durdurulsa da kapsayici calismaya devam eder; remove onu da kapatir.
            remove(id);
        }
        return run;
    }

    private void remove(String id) {
        try {
            exec(List.of(properties.docker(), "rm", "--force", id), COMMAND_TIMEOUT);
        } catch (SandboxException e) {
            log.warn("Sandbox kapsayicisi silinemedi: {}", id);
        }
    }

    /** Komutu calistirir; stdout ve stderr birlikte, en fazla maxLogChars karakter okunur. */
    private Run exec(List<String> command, Duration timeout) {
        Process process;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
        } catch (IOException e) {
            throw new SandboxException("docker_unavailable", "Docker could not be started");
        }
        StringBuilder output = new StringBuilder();
        Thread reader = Thread.ofVirtual().start(() -> read(process.getInputStream(), output));
        try {
            boolean finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
            }
            reader.join(Duration.ofSeconds(5));
            synchronized (output) {
                return new Run(finished ? process.exitValue() : -1, output.toString(), !finished);
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new SandboxException("interrupted", "The sandbox run was interrupted");
        }
    }

    private void read(InputStream stream, StringBuilder output) {
        byte[] buffer = new byte[8192];
        int limit = properties.maxLogChars();
        try (stream) {
            int count;
            while ((count = stream.read(buffer)) >= 0) {
                synchronized (output) {
                    if (output.length() < limit) {
                        String chunk = new String(buffer, 0, count, StandardCharsets.UTF_8);
                        output.append(chunk, 0, Math.min(chunk.length(), limit - output.length()));
                    }
                }
                // Sinira ulasilsa da akis sonuna kadar okunur; yoksa surec bloklanir.
            }
        } catch (IOException e) {
            // Surec kapatildiginda akis da kapanir.
        }
    }
}
