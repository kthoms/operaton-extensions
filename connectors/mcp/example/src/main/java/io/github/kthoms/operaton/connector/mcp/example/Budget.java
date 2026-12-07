/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.example;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import org.springframework.stereotype.Component;

/** Reads the answer of the finance server's {@code check_budget} tool inside the purchase-request process ({@code ${budget.within(structuredContent, truncated)}}). */
@Component("budget")
public class Budget {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * @param structuredContent the JSON the tool returned: {@code {"status":"completed","outputs":{"withinBudget":true,...}}}
     * @param truncated the connector's {@code truncated} output: the answer was cut, so there is no JSON to read
     * @return whether the amount fits the budget
     * @throws IllegalStateException if the answer is not a completed budget check
     */
    public boolean within(String structuredContent, boolean truncated) {
        if (truncated || structuredContent == null) {
            throw new IllegalStateException(
                    "The budget check answer was cut or is empty (truncated=" + truncated + ")");
        }
        try {
            JsonNode answer = JSON.readTree(structuredContent);
            if (!"completed".equals(answer.path("status").asText())) {
                throw new IllegalStateException("The budget check did not complete: " + structuredContent);
            }
            JsonNode within = answer.path("outputs").path("withinBudget");
            if (!within.isBoolean()) {
                throw new IllegalStateException("The budget check returned no withinBudget: " + structuredContent);
            }
            return within.asBoolean();
        } catch (IOException e) {
            throw new IllegalStateException("The budget check answer is not JSON", e);
        }
    }
}
