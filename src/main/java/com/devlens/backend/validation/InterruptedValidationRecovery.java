package com.devlens.backend.validation;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/** Onceki calismadan RUNNING kalan dogrulamalari, istek alinmaya baslamadan once kapatir. */
@Slf4j
@Component
@RequiredArgsConstructor
class InterruptedValidationRecovery implements SmartInitializingSingleton {

    private final ValidationService validationService;

    @Override
    public void afterSingletonsInstantiated() {
        int count = validationService.failInterrupted();
        if (count > 0) {
            log.warn("Yarim kalan {} dogrulama ERROR olarak isaretlendi", count);
        }
    }
}
