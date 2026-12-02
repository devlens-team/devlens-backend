package com.devlens.backend.github;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** GitHub App'in kurulum adresi ve App'e izin verilmis repolar. */
@RestController
@RequiredArgsConstructor
public class InstallationController {

    private final InstallationService service;

    @GetMapping("/api/v1/github/installations")
    public InstallationService.Installations installations() {
        return service.current();
    }
}
