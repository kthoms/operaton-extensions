/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.message;

import io.xlate.edi.schema.Schema;
import io.xlate.edi.stream.EDIInputFactory;
import io.xlate.edi.stream.EDIStreamConstants.Delimiters;
import io.xlate.edi.stream.EDIStreamEvent;
import io.xlate.edi.stream.EDIStreamException;
import io.xlate.edi.stream.EDIStreamReader;
import io.xlate.edi.stream.EDIStreamValidationError;
import io.xlate.edi.stream.Location;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the interchanges of a document into the map model ({@link Model}) and collects every validation problem on the
 * way: syntax, envelope (control numbers and counts), control code values and, when a schema is given, the schema.
 * Stateless apart from the limits, so thread-safe; each call has its own StAEDI reader.
 */
final class InterchangeReader {

    private static final Logger LOG = LoggerFactory.getLogger(InterchangeReader.class);

    /**
     * The outcome of reading.
     *
     * @param interchanges the interchanges read, in document order (the last one may be partial after a syntax error)
     * @param violations the problems listed, at most {@code maxErrors}
     * @param violationCount the number of problems found
     * @param segmentCount the number of segments read
     */
    record Result(
            List<Map<String, Object>> interchanges, List<Violation> violations, int violationCount, int segmentCount) {
        boolean valid() {
            return violationCount == 0;
        }
    }

    private final Settings settings;

    InterchangeReader(Settings settings) {
        this.settings = settings;
    }

