/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.example;

import org.springframework.stereotype.Component;

/** The business logic behind the {@code market-research} skill: a stand-in for a real research backend. */
@Component("researchService")
public class ResearchService {

    /** @throws IllegalArgumentException for a blank request, which makes the skill's process fail */
    public String summarize(String request) {
        if (request == null || request.isBlank()) {
            throw new IllegalArgumentException("The research request is empty");
        }
        if (request.contains("classified")) {
            throw new IllegalStateException("No sources are cleared for this topic");
        }
        return "Research summary: " + request + " -- three analyst reports agree on steady growth, "
                + "with price pressure from new entrants.";
    }
}
