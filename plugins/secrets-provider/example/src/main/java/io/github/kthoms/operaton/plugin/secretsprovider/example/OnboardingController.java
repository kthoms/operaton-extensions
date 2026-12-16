/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.example;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderPlugin;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/customers} starts the onboarding of a customer; {@code POST /api/secrets/invalidate?name=...} drops
 * a cached secret after it was rotated in Vault (an operator endpoint: protect it in a real application).
 */
@RestController
public class OnboardingController {

    /** A sign-up. */
    public record SignUp(String name, String email) {}

    private final RuntimeService runtimeService;
    private final SecretsProviderPlugin secrets;

    public OnboardingController(RuntimeService runtimeService, SecretsProviderPlugin secrets) {
        this.runtimeService = runtimeService;
        this.secrets = secrets;
    }

    @PostMapping("/api/customers")
    public Map<String, String> signUp(@RequestBody SignUp signUp) {
        String id = runtimeService
                .startProcessInstanceByKey(
                        "customer-onboarding",
                        signUp.email(),
                        Map.of("customerName", signUp.name(), "customerEmail", signUp.email()))
                .getId();
        return Map.of("processInstanceId", id);
    }

    @PostMapping("/api/secrets/invalidate")
    public Map<String, Object> invalidate(@RequestParam String name) {
        return Map.of("name", name, "wasCached", secrets.invalidate(name));
    }
}
