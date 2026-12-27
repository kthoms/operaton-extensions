/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.example;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Turns the parsed ORDERS interchange into an ORDRSP interchange map for the {@code WRITE} operation: the parties swap
 * sides, the BGM becomes a purchase order response that accepts the order without amendment (code 29) and the lines
 * are confirmed as ordered. Trailers are not part of the map: the connector computes the segment count and the
 * references.
 */
@Component("buildResponse")
public class BuildResponse implements JavaDelegate {

    @Override
    @SuppressWarnings("unchecked")
    public void execute(DelegateExecution execution) {
        Object order = execution.getVariable("orderInterchange");
        if (!(order instanceof Map)) {
            throw new IllegalStateException("The process variable 'orderInterchange' (the parsed order) is required");
        }
        Map<String, Object> reply =
                respond((Map<String, Object>) order, (String) execution.getVariable("acknowledgementNumber"));
        execution.setVariable("response", reply);
    }

    /** Builds the response for an EDIFACT ORDERS interchange. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> respond(Map<String, Object> order, String controlNumber) {
        if (!"EDIFACT".equals(order.get("standard"))) {
            throw new IllegalStateException("The example answers EDIFACT ORDERS only, not " + order.get("standard"));
        }
        Map<String, Object> reply = new LinkedHashMap<>(order);
        Map<String, Object> header = new LinkedHashMap<>((Map<String, Object>) order.get("header"));
        List<Object> unb = new ArrayList<>((List<Object>) header.get("elements"));
        // UNB: syntax, sender, recipient, date and time, control reference: sender and recipient swap
        Object sender = unb.get(1);
        unb.set(1, unb.get(2));
        unb.set(2, sender);
        unb.set(4, controlNumber);
        header.put("elements", unb);
        reply.put("header", header);
        reply.remove("trailer");
        reply.put("controlNumber", controlNumber);

        Map<String, Object> group = new LinkedHashMap<>(((List<Map<String, Object>>) order.get("groups")).get(0));
        Map<String, Object> transaction =
                new LinkedHashMap<>(((List<Map<String, Object>>) group.get("transactions")).get(0));
        transaction.remove("header");
        transaction.remove("trailer");
        transaction.put("type", "ORDRSP");
        transaction.put("controlNumber", "1");
        List<Object> segments = new ArrayList<>();
        for (Map<String, Object> segment : (List<Map<String, Object>>) transaction.get("segments")) {
            if ("BGM".equals(segment.get("tag"))) {
                List<Object> bgm = (List<Object>) segment.get("elements");
                Map<String, Object> response = new LinkedHashMap<>();
                response.put("tag", "BGM");
                response.put("elements", List.of("231", "R-" + bgm.get(1), "29"));
                segments.add(response);
            } else {
                segments.add(segment);
            }
        }
        transaction.put("segments", segments);
        group.put("transactions", List.of(transaction));
        group.remove("trailer");
        reply.put("groups", List.of(group));
        return reply;
    }
}
