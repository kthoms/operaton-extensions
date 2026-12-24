/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.message;

import static io.github.kthoms.operaton.connector.edi.Samples.ORDERS;
import static io.github.kthoms.operaton.connector.edi.Samples.PURCHASE_ORDER;
import static io.github.kthoms.operaton.connector.edi.Samples.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.edi.Samples;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Reading and validating: both standards, the envelope, hostile and broken documents, the limits. */
class ParseAndValidateTest {

    private static final EdiService SERVICE = EdiService.withDefaults();

    private static EdiService.Parsed parse(String document) {
        return SERVICE.parse(bytes(document), StandardCharsets.UTF_8, null, true, true);
    }

    private static EdiService.Report validate(String document) {
        return SERVICE.validate(bytes(document), StandardCharsets.UTF_8, null, true);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> only(EdiService.Parsed parsed) {
        assertThat(parsed.interchanges()).hasSize(1);
        return parsed.interchanges().get(0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> transaction(Map<String, Object> interchange) {
        Map<String, Object> group = ((List<Map<String, Object>>) interchange.get("groups")).get(0);
        return ((List<Map<String, Object>>) group.get("transactions")).get(0);
    }

    // ---- round 1: happy path

    @Test
    void edifactIsReadIntoEnvelopesAndSegments() {
        Map<String, Object> interchange = only(parse(ORDERS));

        assertThat(interchange)
                .containsEntry("standard", "EDIFACT")
                .containsEntry("version", "UNOC:3")
                .containsEntry("controlNumber", "IC-1001")
                .containsEntry("sender", Map.of("id", "4012345000009", "qualifier", "14"))
                .containsEntry("receiver", Map.of("id", "4098765000008", "qualifier", "14"));
        assertThat((Map<String, Object>) interchange.get("delimiters"))
                .containsEntry("segment", "'")
                .containsEntry("dataElement", "+")
                .containsEntry("componentElement", ":")
                .containsEntry("release", "?");
        Map<String, Object> order = transaction(interchange);
        assertThat(order)
                .containsEntry("type", "ORDERS")
                .containsEntry("version", "D96A")
                .containsEntry("controlNumber", "1");
        List<Map<String, Object>> segments = (List<Map<String, Object>>) order.get("segments");
        assertThat(segments).hasSize(10);
        assertThat(segments.get(0))
                .containsEntry("tag", "BGM")
                .containsEntry("elements", List.of("220", "PO-1001", "9"));
        // a composite is a list of components, an empty component stays in its place
        assertThat(segments.get(2).get("elements")).isEqualTo(List.of("BY", List.of("4012345000009", "", "9")));
        assertThat(((Map<String, Object>) order.get("trailer")).get("tag")).isEqualTo("UNT");
    }

    @Test
    void x12IsReadIntoEnvelopesAndSegments() {
        EdiService.Parsed parsed = parse(PURCHASE_ORDER);
        Map<String, Object> interchange = only(parsed);

        assertThat(interchange)
                .containsEntry("standard", "X12")
                .containsEntry("version", "00401")
                .containsEntry("controlNumber", "000000905");
        @SuppressWarnings("unchecked")
        Map<String, Object> group = ((List<Map<String, Object>>) interchange.get("groups")).get(0);
        assertThat(group).containsEntry("controlNumber", "905");
        Map<String, Object> order = transaction(interchange);
        assertThat(order)
                .containsEntry("type", "850")
                .containsEntry("version", "004010")
                .containsEntry("controlNumber", "0001");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> segments = (List<Map<String, Object>>) order.get("segments");
        assertThat(segments).extracting(s -> s.get("tag")).containsExactly("BEG", "REF", "PO1");
        assertThat(segments.get(1).get("elements")).isEqualTo(List.of("ZZ", List.of("A", "B")));
        assertThat(parsed.report().valid()).isTrue();
        assertThat(parsed.segmentCount()).isEqualTo(9);
    }

    @Test
    void lineBreaksBetweenSegmentsAreAccepted() {
        EdiService.Parsed parsed = parse(ORDERS.replace("'", "'\r\n").replace("UNA:+.? '\r\n", "UNA:+.? '"));
        assertThat(parsed.report().valid()).isTrue();
        assertThat(transaction(only(parsed))).containsEntry("type", "ORDERS");
    }

    @Test
    void severalInterchangesInOneDocumentAreReadInOrder() {
        EdiService.Parsed parsed = parse(PURCHASE_ORDER + PURCHASE_ORDER.replace("000000905", "000000906"));
        assertThat(parsed.interchanges())
                .extracting(i -> i.get("controlNumber"))
                .containsExactly("000000905", "000000906");
        assertThat(EdiService.summarize(parsed.interchanges()))
                .containsEntry("interchangeCount", 2)
                .containsEntry("transactionCount", 2)
                .containsEntry("transactionTypes", List.of("850"));
    }

    @Test
    void anEdifactMessageWithoutAGroupHasOneImplicitGroupWithoutAHeader() {
        @SuppressWarnings("unchecked")
        Map<String, Object> group =
                ((List<Map<String, Object>>) only(parse(ORDERS)).get("groups")).get(0);
        assertThat(group).doesNotContainKey("header");
    }

    @Test
    void releaseCharactersEscapeDelimitersInValues() {
        String document =
                ORDERS.replace("BGM+220+PO-1001+9'", "BGM+220+PO?+1??x?'q+9'").replace("UNT+12", "UNT+12");
        Map<String, Object> bgm = firstBody(parse(document));
        assertThat(bgm.get("elements")).isEqualTo(List.of("220", "PO+1?x'q", "9"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstBody(EdiService.Parsed parsed) {
        return ((List<Map<String, Object>>) transaction(only(parsed)).get("segments")).get(0);
    }

    @Test
    void anEmptyElementIsAnEmptyString() {
        Map<String, Object> bgm = firstBody(parse(PURCHASE_ORDER));
        assertThat(bgm.get("elements")).isEqualTo(List.of("00", "SA", "PO-1001", "", "20261224"));
    }

    // ---- round 2: bad input

    @Test
    void aWrongControlNumberInTheTrailersIsAnEnvelopeError() {
        EdiService.Report report = validate(
                PURCHASE_ORDER.replace("SE*5*0001", "SE*5*0002").replace("IEA*1*000000905", "IEA*1*000000906"));

        assertThat(report.valid()).isFalse();
        assertThat(report.errors()).extracting(Violation::code).contains("CONTROL_REFERENCE_MISMATCH");
        assertThat(report.errors()).extracting(Violation::category).containsOnly("ENVELOPE");
        Violation transaction = report.errors().stream()
                .filter(v -> "SE".equals(v.segmentTag()))
                .findFirst()
                .orElseThrow();
        assertThat(transaction.scope()).isEqualTo("TRANSACTION");
        assertThat(transaction.elementPosition()).isEqualTo(2);
        assertThat(transaction.transactionControlNumber()).isEqualTo("0001");
        assertThat(transaction.transactionSegmentPosition()).isEqualTo(5);
    }

    @Test
    void aWrongSegmentCountIsAnEnvelopeError() {
        EdiService.Report report = validate(ORDERS.replace("UNT+12+1", "UNT+9+1"));
        assertThat(report.errors())
                .extracting(Violation::code)
                .containsExactly("CONTROL_COUNT_DOES_NOT_MATCH_ACTUAL_COUNT");
        assertThat(report.errors().get(0).segmentTag()).isEqualTo("UNT");
    }

    @Test
    void aWrongInterchangeAndGroupCountIsFoundAtItsLevel() {
        EdiService.Report report =
                validate(PURCHASE_ORDER.replace("GE*1*905", "GE*2*905").replace("IEA*1*", "IEA*3*"));
        assertThat(report.errors()).extracting(Violation::segmentTag).contains("GE", "IEA");
        assertThat(report.errors().stream()
                        .filter(v -> "IEA".equals(v.segmentTag()))
                        .findFirst()
                        .orElseThrow()
                        .scope())
                .isEqualTo("INTERCHANGE");
    }

    @Test
    void parseFailsForAnInvalidDocumentAndNamesThePlaceNotTheValue() {
        String document = PURCHASE_ORDER.replace("SE*5*0001", "SE*5*0777");
        assertThatThrownBy(() -> parse(document))
                .isInstanceOf(EdiDataException.class)
                .hasMessage(
                        "The document has 1 validation error; first: CONTROL_REFERENCE_MISMATCH in segment SE (position 7), element 2")
                .hasMessageNotContaining("0777");
    }

    @Test
    void notStrictParseReturnsTheModelAndTheReport() {
        EdiService.Parsed parsed =
                SERVICE.parse(bytes(ORDERS.replace("UNT+12+1", "UNT+9+1")), StandardCharsets.UTF_8, null, true, false);
        assertThat(parsed.report().valid()).isFalse();
        assertThat(parsed.interchanges()).hasSize(1);
    }

    @Test
    void aCodeOutsideTheControlSchemaIsReportedUnlessControlCodesAreOff() {
        String document = ORDERS.replace(":14+4098765000008:14", ":ZZ+4098765000008:ZZ");
        EdiService.Report strict = validate(document);
        assertThat(strict.errors()).extracting(Violation::code).contains("INVALID_CODE_VALUE");
        assertThat(strict.errors().get(0).segmentTag()).isEqualTo("UNB");

        EdiService.Report relaxed = SERVICE.validate(bytes(document), StandardCharsets.UTF_8, null, false);
        assertThat(relaxed.valid()).isTrue();
    }

    @Test
    void textThatIsNoEdiIsNotWellFormed() {
        EdiService.Report report = validate("this is not an interchange at all");
        assertThat(report.valid()).isFalse();
        assertThat(report.errors()).extracting(Violation::code).contains("NOT_WELL_FORMED");
        assertThat(report.errors().get(0).category()).isEqualTo("SYNTAX");
        assertThatThrownBy(() -> parse("this is not an interchange at all")).isInstanceOf(EdiDataException.class);
    }

    @Test
    void aTruncatedInterchangeIsReportedNotSilentlyAccepted() {
        EdiService.Report report = validate(ORDERS.substring(0, ORDERS.indexOf("UNS+S")));
        assertThat(report.valid()).isFalse();
    }

    @Test
    void aDocumentWithoutAnInterchangeFails() {
        assertThatThrownBy(() -> parse("")).isInstanceOf(EdiDataException.class);
        assertThatThrownBy(() -> parse("\r\n\r\n")).isInstanceOf(EdiDataException.class);
    }

    @Test
    void aRepeatedElementFailsLoudlyBecauseTheModelCannotHoldIt() {
        EdiService.Report report = validate(PURCHASE_ORDER.replace("REF*ZZ*A>B~", "REF*ZZ*A^B~"));
        // the repetition separator of 004010 is not declared: the value is plain data
        assertThat(report.valid()).isTrue();
        String v5010 = PURCHASE_ORDER
                .replace("*00401*", "*00501*")
                .replace("REF*ZZ*A>B~", "REF*ZZ*A^B~")
                .replace("*004010~", "*005010~");
        // 00501 declares ISA11 as the repetition separator: U is not one; set it to ^
        String repeating = v5010.replace("*U*00501*", "*^*00501*");
        EdiService.Report repeated = validate(repeating);
        assertThat(repeated.errors()).extracting(Violation::code).contains("REPEATED_ELEMENT");
    }

    @Test
    void segmentsOutsideATransactionAreReported() {
        EdiService.Report report = validate(PURCHASE_ORDER.replace("GS*PO", "ZZ*A~GS*PO"));
        assertThat(report.valid()).isFalse();
    }

    @Test
    void tradacomsIsNotSupported() {
        assertThatThrownBy(() -> validate("STX=ANA:1+5000000000000:SUPPLIER+5000000000001:BUYER+261224:0830+1'"))
                .isInstanceOf(EdiDataException.class)
                .hasMessage("The standard TRADACOMS is not supported; only X12 and EDIFACT");
    }

    // ---- round 3: limits and encoding

    @Test
    void aDocumentOverTheByteLimitFailsBeforeItIsRead() {
        EdiService small = new EdiService(new Settings(100, 1000, 10));
        assertThatThrownBy(() -> small.parse(bytes(ORDERS), StandardCharsets.UTF_8, null, true, true))
                .isInstanceOf(EdiDataException.class)
                .hasMessage("The document is larger than the limit of 100 bytes (maxDocumentBytes)");
    }

    @Test
    void aDocumentOverTheSegmentLimitFailsAtTheLimit() {
        EdiService small = new EdiService(new Settings(1024 * 1024, 5, 10));
        assertThatThrownBy(() -> small.parse(bytes(ORDERS), StandardCharsets.UTF_8, null, true, true))
                .isInstanceOf(EdiDataException.class)
                .hasMessage("The document has more segments than the limit of 5 (maxSegments)");
        EdiService exact = new EdiService(new Settings(1024 * 1024, 15, 10));
        assertThat(exact.parse(bytes(ORDERS), StandardCharsets.UTF_8, null, true, true)
                        .segmentCount())
                .isEqualTo(15);
        EdiService one = new EdiService(new Settings(1024 * 1024, 14, 10));
        assertThatThrownBy(() -> one.parse(bytes(ORDERS), StandardCharsets.UTF_8, null, true, true))
                .isInstanceOf(EdiDataException.class);
    }

    @Test
    void theErrorListIsCappedButTheCountIsComplete() {
        String manyErrors = ORDERS.replace("UNT+12+1", "UNT+9+7").replace("UNZ+1+IC-1001", "UNZ+5+IC-9999");
        EdiService capped = new EdiService(new Settings(1024 * 1024, 1000, 2));
        EdiService.Report report = capped.validate(bytes(manyErrors), StandardCharsets.UTF_8, null, true);
        assertThat(report.errors()).hasSize(2);
        assertThat(report.errorCount()).isGreaterThan(2);
        assertThat(report.truncated()).isTrue();
    }

    @Test
    void bytesThatAreNotValidInTheCharsetFailInsteadOfBeingReplaced() {
        byte[] latin1 = ORDERS.replace("PO-1001", "PO-\u00e41").getBytes(StandardCharsets.ISO_8859_1);
        assertThatThrownBy(() -> SERVICE.parse(latin1, StandardCharsets.UTF_8, null, true, true))
                .isInstanceOf(EdiDataException.class)
                .hasMessage("The document is not valid UTF-8 text (MalformedInputException)");
        Map<String, Object> bgm = firstBody(SERVICE.parse(latin1, StandardCharsets.ISO_8859_1, null, true, true));
        assertThat(bgm.get("elements")).isEqualTo(List.of("220", "PO-\u00e41", "9"));
    }

    // ---- schema

    @Test
    void aMatchingDocumentIsValidAgainstTheSchema() {
        assertThat(SERVICE.validate(bytes(ORDERS), StandardCharsets.UTF_8, Samples.ordersSchema(), true)
                        .valid())
                .isTrue();
    }

    @Test
    void theSchemaFindsAMissingMandatorySegment() {
        String noBuyer = ORDERS.replace("NAD+BY+4012345000009::9'", "")
                .replace("NAD+SU+4098765000008::9'", "")
                .replace("UNT+12", "UNT+10");
        EdiService.Report report =
                SERVICE.validate(bytes(noBuyer), StandardCharsets.UTF_8, Samples.ordersSchema(), true);
        assertThat(report.valid()).isFalse();
        assertThat(report.errors()).extracting(Violation::code).contains("MANDATORY_SEGMENT_MISSING");
        assertThat(report.errors().get(0).category()).isEqualTo("SEGMENT");
        assertThat(report.errors().get(0).scope()).isEqualTo("TRANSACTION");
    }

    @Test
    void theSchemaFindsAnElementTooLongAnAMissingOne() {
        String bad = ORDERS.replace("BGM+220+PO-1001+9", "BGM+220+" + "P".repeat(36) + "+9")
                .replace("QTY+21:10", "QTY+21");
        EdiService.Report report = SERVICE.validate(bytes(bad), StandardCharsets.UTF_8, Samples.ordersSchema(), true);
        assertThat(report.errors())
                .extracting(Violation::code)
                .contains("DATA_ELEMENT_TOO_LONG", "REQUIRED_DATA_ELEMENT_MISSING");
        Violation tooLong = report.errors().stream()
                .filter(v -> "DATA_ELEMENT_TOO_LONG".equals(v.code()))
                .findFirst()
                .orElseThrow();
        assertThat(tooLong.segmentTag()).isEqualTo("BGM");
        assertThat(tooLong.elementPosition()).isEqualTo(2);
        assertThat(tooLong.toMap().toString()).doesNotContain("PPPP");
    }

    @Test
    void theSchemaFindsAnUnexpectedSegmentAndACodeOutsideAnEnumeration() {
        String bad = ORDERS.replace("UNS+S'", "UNS+S'DTM+137:20261224:102'")
                .replace("NAD+SU", "NAD+XX")
                .replace("UNT+12", "UNT+13");
        EdiService.Report report = SERVICE.validate(bytes(bad), StandardCharsets.UTF_8, Samples.ordersSchema(), true);
        assertThat(report.errors()).extracting(Violation::code).contains("INVALID_CODE_VALUE");
        assertThat(report.valid()).isFalse();
    }

    @Test
    void withoutASchemaTheBodyIsNotChecked() {
        assertThat(validate(ORDERS.replace("NAD+BY+4012345000009::9'", "").replace("UNT+12", "UNT+11"))
                        .valid())
                .isTrue();
    }

    // ---- hostile schema

    @Test
    void aSchemaWithADoctypeIsRefusedBeforeAnythingIsResolved() {
        String xml = "<?xml version=\"1.0\"?><!DOCTYPE schema [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
                + "<schema xmlns=\"http://xlate.io/EDISchema/v4\"><elementType name=\"E1\" base=\"string\"/></schema>";
        assertThatThrownBy(() -> SERVICE.validate(bytes(ORDERS), StandardCharsets.UTF_8, bytes(xml), true))
                .isInstanceOf(EdiOperationException.class)
                .hasMessageContaining("DOCTYPE");
    }

    @Test
    void aSchemaThatIncludesAnotherDocumentIsRefused() {
        String xml =
                "<schema xmlns=\"http://xlate.io/EDISchema/v4\"><include schemaLocation=\"file:///etc/hosts\"/></schema>";
        assertThatThrownBy(() -> SERVICE.validate(bytes(ORDERS), StandardCharsets.UTF_8, bytes(xml), true))
                .isInstanceOf(EdiOperationException.class)
                .hasMessageContaining("include");
    }

    @Test
    void aSchemaThatIsNotXmlOrNotAStaediSchemaIsRefused() {
        assertThatThrownBy(() -> SERVICE.validate(bytes(ORDERS), StandardCharsets.UTF_8, bytes("not xml"), true))
                .isInstanceOf(EdiOperationException.class);
        assertThatThrownBy(() -> SERVICE.validate(bytes(ORDERS), StandardCharsets.UTF_8, bytes("<other/>"), true))
                .isInstanceOf(EdiOperationException.class)
                .hasMessageContaining("document element");
    }

    private static String stackTrace(Throwable e) {
        java.io.StringWriter out = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(out));
        return out.toString();
    }

    // ---- elements per segment

    @Test
    void aSegmentWithMoreElementsThanTheLimitFailsAtTheLimit() {
        EdiService limited = new EdiService(new Settings(1024 * 1024, 1000, 10, 16));
        String exact = PURCHASE_ORDER.replace("REF*ZZ*A>B~", "REF" + "*1".repeat(16) + "~");
        assertThat(limited.validate(bytes(exact), StandardCharsets.UTF_8, null, true)
                        .valid())
                .isTrue();
        String over = PURCHASE_ORDER.replace("REF*ZZ*A>B~", "REF" + "*1".repeat(17) + "~");
        assertThatThrownBy(() -> limited.validate(bytes(over), StandardCharsets.UTF_8, null, true))
                .isInstanceOf(EdiDataException.class)
                .hasMessage("A segment has more elements than the limit of 16 (maxElementsPerSegment)");
    }

    @Test
    void aSegmentOfNothingButSeparatorsIsStoppedByTheDefaultLimit() {
        String hostile = PURCHASE_ORDER.replace("REF*ZZ*A>B~", "REF" + "*".repeat(5000) + "~");
        assertThatThrownBy(() -> SERVICE.parse(bytes(hostile), StandardCharsets.UTF_8, null, true, false))
                .isInstanceOf(EdiDataException.class)
                .hasMessageContaining("(maxElementsPerSegment)");
    }

    // ---- library exceptions never reach the stack trace with their message

    @Test
    void aBrokenSchemaFailsWithoutItsContentInTheStackTrace() {
        byte[] schema = bytes("<schema xmlns=\"http://xlate.io/EDISchema/v4\">SECRETMARK<unclosed");
        assertThatThrownBy(() -> SERVICE.validate(bytes(ORDERS), StandardCharsets.UTF_8, schema, true))
                .isInstanceOf(EdiOperationException.class)
                .hasMessageStartingWith("The schema is not well-formed XML (")
                .satisfies(e -> {
                    assertThat(e.getCause()).isInstanceOf(EdiOperationException.LibraryFailure.class);
                    assertThat(stackTrace(e)).doesNotContain("SECRETMARK");
                });
    }

    @Test
    void aSchemaThatStaediRejectsFailsWithoutItsContentInTheStackTrace() {
        byte[] schema = bytes("<schema xmlns=\"http://xlate.io/EDISchema/v4\"><SECRETMARK/></schema>");
        assertThatThrownBy(() -> SERVICE.validate(bytes(ORDERS), StandardCharsets.UTF_8, schema, true))
                .isInstanceOf(EdiOperationException.class)
                .satisfies(e -> {
                    assertThat(e.getCause()).isInstanceOf(EdiOperationException.LibraryFailure.class);
                    assertThat(e.getCause().getCause()).isNull();
                });
    }
}
