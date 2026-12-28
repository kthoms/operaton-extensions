/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.message;

import io.xlate.edi.schema.Schema;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Parses, validates, writes and acknowledges EDIFACT and X12 interchanges. Holds the {@link Settings} only, so it is
 * immutable and thread-safe; one instance serves every thread of an engine. The documents are decoded strictly: a byte
 * that is not valid in the charset is a data error, never replaced.
 */
public final class EdiService {

    private final Settings settings;
    private final Clock clock;
    private final InterchangeReader reader;
    private final InterchangeWriter writer;

    public EdiService(Settings settings) {
        this(settings, Clock.systemUTC());
    }

    /** With the clock that dates acknowledgements when the caller gives no creation time. */
    public EdiService(Settings settings, Clock clock) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.reader = new InterchangeReader(settings);
        this.writer = new InterchangeWriter(settings);
    }

    public static EdiService withDefaults() {
        return new EdiService(Settings.defaults());
    }

    public Settings settings() {
        return settings;
    }

    /**
     * What validation found.
     *
     * @param valid whether nothing was found
     * @param errorCount the number of problems; {@code errors} lists at most {@code maxErrors} of them
     * @param errors the problems in document order
     */
    public record Report(boolean valid, int errorCount, List<Violation> errors) {
        public boolean truncated() {
            return errorCount > errors.size();
        }
    }

    /** A parsed document: the interchanges in the map model and what validation found. */
    public record Parsed(List<Map<String, Object>> interchanges, Report report, int segmentCount) {}

    /** A written document. */
    public record Written(
            byte[] document, int interchangeCount, int groupCount, int transactionCount, int segmentCount) {}

    /** An acknowledgement: the document, its model and what it says. */
    public record Acknowledged(byte[] document, Map<String, Object> summary, boolean accepted, String type) {}

    /**
     * Reads a document into the map model.
     *
     * @param schemaXml a StAEDI schema every transaction is validated against; {@code null} for none
     * @param controlCodes whether the code values of the envelope segments are checked
     * @param strict whether a problem fails the call; otherwise it is in the report
     * @throws EdiDataException for a document that is not decodable, over a limit, or (strict) not valid
     */
    public Parsed parse(byte[] document, Charset charset, byte[] schemaXml, boolean controlCodes, boolean strict) {
        InterchangeReader.Result result = read(document, charset, schemaXml, controlCodes);
        Report report = report(result);
        if (strict && !report.valid()) {
            throw invalid(report);
        }
        return new Parsed(result.interchanges(), report, result.segmentCount());
    }

    /** Validates a document; never fails for what it finds, the report says it. */
    public Report validate(byte[] document, Charset charset, byte[] schemaXml, boolean controlCodes) {
        return report(read(document, charset, schemaXml, controlCodes));
    }

    /**
     * Writes interchanges from the map model and validates the result: syntax and envelope, and the schema when given.
     *
     * @throws EdiDataException when the model is incomplete or the written document is not valid
     */
    public Written write(List<Map<String, Object>> interchanges, Charset charset, byte[] schemaXml) {
        byte[] document = writer.write(interchanges, charset);
        InterchangeReader.Result result = read(document, charset, schemaXml, true);
        Report report = report(result);
        if (!report.valid()) {
            throw invalid(report);
        }
        int groups = 0;
        int transactions = 0;
        for (Map<String, Object> interchange : result.interchanges()) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> list = (List<Map<String, Object>>) interchange.get("groups");
            groups += list.size();
            for (Map<String, Object> group : list) {
                transactions += ((List<?>) group.get("transactions")).size();
            }
        }
        return new Written(document, result.interchanges().size(), groups, transactions, result.segmentCount());
    }

    /**
     * Acknowledges a received interchange: a 997 for X12, a CONTRL for EDIFACT. The document must hold exactly one
     * interchange and be well-formed enough to address the reply; problems found in it make the affected transactions
     * rejected in the acknowledgement.
     *
     * @param controlNumber the control number of the acknowledgement interchange
     * @param creation the creation time stamped on the acknowledgement; {@code null} for now (UTC)
     * @throws EdiDataException for a document that cannot be acknowledged
     */
    public Acknowledged acknowledge(
            byte[] document,
            Charset charset,
            byte[] schemaXml,
            boolean controlCodes,
            String controlNumber,
            LocalDateTime creation) {
        // an acknowledgement must not drop problems: list them up to maxSegments, the most an acknowledgement can hold
        // (it has at most that many segments); more is refused below instead of acknowledged wrongly
        InterchangeReader all = new InterchangeReader(new Settings(
                settings.maxDocumentBytes(),
                settings.maxSegments(),
                settings.maxSegments(),
                settings.maxElementsPerSegment()));
        Schema schema = schemaXml == null ? null : SchemaLoader.load(schemaXml);
        InterchangeReader.Result result = all.read(decode(document, charset), schema, controlCodes);
        if (result.violationCount() > result.violations().size()) {
            throw new EdiDataException(
                    "The document has %d problems, more than the limit of %d (maxSegments) an acknowledgement lists"
                            .formatted(result.violationCount(), settings.maxSegments()));
        }
        boolean notWellFormed = result.violations().stream().anyMatch(v -> "NOT_WELL_FORMED".equals(v.code()));
        if (notWellFormed) {
            throw new EdiDataException("The document is not well-formed EDI and cannot be acknowledged: %s"
                    .formatted(result.violations().stream()
                            .filter(v -> "NOT_WELL_FORMED".equals(v.code()))
                            .findFirst()
                            .orElseThrow()
                            .describe()));
        }
        if (result.interchanges().size() != 1) {
            throw new EdiDataException("The document holds %d interchanges; acknowledge one interchange at a time"
                    .formatted(result.interchanges().size()));
        }
        LocalDateTime now = creation == null ? LocalDateTime.now(clock.withZone(ZoneOffset.UTC)) : creation;
        Acknowledger.Acknowledgement ack =
                Acknowledger.acknowledge(result.interchanges().get(0), result.violations(), controlNumber, now);
        byte[] out = writer.write(List.of(ack.interchange()), charset);
        // like write: what is sent must read back as a valid interchange (values of the received one that hold a
        // delimiter of the reply are caught here)
        Report written = report(read(out, charset, null, true));
        if (!written.valid()) {
            throw invalid(written);
        }
        return new Acknowledged(
                out, ack.summary(), ack.accepted(), (String) ack.summary().get("type"));
    }

    /** Counts and identifiers of the interchanges, for the outputs of an operation. */
    public static Map<String, Object> summarize(List<Map<String, Object>> interchanges) {
        int groups = 0;
        int transactions = 0;
        java.util.Set<String> types = new java.util.LinkedHashSet<>();
        for (Map<String, Object> interchange : interchanges) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> list = (List<Map<String, Object>>) interchange.get("groups");
            groups += list.size();
            for (Map<String, Object> group : list) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> list2 = (List<Map<String, Object>>) group.get("transactions");
                transactions += list2.size();
                for (Map<String, Object> transaction : list2) {
                    Object type = transaction.get("type");
                    if (type != null) {
                        types.add(type.toString());
                    }
                }
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("interchangeCount", interchanges.size());
        summary.put("groupCount", groups);
        summary.put("transactionCount", transactions);
        summary.put("transactionTypes", new java.util.ArrayList<>(types));
        return summary;
    }

    // ---- internals

    private InterchangeReader.Result read(byte[] document, Charset charset, byte[] schemaXml, boolean controlCodes) {
        Schema schema = schemaXml == null ? null : SchemaLoader.load(schemaXml);
        return reader.read(decode(document, charset), schema, controlCodes);
    }

    private String decode(byte[] document, Charset charset) {
        if (document.length > settings.maxDocumentBytes()) {
            throw new EdiDataException("The document is larger than the limit of %d bytes (maxDocumentBytes)"
                    .formatted(settings.maxDocumentBytes()));
        }
        try {
            return charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(document))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new EdiDataException("The document is not valid %s text (%s)"
                    .formatted(charset.name(), e.getClass().getSimpleName()));
        }
    }

    private static Report report(InterchangeReader.Result result) {
        return new Report(result.valid(), result.violationCount(), List.copyOf(result.violations()));
    }

    private static EdiDataException invalid(Report report) {
        String first = report.errors().isEmpty()
                ? ""
                : "; first: " + report.errors().get(0).describe();
        return new EdiDataException("The document has %d validation error%s%s"
                .formatted(report.errorCount(), report.errorCount() == 1 ? "" : "s", first));
    }
}
