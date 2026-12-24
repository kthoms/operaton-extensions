/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.message;

import io.xlate.edi.schema.EDISchemaException;
import io.xlate.edi.schema.Schema;
import io.xlate.edi.schema.SchemaFactory;
import io.xlate.edi.stream.EDIOutputFactory;
import io.xlate.edi.stream.EDIStreamConstants.Delimiters;
import io.xlate.edi.stream.EDIStreamException;
import io.xlate.edi.stream.EDIStreamWriter;
import io.xlate.edi.stream.EDIValidationException;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Writes interchanges from the map model ({@link Model}). The envelope trailers (SE, GE, IEA / UNT, UNE, UNZ) are
 * computed: counts and control numbers come from the headers, so a trailer can never disagree with its header. Element
 * values are padded to their length where the standard fixes it (the X12 ISA segment) and EDIFACT release characters
 * are written where a value holds a delimiter. Stateless apart from the limits, so thread-safe.
 */
final class InterchangeWriter {

    private static final Pattern TAG = Pattern.compile("[A-Z][A-Z0-9]{1,2}");

    private final Settings settings;

    InterchangeWriter(Settings settings) {
        this.settings = settings;
    }

    /**
     * @throws EdiDataException when the model is incomplete or breaks a rule of the envelope, or the document would
     *     exceed a limit
     */
    byte[] write(List<Map<String, Object>> interchanges, Charset charset) {
        if (interchanges.isEmpty()) {
            throw new EdiDataException("There is no interchange to write");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int[] segments = {0};
        for (int i = 0; i < interchanges.size(); i++) {
            writeInterchange(out, interchanges.get(i), "interchanges[%d]".formatted(i), charset, segments);
        }
        if (out.size() > settings.maxDocumentBytes()) {
            throw new EdiDataException("The document is larger than the limit of %d bytes (maxDocumentBytes)"
                    .formatted(settings.maxDocumentBytes()));
        }
        return out.toByteArray();
    }

    private void writeInterchange(
            ByteArrayOutputStream out, Map<String, Object> interchange, String path, Charset charset, int[] counter) {
        String standard = text(interchange, "standard", path, true).toUpperCase(Locale.ROOT);
        if (!Model.X12.equals(standard) && !Model.EDIFACT.equals(standard)) {
            throw new EdiDataException("%s.standard must be X12 or EDIFACT".formatted(path));
        }
        boolean x12 = Model.X12.equals(standard);
        Map<String, Object> header = map(interchange, "header", path, true);
        checkTag(header, x12 ? "ISA" : "UNB", path + ".header");
        List<Object> groups = list(interchange, "groups", path, true);
        if (groups.isEmpty()) {
            throw new EdiDataException("%s.groups must not be empty".formatted(path));
        }
        String headerPath = path + ".header";
        String[] version = x12
                ? new String[] {Model.element(header, 11, headerPath)}
                : new String[] {Model.component(header, 0, 0, headerPath), Model.component(header, 0, 1, headerPath)};
        if (version[0] == null || version[0].isBlank() || (!x12 && version[1] == null)) {
            throw new EdiDataException("%s.header does not carry the syntax version".formatted(path));
        }
        EDIOutputFactory factory = EDIOutputFactory.newFactory();
        factory.setProperty(EDIOutputFactory.FORMAT_ELEMENTS, true);
        delimiters(factory, interchange, x12, path);
        try (EDIStreamWriter writer = factory.createEDIStreamWriter(out, charset.name())) {
            Schema control = SchemaFactory.newFactory().getControlSchema(standard, version);
            writer.setControlSchema(control);
            writer.startInterchange();
            segment(writer, header, path + ".header", x12, counter);
            String interchangeReference = Model.element(header, x12 ? 12 : 4, path + ".header");
            requireReference(interchangeReference, path + ".header");
            // segments between the header and the groups: the X12 TA1 interchange acknowledgement
            List<Object> interchangeSegments = list(interchange, "segments", path, false);
            for (int s = 0; s < interchangeSegments.size(); s++) {
                String segmentPath = "%s.segments[%d]".formatted(path, s);
                Map<String, Object> segment = cast(interchangeSegments.get(s), segmentPath);
                if (!x12 || !"TA1".equals(text(segment, "tag", segmentPath, true))) {
                    throw new EdiDataException(
                            "%s.tag must be TA1; only the X12 TA1 may stand between the header and the groups"
                                    .formatted(segmentPath));
                }
                segment(writer, segment, segmentPath, x12, counter);
            }

            int transactionTotal = 0;
            int groupsWithHeader = 0;
            for (int g = 0; g < groups.size(); g++) {
                String groupPath = "%s.groups[%d]".formatted(path, g);
                Map<String, Object> group = cast(groups.get(g), groupPath);
                Map<String, Object> groupHeader = map(group, "header", groupPath, x12);
                String groupReference = null;
                if (groupHeader != null) {
                    groupsWithHeader++;
                    checkTag(groupHeader, x12 ? "GS" : "UNG", groupPath + ".header");
                    segment(writer, groupHeader, groupPath + ".header", x12, counter);
                    groupReference = Model.element(groupHeader, x12 ? 5 : 4, groupPath + ".header");
                    requireReference(groupReference, groupPath + ".header");
                }
                List<Object> transactions = list(group, "transactions", groupPath, true);
                if (transactions.isEmpty()) {
                    throw new EdiDataException("%s.transactions must not be empty".formatted(groupPath));
                }
                for (int t = 0; t < transactions.size(); t++) {
                    transaction(
                            writer,
                            cast(transactions.get(t), "%s.transactions[%d]".formatted(groupPath, t)),
                            "%s.transactions[%d]".formatted(groupPath, t),
                            x12,
                            counter);
                }
                transactionTotal += transactions.size();
                if (groupHeader != null) {
                    segment(writer, trailer(x12 ? "GE" : "UNE", transactions.size(), groupReference), "", x12, counter);
                }
            }
            if (groupsWithHeader != 0 && groupsWithHeader != groups.size()) {
                throw new EdiDataException("%s.groups: either every group has a header or none".formatted(path));
            }
            int count = x12 || groupsWithHeader > 0 ? groups.size() : transactionTotal;
            segment(writer, trailer(x12 ? "IEA" : "UNZ", count, interchangeReference), "", x12, counter);
            writer.endInterchange();
        } catch (EDIValidationException e) {
            throw new EdiDataException("The interchange cannot be written: %s in segment %s, element %d, component %d"
                    .formatted(
                            e.getError(),
                            e.getLocation().getSegmentTag(),
                            Math.max(e.getLocation().getElementPosition(), 0),
                            Math.max(e.getLocation().getComponentPosition(), 0)));
        } catch (IllegalArgumentException e) {
            if (!isUnescapableDelimiter(e)) {
                // not the partner's data: a defect of this connector or of the runtime; fail the call, not routable
                throw EdiOperationException.libraryFailure("The interchange cannot be written", e);
            }
            // thrown by StAEDI for a value that holds a delimiter the standard cannot escape (X12); its text names the
            // delimiter only
            throw new EdiDataException(
                    "The interchange cannot be written: a value contains a delimiter that cannot be escaped",
                    new EdiOperationException.LibraryFailure(e));
        } catch (EDISchemaException | EDIStreamException | IllegalStateException e) {
            throw EdiOperationException.libraryFailure("The interchange cannot be written", e);
        }
    }

    /** Whether StAEDI itself refused a value for holding a separator it has no escape for ({@code writeElementData}). */
    static boolean isUnescapableDelimiter(IllegalArgumentException e) {
        StackTraceElement[] frames = e.getStackTrace();
        return frames.length > 0
                && frames[0].getClassName().startsWith("io.xlate.edi.")
                && e.getMessage() != null
                && e.getMessage().startsWith("Value contains separator");
    }

    private void transaction(
            EDIStreamWriter writer, Map<String, Object> transaction, String path, boolean x12, int[] counter)
            throws EDIStreamException {
        Map<String, Object> header = map(transaction, "header", path, false);
        if (header == null) {
            header = transactionHeader(transaction, path, x12);
        }
        checkTag(header, x12 ? "ST" : "UNH", path + ".header");
        String reference = Model.element(header, x12 ? 1 : 0, path + ".header");
        requireReference(reference, path + ".header");
        List<Object> body = list(transaction, "segments", path, true);
        segment(writer, header, path + ".header", x12, counter);
        for (int s = 0; s < body.size(); s++) {
            Map<String, Object> segment = cast(body.get(s), "%s.segments[%d]".formatted(path, s));
            String tag = text(segment, "tag", "%s.segments[%d]".formatted(path, s), true);
            if (Model.isEnvelope(x12 ? Model.X12 : Model.EDIFACT, tag)) {
                throw new EdiDataException(
                        "%s.segments[%d].tag %s is an envelope segment; envelopes are written from the headers"
                                .formatted(path, s, tag));
            }
            segment(writer, segment, "%s.segments[%d]".formatted(path, s), x12, counter);
        }
        segment(writer, trailer(x12 ? "SE" : "UNT", body.size() + 2, reference), "", x12, counter);
    }

    private static Map<String, Object> transactionHeader(Map<String, Object> transaction, String path, boolean x12) {
        String type = text(transaction, "type", path, true);
        String reference = text(transaction, "controlNumber", path, true);
        if (x12) {
            return Map.of("tag", "ST", "elements", List.of(type, reference));
        }
        String version = text(transaction, "version", path, true);
        if (version.length() < 2) {
            throw new EdiDataException("%s.version must be the directory, such as D96A".formatted(path));
        }
        String agency = text(transaction, "agency", path, false);
        List<Object> identifier =
                List.of(type, version.substring(0, 1), version.substring(1), agency == null ? "UN" : agency);
        return Map.of("tag", "UNH", "elements", List.of(reference, identifier));
    }

    private static Map<String, Object> trailer(String tag, int count, String reference) {
        return Map.of("tag", tag, "elements", List.of(Integer.toString(count), reference));
    }

    private void delimiters(EDIOutputFactory factory, Map<String, Object> interchange, boolean x12, String path) {
        Map<String, Object> given = map(interchange, "delimiters", path, false);
        Map<String, Character> chosen = new LinkedHashMap<>();
        chosen.put("segment", delimiter(given, "segment", x12 ? '~' : '\'', path));
        chosen.put("dataElement", delimiter(given, "dataElement", x12 ? '*' : '+', path));
        chosen.put("componentElement", delimiter(given, "componentElement", x12 ? '>' : ':', path));
        if (!x12) {
            chosen.put("release", delimiter(given, "release", '?', path));
            chosen.put("decimal", delimiter(given, "decimal", '.', path));
        }
        // a delimiter that is a letter, a digit or a space cannot be told from data; two equal ones cannot be told
        // apart
        Map<Character, String> seen = new HashMap<>();
        for (Map.Entry<String, Character> entry : chosen.entrySet()) {
            char c = entry.getValue();
            if (Character.isLetterOrDigit(c) || Character.isSpaceChar(c)) {
                throw new EdiDataException(
                        "%s.delimiters.%s must not be a letter, a digit or a space".formatted(path, entry.getKey()));
            }
            String other = seen.put(c, entry.getKey());
            if (other != null) {
                throw new EdiDataException(
                        "%s.delimiters.%s and %s must be different characters".formatted(path, other, entry.getKey()));
            }
        }
        factory.setProperty(Delimiters.SEGMENT, chosen.get("segment"));
        factory.setProperty(Delimiters.DATA_ELEMENT, chosen.get("dataElement"));
        factory.setProperty(Delimiters.COMPONENT_ELEMENT, chosen.get("componentElement"));
        if (!x12) {
            factory.setProperty(Delimiters.RELEASE, chosen.get("release"));
            factory.setProperty(Delimiters.DECIMAL, chosen.get("decimal"));
        }
    }

    private static char delimiter(Map<String, Object> given, String name, char fallback, String path) {
        Object value = given == null ? null : given.get(name);
        if (value == null) {
            return fallback;
        }
        if (!(value instanceof CharSequence text) || text.length() != 1) {
            throw new EdiDataException("%s.delimiters.%s must be a single character".formatted(path, name));
        }
        return text.charAt(0);
    }

    private void segment(EDIStreamWriter writer, Map<String, Object> segment, String path, boolean x12, int[] counter)
            throws EDIStreamException {
        if (++counter[0] > settings.maxSegments()) {
            throw new EdiDataException("The document has more segments than the limit of %d (maxSegments)"
                    .formatted(settings.maxSegments()));
        }
        String tag = text(segment, "tag", path, true);
        if (!TAG.matcher(tag).matches()) {
            throw new EdiDataException("%s.tag must be two or three upper-case letters or digits".formatted(path));
        }
        List<Object> elements = list(segment, "elements", path, true);
        boolean isa = "ISA".equals(tag);
        writer.writeStartSegment(tag);
        for (int e = 0; e < elements.size(); e++) {
            Object element = elements.get(e);
            String elementPath = "%s.elements[%d]".formatted(path, e);
            if (element instanceof List<?> components) {
                writer.writeStartElement();
                for (int c = 0; c < components.size(); c++) {
                    String value = value(components.get(c), "%s[%d]".formatted(elementPath, c));
                    if (value.isEmpty()) {
                        writer.writeEmptyComponent();
                    } else {
                        writer.writeComponent(value);
                    }
                }
                writer.endElement();
            } else {
                String value = value(element, elementPath);
                if (value.isEmpty() && isa) {
                    // the fixed-width ISA segment has no empty elements: blank is written (padded to the width)
                    value = " ";
                }
                if (value.isEmpty()) {
                    writer.writeEmptyElement();
                } else {
                    writer.writeElement(value);
                }
            }
        }
        writer.writeEndSegment();
    }

    private static String value(Object value, String path) {
        if (value == null) {
            return "";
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

    private static void requireReference(String reference, String path) {
        if (reference == null || reference.isBlank()) {
            throw new EdiDataException("%s has no control number".formatted(path));
        }
    }

    private static void checkTag(Map<String, Object> segment, String expected, String path) {
        Object tag = segment.get("tag");
        if (!expected.equals(tag)) {
            throw new EdiDataException("%s.tag must be %s".formatted(path, expected));
        }
    }

    private static String text(Map<String, Object> map, String key, String path, boolean required) {
        Object value = map.get(key);
        if (value == null) {
            if (required) {
                throw new EdiDataException("%s.%s is required".formatted(path, key));
            }
            return null;
        }
        if (!(value instanceof CharSequence text) || text.toString().isBlank()) {
            throw new EdiDataException("%s.%s must be a non-blank string".formatted(path, key));
        }
        return text.toString();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Map<String, Object> map, String key, String path, boolean required) {
        Object value = map.get(key);
        if (value == null) {
            if (required) {
                throw new EdiDataException("%s.%s is required".formatted(path, key));
            }
            return null;
        }
        return cast(value, path + "." + key);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Object value, String path) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new EdiDataException("%s must be a map".formatted(path));
        }
        return (Map<String, Object>) map;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Map<String, Object> map, String key, String path, boolean required) {
        Object value = map.get(key);
        if (value == null) {
            if (required) {
                throw new EdiDataException("%s.%s is required".formatted(path, key));
            }
            return new ArrayList<>();
        }
        if (!(value instanceof List<?> list)) {
            throw new EdiDataException("%s.%s must be a list".formatted(path, key));
        }
        return (List<Object>) list;
    }
}
