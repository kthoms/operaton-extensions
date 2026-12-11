/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot.example;

import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.stereotype.Service;

/**
 * Starts the onboarding of one sign-up; the email address is the business key and the unique
 * property the contact is upserted by in HubSpot, so a sign-up that is submitted twice (a double
 * click, a retried webhook) updates the same contact instead of creating a second one.
 */
@Service
public class OnboardingService {

    /** A sign-up: who wants which plan for which company. */
    public record SignUp(
            String email, String firstName, String lastName, String company, String domain, String plan, long amount) {}

    private final RuntimeService runtimeService;

    public OnboardingService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /** @return the id of the started process instance */
    public String submit(SignUp signUp) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("email", signUp.email());
        variables.put("firstName", signUp.firstName());
        variables.put("lastName", signUp.lastName());
        variables.put("company", signUp.company());
        variables.put("domain", signUp.domain());
        variables.put("plan", signUp.plan());
        variables.put("amount", signUp.amount());
        return runtimeService
                .startProcessInstanceByKey("customer-onboarding", signUp.email(), variables)
                .getId();
    }
}
