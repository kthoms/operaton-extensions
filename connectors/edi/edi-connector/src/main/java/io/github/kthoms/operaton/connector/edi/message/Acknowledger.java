/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.message;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Builds the acknowledgement of a received interchange as a map model ({@link Model}): a 997 functional
 * acknowledgement for X12 (one per group), a CONTRL message for EDIFACT. A transaction is rejected when any problem was
 * found in it; the problems are reported by place and error code, never with the data. Stateless, thread-safe.
 */
final class Acknowledger {

    /** The acknowledgement model and what it says. */
    record Acknowledgement(Map<String, Object> interchange, Map<String, Object> summary, boolean accepted) {}

    private static final DateTimeFormatter X12_DATE = DateTimeFormatter.ofPattern("yyMMdd");
    private static final DateTimeFormatter X12_GROUP_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HHmm");

    private Acknowledger() {}

    private record TransactionKey(String group, String transaction) {}

    /**
     * The violations grouped once by the level they belong to, so that no transaction rescans the whole list.
     *
     * @param interchange the problems of the interchange level
     * @param groups the problems of the group level by group control number
     * @param transactions the problems of the transaction level by group and transaction control number
     */
    private record Index(
            List<Violation> interchange,
            Map<String, List<Violation>> groups,
            Map<TransactionKey, List<Violation>> transactions) {

        static Index of(List<Violation> violations) {
            List<Violation> interchange = new ArrayList<>();
            Map<String, List<Violation>> groups = new HashMap<>();
            Map<TransactionKey, List<Violation>> transactions = new HashMap<>();
            for (Violation violation : violations) {
                switch (violation.scope()) {
                    case "TRANSACTION" ->
                        transactions
                                .computeIfAbsent(
                                        new TransactionKey(
                                                violation.groupControlNumber(), violation.transactionControlNumber()),
                                        k -> new ArrayList<>())
                                .add(violation);
                    case "GROUP" ->
                        groups.computeIfAbsent(violation.groupControlNumber(), k -> new ArrayList<>())
                                .add(violation);
                    default -> interchange.add(violation);
                }
            }
            return new Index(interchange, groups, transactions);
        }

        List<Violation> group(String groupReference) {
            return groups.getOrDefault(groupReference, List.of());
        }

        List<Violation> transaction(String groupReference, String reference) {
            return transactions.getOrDefault(new TransactionKey(groupReference, reference), List.of());
        }

        int groupErrorCount() {
            return groups.values().stream().mapToInt(List::size).sum();
        }
    }

    @SuppressWarnings("unchecked")
    static Acknowledgement acknowledge(
            Map<String, Object> received, List<Violation> violations, String controlNumber, LocalDateTime now) {
        Objects.requireNonNull(controlNumber, "controlNumber");
        boolean x12 = Model.X12.equals(received.get("standard"));
        Map<String, Object> header = (Map<String, Object>) received.get("header");
        if (header == null) {
            throw new EdiDataException("The received interchange has no header segment to address the acknowledgement");
        }
        Index index = Index.of(violations);
        long interchangeErrors = index.interchange().size();
        List<Object> transactionSummaries = new ArrayList<>();
        Map<String, Object> ack = new LinkedHashMap<>();
        ack.put("standard", received.get("standard"));
        ack.put("delimiters", received.get("delimiters"));
        boolean accepted = interchangeErrors == 0;
        List<Map<String, Object>> groups = new ArrayList<>();
        if (x12) {
            if (!controlNumber.matches("[0-9]{1,9}")) {
                throw new EdiOperationException(
                        "Parameter 'controlNumber' must be 1 to 9 digits for an X12 acknowledgement");
            }
            ack.put("header", isa(header, controlNumber, now));
            if (interchangeErrors > 0) {
                // the interchange-level error report of X12 is the TA1; the 997 below rejects every group as well
                ack.put("segments", List.of(ta1(header, index.interchange().get(0))));
            }
            for (Object group : (List<Object>) received.get("groups")) {
                accepted &= x12Group(
                        (Map<String, Object>) group,
                        index,
                        interchangeErrors > 0,
                        controlNumber,
                        now,
                        groups,
                        transactionSummaries);
            }
        } else {
            if (!controlNumber.matches("[A-Za-z0-9._-]{1,14}")) {
                throw new EdiOperationException(
                        "Parameter 'controlNumber' must be 1 to 14 letters, digits, '.', '_' or '-' for a CONTRL");
            }
            ack.put("header", unb(header, controlNumber, now));
            accepted &= contrl(received, index, groups, transactionSummaries);
        }
        ack.put("groups", groups);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("type", x12 ? "997" : "CONTRL");
        summary.put("controlNumber", controlNumber);
        summary.put("accepted", accepted);
        summary.put("interchangeErrorCount", (int) interchangeErrors);
        summary.put("groupErrorCount", index.groupErrorCount());
        summary.put("transactions", transactionSummaries);
        return new Acknowledgement(ack, summary, accepted);
    }

