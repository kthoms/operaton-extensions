/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.stereotype.Service;

/** Starts the onboarding process; in a real application a controller or a message listener calls it. */
@Service
public class OnboardingService {

    public static final String PROCESS_KEY = "customer-onboarding";

    private final RuntimeService runtimeService;

    public OnboardingService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /**
     * Starts the onboarding of a customer.
     *
     * @param email the e-mail address the customer signed up with; any text, it is sent as a GraphQL variable and
     *     cannot change the query
     * @param plan the plan the account is created for
     * @return the process instance id
     */
    public String onboard(String email, String plan) {
        if (email == null || plan == null) {
            throw new IllegalArgumentException("onboard needs an email and a plan, got email="
                    + (email == null ? "null" : "set") + ", plan=" + (plan == null ? "null" : "set"));
        }
        return runtimeService
                .startProcessInstanceByKey(PROCESS_KEY, Map.of("email", email, "plan", plan))
                .getId();
    }
}
