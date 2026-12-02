package com.devlens.backend.validation;

import lombok.Getter;

/** Sandbox hazirlanamadi ya da calistirilamadi. code dogrulama kaydinin error_code alanina yazilir. */
@Getter
public class SandboxException extends RuntimeException {

    private final String code;

    public SandboxException(String code, String message) {
        super(message);
        this.code = code;
    }
}