    // ---- X12 997

    @SuppressWarnings("unchecked")
    private static boolean x12Group(
            Map<String, Object> group,
            Index index,
            boolean interchangeRejected,
            String controlNumber,
            LocalDateTime now,
            List<Map<String, Object>> groups,
            List<Object> summaries) {
        Map<String, Object> groupHeader = (Map<String, Object>) group.get("header");
        String groupReference = (String) group.get("controlNumber");
        List<Object> body = new ArrayList<>();
        List<Object> ak1 = new ArrayList<>(List.of(nz(Model.element(groupHeader, 0)), nz(groupReference)));
        String version = Model.element(groupHeader, 7);
        if (version != null && !version.isEmpty()) {
            ak1.add(version);
        }
        body.add(segment("AK1", ak1));
        List<Map<String, Object>> transactions = (List<Map<String, Object>>) group.get("transactions");
        int acceptedTransactions = 0;
        List<Violation> groupProblems = index.group(groupReference);
        boolean groupAccepted = groupProblems.isEmpty() && !interchangeRejected;
        for (Map<String, Object> transaction : transactions) {
            String reference = (String) transaction.get("controlNumber");
            List<Violation> own = index.transaction(groupReference, reference);
            body.add(segment("AK2", List.of(nz((String) transaction.get("type")), nz(reference))));
            // one AK3 per segment with problems, its element problems as AK4
            Map<Integer, List<Violation>> bySegment = new LinkedHashMap<>();
            for (Violation violation : own) {
                if (!"ENVELOPE".equals(violation.category()) || violation.transactionSegmentPosition() > 0) {
                    bySegment
                            .computeIfAbsent(violation.transactionSegmentPosition(), k -> new ArrayList<>())
                            .add(violation);
                }
            }
            boolean mismatchReference = own.stream().anyMatch(v -> "CONTROL_REFERENCE_MISMATCH".equals(v.code()));
            boolean mismatchCount =
                    own.stream().anyMatch(v -> "CONTROL_COUNT_DOES_NOT_MATCH_ACTUAL_COUNT".equals(v.code()));
            boolean segmentProblems = false;
            for (Map.Entry<Integer, List<Violation>> entry : bySegment.entrySet()) {
                List<Violation> inSegment = entry.getValue().stream()
                        .filter(v -> !"ENVELOPE".equals(v.category()))
                        .toList();
                if (inSegment.isEmpty()) {
                    continue;
                }
                segmentProblems = true;
                Violation first = inSegment.get(0);
                String segmentCode = inSegment.stream()
                        .filter(v -> "SEGMENT".equals(v.category()))
                        .map(v -> segmentErrorCode(v.code()))
                        .findFirst()
                        .orElse("8");
                body.add(segment(
                        "AK3", List.of(nz(first.segmentTag()), Integer.toString(entry.getKey()), "", segmentCode)));
                for (Violation violation : inSegment) {
                    if ("ELEMENT".equals(violation.category()) && violation.elementPosition() > 0) {
                        Object position = violation.componentPosition() > 0
                                ? List.of(
                                        Integer.toString(violation.elementPosition()),
                                        Integer.toString(violation.componentPosition()))
                                : Integer.toString(violation.elementPosition());
                        body.add(segment("AK4", List.of(position, "", elementErrorCode(violation.code()))));
                    }
                }
            }
            boolean rejected = !own.isEmpty() || interchangeRejected;
            List<Object> ak5 = new ArrayList<>();
            ak5.add(rejected ? "R" : "A");
            if (segmentProblems) {
                ak5.add("5");
            }
            if (mismatchReference) {
                ak5.add("3");
            }
            if (mismatchCount) {
                ak5.add("4");
            }
            if (!own.isEmpty() && ak5.size() == 1) {
                ak5.add("5");
            }
            body.add(segment("AK5", ak5));
            if (!rejected) {
                acceptedTransactions++;
            }
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("type", transaction.get("type"));
            summary.put("controlNumber", reference);
            summary.put("status", rejected ? "REJECTED" : "ACCEPTED");
            summary.put("errorCount", own.size());
            summaries.add(summary);
        }
        String code = !groupAccepted
                ? "R"
                : acceptedTransactions == transactions.size() ? "A" : acceptedTransactions == 0 ? "R" : "P";
        List<Object> ak9 = new ArrayList<>(List.of(
                code,
                Integer.toString(transactions.size()),
                Integer.toString(transactions.size()),
                Integer.toString(acceptedTransactions)));
        // AK905: 4 the control numbers of GS and GE differ, 5 the transaction count of GE is wrong; other group
        // problems
        // have no code
        if (groupProblems.stream().anyMatch(v -> "CONTROL_REFERENCE_MISMATCH".equals(v.code()))) {
            ak9.add("4");
        }
        if (groupProblems.stream().anyMatch(v -> "CONTROL_COUNT_DOES_NOT_MATCH_ACTUAL_COUNT".equals(v.code()))) {
            ak9.add("5");
        }
        body.add(segment("AK9", ak9));
        int ackGroup = groups.size() + 1;
        String transactionReference = "%04d".formatted(ackGroup);
        Map<String, Object> ackGroupMap = new LinkedHashMap<>();
        ackGroupMap.put(
                "header",
                segment(
                        "GS",
                        List.of(
                                "FA",
                                nz(Model.element(groupHeader, 2)),
                                nz(Model.element(groupHeader, 1)),
                                now.format(X12_GROUP_DATE),
                                now.format(TIME),
                                Integer.toString(ackGroup),
                                "X",
                                version == null || version.isEmpty() ? "004010" : version)));
        Map<String, Object> ackTransaction = new LinkedHashMap<>();
        ackTransaction.put("type", "997");
        ackTransaction.put("controlNumber", transactionReference);
        ackTransaction.put("segments", body);
        ackGroupMap.put("transactions", List.of(ackTransaction));
        groups.add(ackGroupMap);
        return acceptedTransactions == transactions.size() && groupAccepted;
    }

