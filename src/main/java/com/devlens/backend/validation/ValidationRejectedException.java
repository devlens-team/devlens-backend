package com.devlens.backend.validation;

import lombok.Getter;

/** Dogrulama baslatilmadi. */
@Getter
public class ValidationRejectedException extends RuntimeException {

    public enum Reason {
        /** Yalnizca hazir (READY) bir duzeltme dogrulanabilir. */
        NOT_READY,
        ALREADY_RUNNING,
        BUSY,
        /** Docker calismiyor ya da sandbox imaji kurulu degil. */
        SANDBOX_UNAVAILABLE
    }

    private final Reason reason;

    public ValidationRejectedException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }
}