    /**
     * @param text the decoded document
     * @param schema the schema every transaction is validated against; {@code null} for none
     * @param controlCodes whether the code values of the envelope segments are checked
     * @throws EdiDataException for a document over the segment limit or of an unsupported standard
     */
    Result read(String text, Schema schema, boolean controlCodes) {
        EDIInputFactory factory = EDIInputFactory.newFactory();
        factory.setProperty(EDIInputFactory.EDI_VALIDATE_CONTROL_STRUCTURE, true);
        factory.setProperty(EDIInputFactory.EDI_VALIDATE_CONTROL_CODE_VALUES, controlCodes);
        // line breaks between segments are common; other control characters cannot be valid data
        factory.setProperty(EDIInputFactory.EDI_IGNORE_EXTRANEOUS_CHARACTERS, true);
        State state = new State();
        try (EDIStreamReader reader =
                factory.createEDIStreamReader(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)))) {
            while (reader.hasNext()) {
                handle(reader, reader.next(), state, schema);
            }
        } catch (EDIStreamException e) {
            state.fatal(e.getLocation(), e);
        } catch (IOException e) {
            throw EdiOperationException.libraryFailure("The document cannot be read", e);
        } catch (EdiOperationException e) {
            throw e;
        } catch (RuntimeException e) {
            if (!isStaediFailure(e)) {
                // a defect of this connector or of the runtime is not the partner's fault: fail the call, loudly
                throw EdiOperationException.libraryFailure("The document reader failed unexpectedly", e);
            }
            state.fatal(null, e);
        }
        state.closeInterchange();
        if (state.interchanges.isEmpty() && state.violationCount == 0) {
            throw new EdiDataException("The document contains no EDI interchange");
        }
        return new Result(state.interchanges, state.violations, state.violationCount, state.segments);
    }

    /** Whether the exception was raised by the StAEDI parser itself (its parse failures that are unchecked). */
    private static boolean isStaediFailure(RuntimeException e) {
        return e.getClass().getName().startsWith("io.xlate.edi.");
    }

    private void handle(EDIStreamReader reader, EDIStreamEvent event, State state, Schema schema) {
        switch (event) {
            case START_INTERCHANGE -> state.startInterchange(reader);
            case START_TRANSACTION -> {
                if (schema != null) {
                    reader.setTransactionSchema(schema);
                }
            }
            case START_SEGMENT -> state.startSegment(reader.getText(), reader.getLocation(), settings);
            case START_COMPOSITE -> state.composite = new ArrayList<>();
            case END_COMPOSITE -> state.endComposite();
            case ELEMENT_DATA -> state.data(reader.getText(), reader.getLocation());
            case ELEMENT_DATA_BINARY -> state.violation("ELEMENT", "BINARY_ELEMENT", reader.getLocation());
            case END_SEGMENT -> state.endSegment();
            case SEGMENT_ERROR, ELEMENT_DATA_ERROR, ELEMENT_OCCURRENCE_ERROR ->
                state.error(event, reader.getErrorType(), reader.getLocation());
            default -> {
                // group, transaction and loop boundaries are derived from the envelope segments
            }
        }
    }

    /** The mutable state of one read. */
    private final class State {
        final List<Map<String, Object>> interchanges = new ArrayList<>();
        final List<Violation> violations = new ArrayList<>();
        int violationCount;
        int segments;
        int elementsInSegment;

        Map<String, Object> interchange;
        Map<String, Object> group;
        Map<String, Object> transaction;
        int transactionStart;
        String standard;

        Map<String, Object> segment;
        List<Object> elements;
        List<String> composite;
        boolean envelopeOpened;

        void startInterchange(EDIStreamReader reader) {
            closeInterchange();
            standard = reader.getStandard();
            if (!Model.X12.equals(standard) && !Model.EDIFACT.equals(standard)) {
                throw new EdiDataException(
                        "The standard %s is not supported; only X12 and EDIFACT".formatted(standard));
            }
            interchange = new LinkedHashMap<>();
            interchange.put("standard", standard);
            interchange.put("version", bound(String.join(":", reader.getVersion()), 20, "interchange syntax version"));
            Map<String, Object> delimiters = new LinkedHashMap<>();
            Map<String, Character> found = reader.getDelimiters();
            delimiter(delimiters, "segment", found.get(Delimiters.SEGMENT));
            delimiter(delimiters, "dataElement", found.get(Delimiters.DATA_ELEMENT));
            delimiter(delimiters, "componentElement", found.get(Delimiters.COMPONENT_ELEMENT));
            delimiter(delimiters, "repetition", found.get(Delimiters.REPETITION));
            delimiter(delimiters, "decimal", found.get(Delimiters.DECIMAL));
            delimiter(delimiters, "release", found.get(Delimiters.RELEASE));
            interchange.put("delimiters", delimiters);
            interchange.put("groups", new ArrayList<Map<String, Object>>());
            group = null;
            transaction = null;
        }

        private void delimiter(Map<String, Object> delimiters, String name, Character value) {
            if (value != null) {
                delimiters.put(name, value.toString());
            }
        }

        void closeInterchange() {
            if (interchange != null) {
                interchanges.add(interchange);
                interchange = null;
                group = null;
                transaction = null;
            }
        }

        void startSegment(String tag, Location location, Settings limits) {
            if (++segments > limits.maxSegments()) {
                throw new EdiDataException("The document has more segments than the limit of %d (maxSegments)"
                        .formatted(limits.maxSegments()));
            }
            elementsInSegment = 0;
            segment = new LinkedHashMap<>();
            segment.put("tag", tag);
            elements = new ArrayList<>();
            segment.put("elements", elements);
            composite = null;
            if (Model.X12.equals(standard) ? "IEA".equals(tag) : "UNZ".equals(tag)) {
                // an EDIFACT message group without UNG ends with the interchange; a problem here is the interchange's
                group = null;
                transaction = null;
            }
            // levels open at the header segment so that its own problems belong to the level
            if (Model.X12.equals(standard) && "GS".equals(tag) || Model.EDIFACT.equals(standard) && "UNG".equals(tag)) {
                openGroup(tag);
            } else if (Model.X12.equals(standard) && "ST".equals(tag)
                    || Model.EDIFACT.equals(standard) && "UNH".equals(tag)) {
                openTransaction(location);
            }
        }

        @SuppressWarnings("unchecked")
        private void openGroup(String tag) {
            group = new LinkedHashMap<>();
            group.put("transactions", new ArrayList<Map<String, Object>>());
            ((List<Object>) interchange.get("groups")).add(group);
        }

        @SuppressWarnings("unchecked")
        private void openTransaction(Location location) {
            if (group == null) {
                // an EDIFACT message outside a UNG group
                group = new LinkedHashMap<>();
                group.put("transactions", new ArrayList<Map<String, Object>>());
                ((List<Object>) interchange.get("groups")).add(group);
            }
            transaction = new LinkedHashMap<>();
            transaction.put("segments", new ArrayList<Map<String, Object>>());
            transactionStart = location.getSegmentPosition();
            ((List<Object>) group.get("transactions")).add(transaction);
        }

        void data(String text, Location location) {
            if (++elementsInSegment > settings.maxElementsPerSegment()) {
                throw new EdiDataException("A segment has more elements than the limit of %d (maxElementsPerSegment)"
                        .formatted(settings.maxElementsPerSegment()));
            }
            if (location.getElementOccurrence() > 1) {
                violation("ELEMENT", "REPEATED_ELEMENT", location);
                return;
            }
            if (composite != null && location.getComponentPosition() > 0) {
                composite.add(text);
            } else {
                elements.add(text);
            }
        }

        void endComposite() {
            if (composite != null) {
                elements.add(composite.size() == 1 ? composite.get(0) : composite);
                composite = null;
            }
        }

        @SuppressWarnings("unchecked")
        void endSegment() {
            String tag = (String) segment.get("tag");
            Map<String, Object> done = segment;
            segment = null;
            boolean x12 = Model.X12.equals(standard);
            if (x12 ? "ISA".equals(tag) : "UNB".equals(tag)) {
                interchange.put("header", done);
                interchange.put(
                        "controlNumber",
                        bound(
                                Model.element(done, x12 ? 12 : 4),
                                x12 ? 9 : 14,
                                x12
                                        ? "ISA13 (interchange control number)"
                                        : "UNB 0020 (interchange control reference)"));
                interchange.put("sender", party(done, x12 ? 4 : 1, x12));
                interchange.put("receiver", party(done, x12 ? 6 : 2, x12));
            } else if (!x12 && "UNA".equals(tag)) {
                // the service string advice is the delimiters
            } else if (x12 && "TA1".equals(tag) && group == null && transaction == null) {
                // the interchange acknowledgement stands between the header and the groups
                ((List<Object>) interchange.computeIfAbsent("segments", k -> new ArrayList<Map<String, Object>>()))
                        .add(done);
            } else if (x12 ? "IEA".equals(tag) : "UNZ".equals(tag)) {
                interchange.put("trailer", done);
            } else if (x12 ? "GS".equals(tag) : "UNG".equals(tag)) {
                group.put("header", done);
                group.put(
                        "controlNumber",
                        bound(
                                Model.element(done, x12 ? 5 : 4),
                                x12 ? 9 : 14,
                                x12 ? "GS06 (group control number)" : "UNG 0048 (group reference number)"));
                if (x12) {
                    bound(Model.element(done, 1), 15, "GS02 (application sender's code)");
                    bound(Model.element(done, 2), 15, "GS03 (application receiver's code)");
                }
            } else if (x12 ? "GE".equals(tag) : "UNE".equals(tag)) {
                if (group != null) {
                    group.put("trailer", done);
                }
                group = null;
            } else if (x12 ? "ST".equals(tag) : "UNH".equals(tag)) {
                transaction.put("header", done);
                if (x12) {
                    transaction.put("type", bound(Model.element(done, 0), 3, "ST01 (transaction set identifier)"));
                    transaction.put(
                            "controlNumber", bound(Model.element(done, 1), 9, "ST02 (transaction set control number)"));
                    Map<String, Object> groupHeader = group == null ? null : (Map<String, Object>) group.get("header");
                    transaction.put("version", bound(Model.element(groupHeader, 7), 12, "GS08 (version identifier)"));
                } else {
                    transaction.put(
                            "controlNumber", bound(Model.element(done, 0), 14, "UNH 0062 (message reference number)"));
                    transaction.put(
                            "type", bound(Model.component(done, 1, 0), 6, "UNH S009 0065 (message type identifier)"));
                    String version = bound(Model.component(done, 1, 1), 3, "UNH S009 0052 (message version number)");
                    String release = bound(Model.component(done, 1, 2), 3, "UNH S009 0054 (message release number)");
                    transaction.put("version", (version == null ? "" : version) + (release == null ? "" : release));
                }
            } else if (x12 ? "SE".equals(tag) : "UNT".equals(tag)) {
                if (transaction != null) {
                    transaction.put("trailer", done);
                }
                transaction = null;
            } else if (transaction != null) {
                ((List<Object>) transaction.get("segments")).add(done);
            } else {
                violationAt("SEGMENT", "SEGMENT_OUTSIDE_TRANSACTION", tag, 0, 0);
            }
        }

        private Map<String, Object> party(Map<String, Object> header, int index, boolean x12) {
            Map<String, Object> party = new LinkedHashMap<>();
            String role = index == (x12 ? 4 : 1) ? "sender" : "receiver";
            String id = bound(
                    x12 ? Model.element(header, index + 1) : Model.component(header, index, 0),
                    x12 ? 15 : 35,
                    x12
                            ? (index == 4 ? "ISA06 (interchange sender id)" : "ISA08 (interchange receiver id)")
                            : (index == 1
                                    ? "UNB S002 0004 (sender identification)"
                                    : "UNB S003 0010 (recipient identification)"));
            String qualifier = bound(
                    x12 ? Model.element(header, index) : Model.component(header, index, 1),
                    x12 ? 2 : 4,
                    "the %s qualifier of the interchange header".formatted(role));
            party.put("id", id == null ? "" : id.trim());
            party.put("qualifier", qualifier == null ? "" : qualifier.trim());
            return party;
        }

        /**
         * Refuses an identifier longer than the standard's maximum for the element (the lengths of StAEDI's bundled
         * control schemas: X12 {@code common.xml}, EDIFACT {@code v4.xml}), because it ends up in output variables and
         * in the error report. The message names the element, never the value.
         */
        private String bound(String value, int max, String element) {
            if (value != null && value.length() > max) {
                throw new EdiDataException(
                        "The %s is longer than the maximum of %d characters of the standard".formatted(element, max));
            }
            return value;
        }

        void error(EDIStreamEvent event, EDIStreamValidationError error, Location location) {
            String tag = location.getSegmentTag();
            String code = error.name();
            boolean envelope = error == EDIStreamValidationError.CONTROL_REFERENCE_MISMATCH
                    || error == EDIStreamValidationError.CONTROL_COUNT_DOES_NOT_MATCH_ACTUAL_COUNT
                    || event != EDIStreamEvent.SEGMENT_ERROR && tag != null && Model.isEnvelope(standard, tag);
            String category = envelope ? "ENVELOPE" : event == EDIStreamEvent.SEGMENT_ERROR ? "SEGMENT" : "ELEMENT";
            add(category, code, location);
        }

        void violation(String category, String code, Location location) {
            add(category, code, location);
        }

        void violationAt(String category, String code, String tag, int element, int component) {
            add(new Violation(
                    category,
                    code,
                    scope(),
                    tag,
                    0,
                    0,
                    element,
                    component,
                    string(interchange, "controlNumber"),
                    string(group, "controlNumber"),
                    string(transaction, "controlNumber")));
        }

        void fatal(Location location, Exception cause) {
            LOG.debug(
                    "The document is not well-formed EDI ({})", cause.getClass().getName());
            // the exception text can quote the document; only the place is kept
            add("SYNTAX", "NOT_WELL_FORMED", location);
        }

        private void add(String category, String code, Location location) {
            int position = location == null ? 0 : Math.max(location.getSegmentPosition(), 0);
            int element = location == null ? 0 : Math.max(location.getElementPosition(), 0);
            int component = location == null ? 0 : Math.max(location.getComponentPosition(), 0);
            String tag = location == null ? null : location.getSegmentTag();
            int inTransaction = transaction == null || position == 0 ? 0 : position - transactionStart + 1;
            add(new Violation(
                    category,
                    code,
                    scope(),
                    tag,
                    position,
                    inTransaction,
                    element,
                    component,
                    string(interchange, "controlNumber"),
                    string(group, "controlNumber"),
                    string(transaction, "controlNumber")));
        }

        private void add(Violation violation) {
            violationCount++;
            if (violations.size() < settings.maxErrors()) {
                violations.add(violation);
            }
        }

        private String scope() {
            return transaction != null ? "TRANSACTION" : group != null ? "GROUP" : "INTERCHANGE";
        }

        private String string(Map<String, Object> map, String key) {
            return map == null ? null : (String) map.get(key);
        }
    }
}
