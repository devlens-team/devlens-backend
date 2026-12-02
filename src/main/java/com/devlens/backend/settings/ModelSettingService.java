package com.devlens.backend.settings;

import com.devlens.backend.ai.AiClient;
import com.devlens.backend.ai.AiContract;
import com.devlens.backend.ai.AiServiceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * Analiz ve duzeltmede kullanilacak model. Secim veritabaninda saklanir; bos ise AI servisinin
 * varsayilani kullanilir. Secilebilecek modelleri AI servisi bildirir.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ModelSettingService {

    static final String KEY = "ai.model";

    /** Arayuzun gordugu durum. error doluysa AI servisine ulasilamadi; options bos gelir. */
    public record ModelSetting(String selected, String defaultModel, List<String> options, boolean fake,
                               String updatedBy, Instant updatedAt, String error) {
    }

    private final AppSettingRepository settings;
    private final AiClient aiClient;

    /** Isteklere eklenecek model; secim yoksa null (AI servisinin varsayilani). */
    @Transactional(readOnly = true)
    public String selected() {
        return settings.findById(KEY).map(AppSetting::getValue).orElse(null);
    }

    @Transactional(readOnly = true)
    public ModelSetting current() {
        AppSetting stored = settings.findById(KEY).orElse(null);
        String selected = stored == null ? null : stored.getValue();
        String updatedBy = stored == null ? null : stored.getUpdatedBy();
        Instant updatedAt = stored == null ? null : stored.getUpdatedAt();
        try {
            AiContract.ModelList list = aiClient.listModels();
            return new ModelSetting(selected, list.defaultModel(), list.models(), list.fake(), updatedBy,
                    updatedAt, null);
        } catch (AiServiceException e) {
            log.warn("Model listesi alinamadi: {}", e.getCode());
            return new ModelSetting(selected, null, List.of(), false, updatedBy, updatedAt, e.getCode());
        }
    }

    /** model null ise secim kaldirilir ve varsayilana donulur. */
    @Transactional
    public ModelSetting select(String model, String user) {
        if (model != null) {
            List<String> options;
            try {
                options = aiClient.listModels().models();
            } catch (AiServiceException e) {
                throw new ModelSelectionException(true, "The AI service could not be reached to check the model");
            }
            if (!options.contains(model)) {
                throw new ModelSelectionException(false, "Unknown model: " + model);
            }
        }
        AppSetting setting = settings.findById(KEY).orElseGet(() -> new AppSetting(KEY));
        setting.change(model, user);
        settings.save(setting);
        return current();
    }
}
