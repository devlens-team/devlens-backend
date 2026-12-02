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
        BUSY,
        /** Onay: yalnizca hazir (READY) bir duzeltme onaylanabilir. */
        NOT_READY,
        /** Onay: bu duzeltme zaten PR'a yazildi ya da yaziliyor. */
        ALREADY_APPROVED,
        /** Onay: PR'in daha yeni bir commit'i var; duzeltme yeniden uretilmeli. */
        STALE,
        /** Onay: PR kapali. */
        PULL_REQUEST_CLOSED,
        /** Onay: GitHub okunamadi ya da yazilamadi. */
        GITHUB_UNAVAILABLE
    }

    private final Reason reason;

    public PatchRejectedException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }
}