    /** The TA1 interchange acknowledgement: a rejection (R) with the note of the first interchange-level problem. */
    private static Map<String, Object> ta1(Map<String, Object> received, Violation first) {
        String note = switch (first.code()) {
            case "CONTROL_REFERENCE_MISMATCH" -> "001";
            case "CONTROL_COUNT_DOES_NOT_MATCH_ACTUAL_COUNT" -> "021";
            default -> "024";
        };
        return segment(
                "TA1",
                List.of(
                        nz(Model.element(received, 12)),
                        nz(Model.element(received, 8)),
                        nz(Model.element(received, 9)),
                        "R",
                        note));
    }

    private static Map<String, Object> isa(Map<String, Object> received, String controlNumber, LocalDateTime now) {
        List<Object> e = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            e.add(nz(Model.element(received, i)));
        }
        List<Object> swapped = new ArrayList<>(e);
        swapped.set(4, e.get(6));
        swapped.set(5, e.get(7));
        swapped.set(6, e.get(4));
        swapped.set(7, e.get(5));
        swapped.set(8, now.format(X12_DATE));
        swapped.set(9, now.format(TIME));
        swapped.set(12, controlNumber);
        swapped.set(13, "0");
        return segment("ISA", swapped);
    }

    // segment error codes of the 997 (AK304) and element error codes (AK403)

    static String segmentErrorCode(String code) {
        return switch (code) {
            case "UNRECOGNIZED_SEGMENT_ID" -> "1";
            case "UNEXPECTED_SEGMENT" -> "2";
            case "MANDATORY_SEGMENT_MISSING",
                    "CONDITIONAL_REQUIRED_SEGMENT_MISSING",
                    "IMPLEMENTATION_SEGMENT_BELOW_MINIMUM_USE",
                    "IMPLEMENTATION_DEPENDENT_SEGMENT_MISSING" -> "3";
            case "LOOP_OCCURS_OVER_MAXIMUM_TIMES" -> "4";
            case "SEGMENT_EXCEEDS_MAXIMUM_USE" -> "5";
            case "SEGMENT_NOT_IN_DEFINED_TRANSACTION_SET", "IMPLEMENTATION_UNUSED_SEGMENT_PRESENT" -> "6";
            case "SEGMENT_NOT_IN_PROPER_SEQUENCE" -> "7";
            default -> "8";
        };
    }

    static String elementErrorCode(String code) {
        return switch (code) {
            case "REQUIRED_DATA_ELEMENT_MISSING", "IMPLEMENTATION_TOO_FEW_REPETITIONS" -> "1";
            case "CONDITIONAL_REQUIRED_DATA_ELEMENT_MISSING", "IMPLEMENTATION_DEPENDENT_DATA_ELEMENT_MISSING" -> "2";
            case "TOO_MANY_DATA_ELEMENTS",
                    "TOO_MANY_REPETITIONS",
                    "TOO_MANY_COMPONENTS",
                    "IMPLEMENTATION_UNUSED_DATA_ELEMENT_PRESENT" -> "3";
            case "DATA_ELEMENT_TOO_SHORT" -> "4";
            case "DATA_ELEMENT_TOO_LONG" -> "5";
            case "INVALID_CHARACTER_DATA", "IMPLEMENTATION_PATTERN_MATCH_FAILURE" -> "6";
            case "INVALID_CODE_VALUE", "IMPLEMENTATION_INVALID_CODE_VALUE" -> "7";
            case "INVALID_DATE" -> "8";
            case "INVALID_TIME" -> "9";
            case "EXCLUSION_CONDITION_VIOLATED", "IMPLEMENTATION_DEPENDENT_UNUSED_DATA_ELEMENT_PRESENT" -> "10";
            default -> "6";
        };
    }

    // ---- EDIFACT CONTRL

    private static Map<String, Object> unb(Map<String, Object> received, String controlNumber, LocalDateTime now) {
        List<Object> elements = new ArrayList<>();
        elements.add(composite(received, 0));
        elements.add(composite(received, 2));
        elements.add(composite(received, 1));
        // the date of syntax version 4 has 4 digits for the year
        boolean version4 = "4".equals(Model.component(received, 0, 1));
        elements.add(List.of(now.format(version4 ? X12_GROUP_DATE : X12_DATE), now.format(TIME)));
        elements.add(controlNumber);
        return segment("UNB", elements);
    }

    @SuppressWarnings("unchecked")
    private static boolean contrl(
            Map<String, Object> received, Index index, List<Map<String, Object>> groups, List<Object> summaries) {
        Map<String, Object> header = (Map<String, Object>) received.get("header");
        String syntaxVersion = Model.component(header, 0, 1);
        List<Object> identifier =
                "4".equals(syntaxVersion) ? List.of("CONTRL", "4", "2", "UN") : List.of("CONTRL", "D", "3", "UN");
        // the problems of a group without UNG (messages straight in the interchange) are the interchange's
        long interchangeErrors = index.interchange().size();
        for (Object groupObject : (List<Object>) received.get("groups")) {
            Map<String, Object> group = (Map<String, Object>) groupObject;
            if (group.get("header") == null) {
                interchangeErrors +=
                        index.group((String) group.get("controlNumber")).size();
            }
        }
        List<Object> body = new ArrayList<>();
        List<Object> uci = new ArrayList<>();
        uci.add(nz((String) received.get("controlNumber")));
        uci.add(composite(header, 1));
        uci.add(composite(header, 2));
        uci.add(interchangeErrors == 0 ? "7" : "4");
        if (interchangeErrors > 0) {
            uci.add("18");
        }
        body.add(segment("UCI", uci));
        boolean accepted = interchangeErrors == 0;
        for (Object groupObject : (List<Object>) received.get("groups")) {
            Map<String, Object> group = (Map<String, Object>) groupObject;
            String groupReference = (String) group.get("controlNumber");
            Map<String, Object> groupHeader = (Map<String, Object>) group.get("header");
            if (groupHeader != null) {
                // the group response: UCF with the problems of the UNG/UNE pair; its messages follow
                boolean groupRejected =
                        interchangeErrors > 0 || !index.group(groupReference).isEmpty();
                accepted &= !groupRejected;
                List<Object> ucf = new ArrayList<>();
                ucf.add(nz(groupReference));
                ucf.add(composite(groupHeader, 1));
                ucf.add(composite(groupHeader, 2));
                ucf.add(groupRejected ? "4" : "7");
                if (groupRejected) {
                    ucf.add("18");
                }
                body.add(segment("UCF", ucf));
            }
            for (Map<String, Object> transaction : (List<Map<String, Object>>) group.get("transactions")) {
                String reference = (String) transaction.get("controlNumber");
                List<Violation> own = index.transaction(groupReference, reference);
                // an interchange that is rejected (UCI action 4) rejects what it holds, as AK5/AK9 do for X12
                boolean rejected = interchangeErrors > 0 || !own.isEmpty();
                accepted &= !rejected;
                List<Violation> details = own.stream()
                        .filter(v -> !"ENVELOPE".equals(v.category()) && v.segmentPosition() > 0)
                        .toList();
                List<Object> ucm = new ArrayList<>();
                ucm.add(nz(reference));
                ucm.add(composite((Map<String, Object>) transaction.get("header"), 1));
                ucm.add(rejected ? "4" : "7");
                if (rejected && details.isEmpty()) {
                    ucm.add("18");
                }
                body.add(segment("UCM", ucm));
                Map<Integer, List<Violation>> bySegment = new LinkedHashMap<>();
                for (Violation violation : details) {
                    bySegment
                            .computeIfAbsent(violation.transactionSegmentPosition(), k -> new ArrayList<>())
                            .add(violation);
                }
                for (Map.Entry<Integer, List<Violation>> entry : bySegment.entrySet()) {
                    List<Object> ucs = new ArrayList<>(List.of(Integer.toString(entry.getKey())));
                    entry.getValue().stream()
                            .filter(v -> "SEGMENT".equals(v.category()))
                            .findFirst()
                            .ifPresent(v -> ucs.add(contrlErrorCode(v.code())));
                    body.add(segment("UCS", ucs));
                    for (Violation violation : entry.getValue()) {
                        if ("ELEMENT".equals(violation.category())) {
                            Object position = violation.componentPosition() > 0
                                    ? List.of(
                                            Integer.toString(violation.elementPosition()),
                                            Integer.toString(violation.componentPosition()))
                                    : Integer.toString(Math.max(violation.elementPosition(), 1));
                            body.add(segment("UCD", List.of(contrlErrorCode(violation.code()), position)));
                        }
                    }
                }
                Map<String, Object> summary = new LinkedHashMap<>();
                summary.put("type", transaction.get("type"));
                summary.put("controlNumber", reference);
                summary.put("status", rejected ? "REJECTED" : "ACCEPTED");
                summary.put("errorCount", own.size());
                summaries.add(summary);
            }
        }
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("header", segment("UNH", List.of("1", identifier)));
        message.put("segments", body);
        message.put("type", "CONTRL");
        message.put("controlNumber", "1");
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("transactions", List.of(message));
        groups.add(group);
        return accepted;
    }

    /** The syntax error code (0085); conservative: only codes that every directory version defines. */
    static String contrlErrorCode(String code) {
        return switch (code) {
            case "REQUIRED_DATA_ELEMENT_MISSING",
                    "CONDITIONAL_REQUIRED_DATA_ELEMENT_MISSING",
                    "MANDATORY_SEGMENT_MISSING",
                    "CONDITIONAL_REQUIRED_SEGMENT_MISSING" -> "13";
            case "UNEXPECTED_SEGMENT",
                    "SEGMENT_NOT_IN_PROPER_SEQUENCE",
                    "SEGMENT_NOT_IN_DEFINED_TRANSACTION_SET",
                    "UNRECOGNIZED_SEGMENT_ID" -> "15";
            case "TOO_MANY_DATA_ELEMENTS", "TOO_MANY_COMPONENTS" -> "16";
            case "INVALID_CODE_VALUE", "INVALID_DATE", "INVALID_TIME" -> "12";
            default -> "18";
        };
    }

    // ---- helpers

    private static Object composite(Map<String, Object> segment, int index) {
        List<?> elements = (List<?>) segment.get("elements");
        if (index >= elements.size()) {
            return "";
        }
        return elements.get(index);
    }

    private static Map<String, Object> segment(String tag, List<Object> elements) {
        Map<String, Object> segment = new LinkedHashMap<>();
        segment.put("tag", tag);
        segment.put("elements", elements);
        return segment;
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }
}
