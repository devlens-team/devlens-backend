package com.devlens.backend.validation;

/**
 * PASSED: duzeltilmis kodda testler gecti. FAILED: en az bir test basarisiz ya da testler toplanamadi.
 * NO_TESTS: calistirilacak test yok. ERROR: sandbox hazirlanamadi (sure, Docker, indirme).
 */
public enum ValidationStatus {
    RUNNING, PASSED, FAILED, NO_TESTS, ERROR
}
