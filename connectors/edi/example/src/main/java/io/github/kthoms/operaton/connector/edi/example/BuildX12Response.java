/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.example;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Turns the parsed X12 850 purchase order into an 855 purchase order acknowledgement map for the {@code WRITE}
 * operation: the parties swap sides, the {@code BEG} becomes a {@code BAK} that accepts the order (code {@code AC}, with
 * detail and no change) and every {@code PO1} line is confirmed with an {@code ACK*IA} (item accepted) of the ordered
 * quantity. Trailers are not part of the map: the connector computes the counts and the references.
 */
@Component("buildX12Response")
public class BuildX12Response implements JavaDelegate {

    private static final DateTimeFormatter ISA_DATE = DateTimeFormatter.ofPattern("yyMMdd");
    private static final DateTimeFormatter GS_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HHmm");

    @Override
    @SuppressWarnings("unchecked")
    public void execute(DelegateExecution execution) {
        Object order = execution.getVariable("orderInterchange");
        if (!(order instanceof Map)) {
            throw new IllegalStateException("The process variable 'orderInterchange' (the parsed order) is required");
        }
        execution.setVariable(
                "response",
                respond(
                        (Map<String, Object>) order,
                        (String) execution.getVariable("acknowledgementNumber"),
                        LocalDateTime.now()));
    }

    /** Builds the 855 for an X12 850 interchange. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> respond(Map<String, Object> order, String controlNumber, LocalDateTime now) {
        if (!"X12".equals(order.get("standard"))) {
            throw new IllegalStateException("This example answers X12 850 only, not " + order.get("standard"));
        }
        Map<String, Object> reply = new LinkedHashMap<>(order);
        reply.put(
                "header",
                swapped((Map<String, Object>) order.get("header"), 4, 8, now.format(ISA_DATE), now, controlNumber));
        reply.remove("trailer");
        reply.put("controlNumber", controlNumber);
        reply.put("sender", order.get("receiver"));
        reply.put("receiver", order.get("sender"));

        Map<String, Object> group = new LinkedHashMap<>(((List<Map<String, Object>>) order.get("groups")).get(0));
        Map<String, Object> groupHeader = new LinkedHashMap<>((Map<String, Object>) group.get("header"));
        List<Object> gs = new ArrayList<>((List<Object>) groupHeader.get("elements"));
        gs.set(0, "PR");
        Object gsSender = gs.get(1);
        gs.set(1, gs.get(2));
        gs.set(2, gsSender);
        gs.set(3, now.format(GS_DATE));
        gs.set(4, now.format(TIME));
        gs.set(5, Long.toString(Long.parseLong(controlNumber)));
        groupHeader.put("elements", gs);
        group.put("header", groupHeader);
        group.remove("trailer");

        Map<String, Object> transaction =
                new LinkedHashMap<>(((List<Map<String, Object>>) group.get("transactions")).get(0));
        transaction.remove("header");
        transaction.remove("trailer");
        transaction.put("type", "855");
        transaction.put("controlNumber", "0001");
        List<Object> segments = new ArrayList<>();
        for (Map<String, Object> segment : (List<Map<String, Object>>) transaction.get("segments")) {
            List<Object> e = (List<Object>) segment.get("elements");
            if ("BEG".equals(segment.get("tag"))) {
                // BEG: purpose, type, PO number, release, date -> BAK: purpose, acknowledgement type AC, PO number,
                // date
                segments.add(segment("BAK", "00", "AC", e.get(2), e.get(4)));
            } else if ("PO1".equals(segment.get("tag"))) {
                segments.add(segment);
                segments.add(segment("ACK", "IA", e.get(1), e.get(2)));
            } else {
                segments.add(segment);
            }
        }
        transaction.put("segments", segments);
        group.put("transactions", List.of(transaction));
        reply.put("groups", List.of(group));
        return reply;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> swapped(
            Map<String, Object> header, int senderIndex, int dateIndex, String date, LocalDateTime now, String number) {
        Map<String, Object> copy = new LinkedHashMap<>(header);
        List<Object> isa = new ArrayList<>((List<Object>) header.get("elements"));
        Object qualifier = isa.get(senderIndex);
        Object id = isa.get(senderIndex + 1);
        isa.set(senderIndex, isa.get(senderIndex + 2));
        isa.set(senderIndex + 1, isa.get(senderIndex + 3));
        isa.set(senderIndex + 2, qualifier);
        isa.set(senderIndex + 3, id);
        isa.set(dateIndex, date);
        isa.set(dateIndex + 1, now.format(TIME));
        isa.set(12, number);
        copy.put("elements", isa);
        return copy;
    }

    private static Map<String, Object> segment(String tag, Object... elements) {
        Map<String, Object> segment = new LinkedHashMap<>();
        segment.put("tag", tag);
        segment.put("elements", new ArrayList<>(List.of(elements)));
        return segment;
    }
}
