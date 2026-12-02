package com.devlens.backend.patch;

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
public class PatchController {

    private final PatchService service;

    /** Uretimi baslatir; kayit RUNNING doner, sonuc ayni bulgunun GET ucundan izlenir. */
    @PostMapping("/api/v1/findings/{findingId}/patch")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PatchView generate(@PathVariable UUID findingId) {
        return service.generate(findingId);
    }

    /** Bulgunun en yeni duzeltmesi; hic yoksa 404. */
    @GetMapping("/api/v1/findings/{findingId}/patch")
    public PatchView latest(@PathVariable UUID findingId) {
        return service.latestFor(findingId);
    }

    /** Son 50 duzeltme, en yeni once. */
    @GetMapping("/api/v1/patches")
    public List<PatchView> list() {
        return service.list();
    }

    @GetMapping("/api/v1/patches/{id}")
    public PatchView get(@PathVariable UUID id) {
        return service.get(id);
    }
}
