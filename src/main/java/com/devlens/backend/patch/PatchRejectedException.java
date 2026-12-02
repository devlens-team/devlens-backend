package com.devlens.backend.patch;

import lombok.Getter;

/** Duzeltme uretimi baslatilamadi; neden arayuze tur olarak iletilir. */
@Getter
public class PatchRejectedException extends RuntimeException {

    public enum Reason {
        /** Bu bulgu icin zaten bir uretim suruyor. */
        ALREADY_RUNNING,
        /** Analiz tamamlanmamis; bulgusu yok ya da sonucu kesin degil. */
        NOT_COMPLETED,
        /** Arka plan kuyrugu dolu. */
        BUSY
    }

    private final Reason reason;

    public PatchRejectedException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }
}
