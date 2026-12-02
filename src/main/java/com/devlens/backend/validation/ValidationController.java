package com.devlens.backend.validation;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class ValidationController {

    private final ValidationService validations;

    /** Testleri arka planda baslatir; kayit RUNNING doner. */
    @PostMapping("/api/v1/patches/{patchId}/validate")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ValidationView validate(@PathVariable UUID patchId) {
        return validations.start(patchId);
    }

    @GetMapping("/api/v1/patches/{patchId}/validation")
    public ValidationView latest(@PathVariable UUID patchId) {
        return validations.latestFor(patchId);
    }

    @GetMapping("/api/v1/validations")
    public List<ValidationView> list() {
        return validations.list();
    }

    @GetMapping("/api/v1/validations/{id}")
    public ValidationView get(@PathVariable UUID id) {
        return validations.get(id);
    }
}
