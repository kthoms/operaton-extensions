/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.message;

import java.util.List;
import java.util.Map;

/**
 * Names and accessors of the map model of an interchange, shared by reader, writer and acknowledgements.
 *
 * <pre>
 * interchange: standard (X12 | EDIFACT), version, delimiters {segment, dataElement, componentElement, repetition,
 *              decimal, release}, controlNumber, sender {id, qualifier}, receiver {id, qualifier},
 *              header (segment), trailer (segment), segments [segment] (optional, X12 only: the TA1 between the header
 *              and the groups), groups [group]
 * group:       controlNumber, header (segment, absent for an EDIFACT interchange without UNG), trailer, transactions
 * transaction: type, version, controlNumber, header (segment), trailer (segment), segments [segment]
 * segment:     tag, elements [element]; element is a String, or a List of String components
 * </pre>
 */
public final class Model {

    public static final String X12 = "X12";
    public static final String EDIFACT = "EDIFACT";

    private Model() {}

    /** Whether the tag is one of the envelope segments of the standard (not a body segment). */
    static boolean isEnvelope(String standard, String tag) {
        return X12.equals(standard)
                ? List.of("ISA", "GS", "ST", "SE", "GE", "IEA").contains(tag)
                : List.of("UNA", "UNB", "UNG", "UNH", "UNT", "UNE", "UNZ").contains(tag);
    }

    /** The data element at the 0-based index as a string; the first component of a composite; null when absent. */
    static String element(Map<String, Object> segment, int index) {
        if (segment == null) {
            return null;
        }
        List<?> elements = (List<?>) segment.get("elements");
        if (index >= elements.size()) {
            return null;
        }
        Object element = elements.get(index);
        if (element instanceof List<?> components) {
            return components.isEmpty() ? null : (String) components.get(0);
        }
        return (String) element;
    }

    /** The component (0-based) of the element (0-based); a simple element is its own component 0. */
    static String component(Map<String, Object> segment, int index, int component) {
        if (segment == null) {
            return null;
        }
        List<?> elements = (List<?>) segment.get("elements");
        if (index >= elements.size()) {
            return null;
        }
        Object element = elements.get(index);
        if (element instanceof List<?> components) {
            return component < components.size() ? (String) components.get(component) : null;
        }
        return component == 0 ? (String) element : null;
    }
}
