/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.message;

import java.math.BigDecimal;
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
 *
 * A transaction without a header gets one written from type, version, controlNumber and the optional agency (the
 * controlling agency code of the EDIFACT UNH S009, default UN).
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
        return element(segment, index, pathOf(segment));
    }

    /**
     * As {@link #element(Map, int)}; {@code path} names the segment in the message.
     *
     * @throws EdiDataException when the segment has no list of elements, or the element is neither a string, a number
     *     nor a list of such
     */
    static String element(Map<String, Object> segment, int index, String path) {
        if (segment == null) {
            return null;
        }
        List<?> elements = elements(segment, path);
        if (index >= elements.size()) {
            return null;
        }
        Object element = elements.get(index);
        String where = "%s.elements[%d]".formatted(path, index);
        if (element instanceof List<?> components) {
            return components.isEmpty() ? null : text(components.get(0), where + "[0]");
        }
        return text(element, where);
    }

    /** The component (0-based) of the element (0-based); a simple element is its own component 0. */
    static String component(Map<String, Object> segment, int index, int component) {
        return component(segment, index, component, pathOf(segment));
    }

    /** As {@link #component(Map, int, int)}; {@code path} names the segment in the message. */
    static String component(Map<String, Object> segment, int index, int component, String path) {
        if (segment == null) {
            return null;
        }
        List<?> elements = elements(segment, path);
        if (index >= elements.size()) {
            return null;
        }
        Object element = elements.get(index);
        String where = "%s.elements[%d]".formatted(path, index);
        if (element instanceof List<?> components) {
            return component < components.size()
                    ? text(components.get(component), "%s[%d]".formatted(where, component))
                    : null;
        }
        return component == 0 ? text(element, where) : null;
    }

    private static String pathOf(Map<String, Object> segment) {
        return segment == null ? "segment" : "segment " + segment.get("tag");
    }

    private static List<?> elements(Map<String, Object> segment, String path) {
        Object elements = segment.get("elements");
        if (elements == null) {
            throw new EdiDataException("%s.elements is required".formatted(path));
        }
        if (!(elements instanceof List<?> list)) {
            throw new EdiDataException("%s.elements must be a list".formatted(path));
        }
        return list;
    }

    /** A string as is, a number as a plain decimal (a control reference 1001 written as a number is "1001"). */
    private static String text(Object value, String path) {
        if (value == null) {
            return null;
        }
        if (value instanceof CharSequence text) {
            return text.toString();
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (value instanceof Number number) {
            return number.toString();
        }
        throw new EdiDataException("%s must be a string, a number or a list of components, got %s"
                .formatted(path, value.getClass().getName()));
    }
}
