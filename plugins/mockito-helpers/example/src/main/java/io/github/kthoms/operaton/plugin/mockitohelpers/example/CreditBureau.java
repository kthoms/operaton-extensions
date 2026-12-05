/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.example;

import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** The bureau that knows the credit score of applicants (an in-memory register with three applicants). */
@Component
public class CreditBureau {

    private static final Map<String, Integer> SCORES = Map.of("alice", 780, "bob", 640, "carol", 520);

    public Optional<Integer> scoreOf(String applicantId) {
        return Optional.ofNullable(SCORES.get(applicantId));
    }
}
