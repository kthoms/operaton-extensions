/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.example;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Checks the mapped order against the rules of the internal schema and sets {@code orderProblems} (a list of
 * messages) and {@code orderValid}.
 */
@Component("orderValidator")
public class OrderValidator implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        Map<?, ?> order = (Map<?, ?>) execution.getVariable("order");
        List<String> problems = new ArrayList<>();
        List<?> lines = (List<?>) order.get("lines");
        if (lines.isEmpty()) {
            problems.add("The order has no lines");
        }
        for (int i = 0; i < lines.size(); i++) {
            Map<?, ?> line = (Map<?, ?>) lines.get(i);
            if (((Number) line.get("quantity")).intValue() <= 0) {
                problems.add("Line %d: the quantity must be positive".formatted(i + 1));
            }
        }
        execution.setVariable("orderProblems", problems);
        execution.setVariable("orderValid", problems.isEmpty());
    }
}
