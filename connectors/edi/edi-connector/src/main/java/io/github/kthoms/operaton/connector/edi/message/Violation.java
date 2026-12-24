/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.message;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One problem found in a document. Names the place, never the value (EDI carries names, addresses and prices).
 *
 * @param category {@code SYNTAX} (the document is not well-formed EDI), {@code ENVELOPE} (control numbers, control
 *     counts, structure of the envelope), {@code SEGMENT} or {@code ELEMENT} (against the control codes or the schema)
 * @param code the name of the StAEDI validation error, or {@code NOT_WELL_FORMED}, {@code SEGMENT_OUTSIDE_TRANSACTION},
 *     {@code REPEATED_ELEMENT}, {@code BINARY_ELEMENT}, {@code TOO_MANY_SEGMENTS}
 * @param scope {@code INTERCHANGE}, {@code GROUP} or {@code TRANSACTION}: the envelope level the problem is in
 * @param segmentTag the tag of the segment, or {@code null}
 * @param segmentPosition the 1-based position of the segment in the document, 0 when unknown
 * @param transactionSegmentPosition the 1-based position in its transaction (the header is 1), 0 outside one
 * @param elementPosition the 1-based element position, 0 when the problem is not about an element
 * @param componentPosition the 1-based component position, 0 when not about a component
 * @param interchangeControlNumber the control number of the enclosing interchange, or {@code null}
 * @param groupControlNumber the control number of the enclosing group, or {@code null}
 * @param transactionControlNumber the control number of the enclosing transaction, or {@code null}
 */
public record Violation(
        String category,
        String code,
        String scope,
        String segmentTag,
        int segmentPosition,
        int transactionSegmentPosition,
        int elementPosition,
        int componentPosition,
        String interchangeControlNumber,
        String groupControlNumber,
        String transactionControlNumber) {

    /** The map form stored in process variables; absent places are absent keys. */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("category", category);
        map.put("code", code);
        map.put("scope", scope);
        put(map, "segmentTag", segmentTag);
        if (segmentPosition > 0) {
            map.put("segmentPosition", segmentPosition);
        }
        if (transactionSegmentPosition > 0) {
            map.put("transactionSegmentPosition", transactionSegmentPosition);
        }
        if (elementPosition > 0) {
            map.put("elementPosition", elementPosition);
        }
        if (componentPosition > 0) {
            map.put("componentPosition", componentPosition);
        }
        put(map, "interchangeControlNumber", interchangeControlNumber);
        put(map, "groupControlNumber", groupControlNumber);
        put(map, "transactionControlNumber", transactionControlNumber);
        return map;
    }

    private static void put(Map<String, Object> map, String key, String value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    /** A short description for exception messages: the place, no value. */
    public String describe() {
        StringBuilder text = new StringBuilder(code);
        if (segmentTag != null) {
            text.append(" in segment ").append(segmentTag);
        }
        if (segmentPosition > 0) {
            text.append(" (position ").append(segmentPosition).append(')');
        }
        if (elementPosition > 0) {
            text.append(", element ").append(elementPosition);
        }
        if (componentPosition > 0) {
            text.append(", component ").append(componentPosition);
        }
        return text.toString();
    }
}
