package com.devlens.backend.settings;

import lombok.Getter;

/** Model secimi kaydedilmedi. unavailable: AI servisine ulasilamadi; degilse model bilinmiyor. */
@Getter
public class ModelSelectionException extends RuntimeException {

    private final boolean unavailable;

    public ModelSelectionException(boolean unavailable, String message) {
        super(message);
        this.unavailable = unavailable;
    }
}
