package com.devlens.backend.validation;

import java.nio.file.Path;
import java.util.List;

/** Testlerin calistigi yalitilmis ortam. Gercegi Docker'dir; testlerde sahtesi kullanilir. */
public interface SandboxRunner {

    /** Bir calistirmanin sonucu. output kirpilmis olabilir. */
    record Run(int exitCode, String output, boolean timedOut) {
    }

    /** Docker calisiyor ve sandbox imaji kurulu mu. */
    boolean available();

    /**
     * requirements.txt'teki paketleri yalnizca hazir paket (wheel) olarak target klasorune kurar.
     * Bu asamada ag aciktir ama depo kodu calistirilmaz; kaynak paket derlenmez.
     */
    Run install(Path requirements, Path target);

    /** Ag kapali calistirir: workDir /work'e, varsa deps /deps'e kopyalanir; paths bos ise tum testler. */
    Run test(Path workDir, Path deps, List<String> paths);
}
