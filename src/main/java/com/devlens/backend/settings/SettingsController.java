package com.devlens.backend.settings;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class SettingsController {

    /** model null: AI servisinin varsayilanina don. */
    public record ModelChoice(String model) {
    }

    private final ModelSettingService models;

    @GetMapping("/api/v1/settings/model")
    public ModelSettingService.ModelSetting model() {
        return models.current();
    }

    @PutMapping("/api/v1/settings/model")
    public ModelSettingService.ModelSetting selectModel(@RequestBody ModelChoice choice,
                                                         @AuthenticationPrincipal OAuth2User user) {
        String login = user == null ? "local" : user.getAttribute("login");
        String model = choice.model() == null || choice.model().isBlank() ? null : choice.model().strip();
        return models.select(model, login);
    }
}
