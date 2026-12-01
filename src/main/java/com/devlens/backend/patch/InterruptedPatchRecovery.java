package com.devlens.backend.patch;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/** Onceki calismadan RUNNING kalan duzeltmeleri, istek alinmaya baslamadan once kapatir. */
@Slf4j
@Component
@RequiredArgsConstructor
class InterruptedPatchRecovery implements SmartInitializingSingleton {

    private final PatchService patchService;

    @Override
    public void afterSingletonsInstantiated() {
        int count = patchService.failInterrupted();
        if (count > 0) {
            log.warn("Yarim kalan {} duzeltme FAILED olarak isaretlendi", count);
        }
    }
}
