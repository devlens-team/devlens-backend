package com.devlens.backend.review.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/** Onceki calismadan RUNNING kalan analizleri, web sunucusu istek almaya baslamadan once kapatir. */
@Slf4j
@Component
@RequiredArgsConstructor
class InterruptedAnalysisRecovery implements SmartInitializingSingleton {

    private final AnalysisService analysisService;

    @Override
    public void afterSingletonsInstantiated() {
        int count = analysisService.failInterrupted();
        if (count > 0) {
            log.warn("Yarim kalan {} analiz FAILED olarak isaretlendi", count);
        }
    }
}
