package com.devlens.backend.patch;

public enum PatchStatus {
    /** AI servisi calisiyor. */
    RUNNING,
    /** Uygulanabilir duzeltme var. */
    READY,
    /** AI duzeltme onermedi ya da onerisi koda uymadi; reason nedenini soyler. */
    NO_PATCH,
    /** GitHub ya da AI servisi hata verdi; errorCode nedenini soyler. */
    FAILED
}
