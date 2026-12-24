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
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Writing: the envelope is computed, values are escaped and padded, and what is written is read back and checked. */
class WriteTest {

    private static final EdiService SERVICE = EdiService.withDefaults();

    private static Map<String, Object> segment(String tag, Object... elements) {
        Map<String, Object> segment = new LinkedHashMap<>();
        segment.put("tag", tag);
        segment.put("elements", new ArrayList<>(List.of(elements)));
        return segment;
    }

    private static Map<String, Object> read(String document) {
        return SERVICE.parse(bytes(document), StandardCharsets.UTF_8, null, true, true)
                .interchanges()
                .get(0);
    }

    private static String write(Map<String, Object> interchange) {
        return new String(
                SERVICE.write(List.of(interchange), StandardCharsets.UTF_8, null)
                        .document(),
                StandardCharsets.UTF_8);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> transaction(Map<String, Object> interchange) {
        Map<String, Object> group = ((List<Map<String, Object>>) interchange.get("groups")).get(0);
        return ((List<Map<String, Object>>) group.get("transactions")).get(0);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> segments(Map<String, Object> interchange) {
        return (List<Object>) transaction(interchange).get("segments");
    }

    /** A parsed document without trailers' worth: the model as a caller would build it. */
    private static Map<String, Object> model(String document) {
        return read(document);
    }

    // ---- round 1: happy path

    @Test
    void aParsedEdifactInterchangeIsWrittenBackIdentically() {
        assertThat(write(model(ORDERS))).isEqualTo(ORDERS);
    }

    @Test
    void aParsedX12InterchangeIsWrittenBackIdentically() {
        assertThat(write(model(PURCHASE_ORDER))).isEqualTo(PURCHASE_ORDER);
    }

    @Test
    void theTrailersAreComputedFromTheContent() {
        Map<String, Object> interchange = model(ORDERS);
        segments(interchange).remove(1); // the DTM
        // the stale trailers in the model are ignored: counts and references are written from the headers
        assertThat(write(interchange)).contains("UNT+11+1'UNZ+1+IC-1001'").doesNotContain("DTM");
    }

    @Test
    void severalTransactionsAndGroupsAreCounted() {
        Map<String, Object> interchange = model(PURCHASE_ORDER);
        @SuppressWarnings("unchecked")
        List<Object> groups = (List<Object>) interchange.get("groups");
        @SuppressWarnings("unchecked")
        Map<String, Object> second = new LinkedHashMap<>((Map<String, Object>) groups.get(0));
        @SuppressWarnings("unchecked")
        Map<String, Object> firstTransaction = ((List<Map<String, Object>>) second.get("transactions")).get(0);
        Map<String, Object> other = new LinkedHashMap<>(firstTransaction);
        other.put("header", segment("ST", "850", "0002"));
        List<Object> transactions = new ArrayList<>((List<?>) second.get("transactions"));
        transactions.add(other);
        second.put("transactions", transactions);
        Map<String, Object> groupHeader =
                segment("GS", "PO", "4012345000009", "4098765000008", "20261224", "0830", "906", "X", "004010");
        second.put("header", groupHeader);
        groups.add(second);

        String document = write(interchange);

        assertThat(document)
                .contains("SE*5*0001~")
                .contains("SE*5*0002~")
                .contains("GE*1*905~")
                .contains("GE*2*906~")
                .endsWith("IEA*2*000000905~");
    }

    @Test
    void aTransactionHeaderIsBuiltFromTypeAndControlNumber() {
        Map<String, Object> interchange = model(ORDERS);
        Map<String, Object> transaction = transaction(interchange);
        transaction.remove("header");
        transaction.put("type", "ORDRSP");
        transaction.put("version", "D96A");
        transaction.put("controlNumber", "7");

        assertThat(write(interchange)).contains("UNH+7+ORDRSP:D:96A:UN'").contains("UNT+12+7'");
    }

    @Test
    void aX12TransactionHeaderIsBuiltFromTypeAndControlNumber() {
        Map<String, Object> interchange = model(PURCHASE_ORDER);
        Map<String, Object> transaction = transaction(interchange);
        transaction.remove("header");
        transaction.put("type", "855");
        transaction.put("controlNumber", "0009");

        assertThat(write(interchange)).contains("ST*855*0009~").contains("SE*5*0009~");
    }

    @Test
    void shortIsaValuesArePaddedAndANumericControlNumberIsZeroFilled() {
        Map<String, Object> interchange = model(PURCHASE_ORDER);
        @SuppressWarnings("unchecked")
        List<Object> isa = (List<Object>) ((Map<String, Object>) interchange.get("header")).get("elements");
        isa.set(1, "");
        isa.set(5, "SENDER");
        isa.set(12, "905");
        String document = write(interchange);
        assertThat(document)
                .startsWith(
                        "ISA*00*          *00*          *14*SENDER         *14*4098765000008  *261224*0830*U*00401*000000905*0*T*>~")
                .endsWith("IEA*1*000000905~");
        // the control number was given as written in the trailer-less header; reading it back is consistent
        assertThat(read(document)).containsEntry("controlNumber", "000000905");
    }

    @Test
    void numbersAreWrittenAsPlainDecimals() {
        Map<String, Object> interchange = model(ORDERS);
        segments(interchange).add(1, segment("QTY", List.of("21", new BigDecimal("1E+1"), 3)));
        assertThat(write(interchange)).contains("QTY+21:10:3'");
    }

    @Test
    void releaseCharactersAreWrittenWhereAValueHoldsADelimiter() {
        Map<String, Object> interchange = model(ORDERS);
        segments(interchange).add(1, segment("FTX", "AAI", "", "", List.of("a+b", "c:d", "e?f", "g'h")));
        assertThat(write(interchange)).contains("FTX+AAI+++a?+b:c?:d:e??f:g?'h'");
    }

    @Test
    void customDelimitersAreUsed() {
        Map<String, Object> interchange = model(PURCHASE_ORDER);
        Map<String, Object> delimiters = new LinkedHashMap<>();
        delimiters.put("segment", "\n");
        delimiters.put("dataElement", "|");
        delimiters.put("componentElement", ":");
        interchange.put("delimiters", delimiters);
        @SuppressWarnings("unchecked")
        List<Object> isa = (List<Object>) ((Map<String, Object>) interchange.get("header")).get("elements");
        isa.set(15, ":");

        String document = write(interchange);

        assertThat(document).startsWith("ISA|00|").contains("\nREF|ZZ|A:B\n");
        assertThat(read(document)).containsEntry("controlNumber", "000000905");
    }

    @Test
    void theResultIsCountedAndKnowsItsSize() {
        EdiService.Written written = SERVICE.write(List.of(model(ORDERS)), StandardCharsets.UTF_8, null);
        assertThat(written.interchangeCount()).isEqualTo(1);
        assertThat(written.groupCount()).isEqualTo(1);
        assertThat(written.transactionCount()).isEqualTo(1);
        assertThat(written.segmentCount()).isEqualTo(15);
        assertThat(written.document()).hasSize(ORDERS.length());
    }

    @Test
    void severalInterchangesAreWrittenOneAfterTheOther() {
        Map<String, Object> second = model(ORDERS);
        @SuppressWarnings("unchecked")
        List<Object> header = (List<Object>) ((Map<String, Object>) second.get("header")).get("elements");
        header.set(4, "IC-1002");
        String document = new String(
                SERVICE.write(List.of(model(ORDERS), second), StandardCharsets.UTF_8, null)
                        .document(),
                StandardCharsets.UTF_8);
        assertThat(document).contains("UNZ+1+IC-1001'").contains("UNZ+1+IC-1002'");
        assertThat(SERVICE.parse(bytes(document), StandardCharsets.UTF_8, null, true, true)
                        .interchanges())
                .hasSize(2);
    }

    @Test
    void theWrittenDocumentCanBeCheckedAgainstASchema() {
        EdiService.Written written =
                SERVICE.write(List.of(model(ORDERS)), StandardCharsets.UTF_8, Samples.ordersSchema());
        assertThat(written.document()).isNotEmpty();
    }

    // ---- round 2: bad input

    @Test
    void aDocumentThatBreaksTheSchemaIsNotWritten() {
        Map<String, Object> interchange = model(ORDERS);
        segments(interchange).remove(0); // BGM is mandatory
        assertThatThrownBy(() -> SERVICE.write(List.of(interchange), StandardCharsets.UTF_8, Samples.ordersSchema()))
                .isInstanceOf(EdiDataException.class)
                .hasMessageContaining("validation error")
                .hasMessageContaining("MANDATORY_SEGMENT_MISSING");
    }

    @Test
    void anIncompleteModelNamesThePathOfWhatIsMissing() {
        Map<String, Object> noHeader = model(ORDERS);
        noHeader.remove("header");
        assertThatThrownBy(() -> write(noHeader))
                .isInstanceOf(EdiDataException.class)
                .hasMessage("interchanges[0].header is required");
    }

    @Test
    void emptyListsAndUnknownStandardsAreRefused() {
        assertThatThrownBy(() -> SERVICE.write(List.of(), StandardCharsets.UTF_8, null))
                .isInstanceOf(EdiDataException.class)
                .hasMessage("There is no interchange to write");
        Map<String, Object> unknown = model(ORDERS);
        unknown.put("standard", "TRADACOMS");
        assertThatThrownBy(() -> write(unknown))
                .isInstanceOf(EdiDataException.class)
                .hasMessageContaining("standard must be X12 or EDIFACT");
        Map<String, Object> noGroups = model(ORDERS);
        noGroups.put("groups", List.of());
        assertThatThrownBy(() -> write(noGroups))
                .isInstanceOf(EdiDataException.class)
                .hasMessageContaining("groups must not be empty");
    }

    @Test
    void anEnvelopeSegmentInTheBodyIsRefused() {
        Map<String, Object> interchange = model(ORDERS);
        segments(interchange).add(segment("UNT", "1", "1"));
        assertThatThrownBy(() -> write(interchange))
                .isInstanceOf(EdiDataException.class)
                .hasMessageContaining("is an envelope segment");
    }

    @Test
    void badTagsAndValuesAreRefused() {
        Map<String, Object> badTag = model(ORDERS);
        segments(badTag).add(segment("bgm", "x"));
        assertThatThrownBy(() -> write(badTag))
                .isInstanceOf(EdiDataException.class)
                .hasMessageContaining("two or three upper-case");

        Map<String, Object> badValue = model(ORDERS);
        segments(badValue).add(segment("FTX", new Object()));
        assertThatThrownBy(() -> write(badValue))
                .isInstanceOf(EdiDataException.class)
                .hasMessageContaining("must be a string, a number or a list");

        Map<String, Object> badDelimiter = model(ORDERS);
        badDelimiter.put("delimiters", Map.of("segment", "ab"));
        assertThatThrownBy(() -> write(badDelimiter))
                .isInstanceOf(EdiDataException.class)
                .hasMessageContaining("delimiters.segment must be a single character");
    }

    @Test
    void aValueWithAnX12DelimiterIsRefusedBecauseX12HasNoEscape() {
        Map<String, Object> interchange = model(PURCHASE_ORDER);
        segments(interchange).add(1, segment("MSG", "a*b"));
        assertThatThrownBy(() -> write(interchange))
                .isInstanceOf(EdiDataException.class)
                .hasMessage("The interchange cannot be written: a value contains a delimiter that cannot be escaped");
    }

    @Test
    void onlyStaediRefusalOfASeparatorIsADataFailureOfTheWriter() {
        // an IllegalArgumentException of the connector or the runtime (not raised in io.xlate.edi) is not the partner's
        // data
        // and is not routable as a BPMN error
        assertThat(InterchangeWriter.isUnescapableDelimiter(
                        new IllegalArgumentException("Value contains separator: *")))
                .isFalse();
        assertThat(InterchangeWriter.isUnescapableDelimiter(new IllegalArgumentException()))
                .isFalse();
    }

    @Test
    void aMissingControlNumberIsRefused() {
        Map<String, Object> interchange = model(ORDERS);
        transaction(interchange).remove("header");
        transaction(interchange).remove("controlNumber");
        transaction(interchange).put("type", "ORDRSP");
        assertThatThrownBy(() -> write(interchange))
                .isInstanceOf(EdiDataException.class)
                .hasMessageContaining("controlNumber is required");
    }

    @ParameterizedTest
    @MethodSource("invalidAgencies")
    void anAgencyThatIsNotANonBlankStringIsRefusedWithItsLocation(Object agency) {
        Map<String, Object> interchange = model(ORDERS);
        transaction(interchange).remove("header");
        transaction(interchange).put("controlNumber", "7");
        transaction(interchange).put("type", "ORDRSP");
        transaction(interchange).put("agency", agency);
        assertThatThrownBy(() -> write(interchange))
                .isInstanceOf(EdiDataException.class)
                .hasMessageContaining("transactions[0].agency must be a non-blank string")
                .message()
                .doesNotContain("secret-agency");
    }

    static Stream<Object> invalidAgencies() {
        return Stream.of(List.of("secret-agency"), "  ", Map.of("a", "secret-agency"), 42);
    }

    // ---- round 3: limits

    @Test
    void theSegmentLimitAppliesToWriting() {
        EdiService small = new EdiService(new Settings(1024 * 1024, 10, 10));
        assertThatThrownBy(() -> small.write(List.of(model(ORDERS)), StandardCharsets.UTF_8, null))
                .isInstanceOf(EdiDataException.class)
                .hasMessage("The document has more segments than the limit of 10 (maxSegments)");
    }

    @Test
    void theByteLimitAppliesToWriting() {
        EdiService small = new EdiService(new Settings(100, 1000, 10));
        assertThatThrownBy(() -> small.write(List.of(model(ORDERS)), StandardCharsets.UTF_8, null))
                .isInstanceOf(EdiDataException.class)
                .hasMessage("The document is larger than the limit of 100 bytes (maxDocumentBytes)");
    }

    @Test
    void latin1IsWrittenInTheRequestedCharset() {
        Map<String, Object> interchange = model(ORDERS);
        segments(interchange).add(1, segment("FTX", "AAI", "", "", "M\u00fcller"));
        byte[] latin1 = SERVICE.write(List.of(interchange), StandardCharsets.ISO_8859_1, null)
                .document();
        assertThat(new String(latin1, StandardCharsets.ISO_8859_1)).contains("M\u00fcller");
    }

    @Test
    void aValueWithTheX12SegmentTerminatorOrComponentSeparatorIsRefused() {
        for (String value : List.of("a~b", "a>b")) {
            Map<String, Object> interchange = model(PURCHASE_ORDER);
            segments(interchange).add(1, segment("MSG", value));
            assertThatThrownBy(() -> write(interchange)).as(value).isInstanceOf(EdiDataException.class);
        }
    }

    @Test
    void customDelimitersMustBeDistinctAndNeitherLettersDigitsNorSpaces() {
        Map<String, Map<String, Object>> invalid = new LinkedHashMap<>();
        invalid.put("delimiters.segment and dataElement must be different", Map.of("segment", "+", "dataElement", "+"));
        invalid.put("delimiters.dataElement must not be a letter, a digit or a space", Map.of("dataElement", "A"));
        invalid.put("delimiters.segment must not be a letter, a digit or a space", Map.of("segment", "7"));
        invalid.put(
                "delimiters.componentElement must not be a letter, a digit or a space",
                Map.of("componentElement", " "));
        for (Map.Entry<String, Map<String, Object>> entry : invalid.entrySet()) {
            Map<String, Object> interchange = model(ORDERS);
            interchange.put("delimiters", new LinkedHashMap<>(entry.getValue()));
            assertThatThrownBy(() -> write(interchange))
                    .as(entry.getKey())
                    .isInstanceOf(EdiDataException.class)
                    .hasMessageContaining(entry.getKey());
        }
    }

    @Test
    void validCustomDelimitersAreWrittenAndReadBack() {
        Map<String, Object> interchange = model(ORDERS);
        interchange.put(
                "delimiters", new LinkedHashMap<>(Map.of("segment", "!", "dataElement", "|", "componentElement", "^")));
        assertThat(write(interchange)).contains("UNH|1|ORDERS^D^96A^UN!");
    }

    // ---- round 3: header validation before use (ERR-1, ERR-2)

    @SuppressWarnings("unchecked")
    private static Map<String, Object> headerOf(Map<String, Object> interchange, String site) {
        Map<String, Object> group = ((List<Map<String, Object>>) interchange.get("groups")).get(0);
        return switch (site) {
            case "interchange" -> (Map<String, Object>) interchange.get("header");
            case "group" -> (Map<String, Object>) group.get("header");
            default -> (Map<String, Object>) transaction(interchange).get("header");
        };
    }

    /** Where each header site keeps its control reference: [element index, element is a composite]. */
    private static int referenceIndex(String standard, String site) {
        boolean x12 = "X12".equals(standard);
        return switch (site) {
            case "interchange" -> x12 ? 12 : 4;
            case "group" -> x12 ? 5 : 4;
            default -> x12 ? 1 : 0;
        };
    }

    @Test
    void everyHeaderSiteRefusesMissingElementsAndNumericReferencesNamingThePath() {
        record Case(String standard, String document, String site, String path) {}
        List<Case> sites = new ArrayList<>();
        for (String site : List.of("interchange", "group", "transaction")) {
            String path = switch (site) {
                case "interchange" -> "interchanges[0].header";
                case "group" -> "interchanges[0].groups[0].header";
                default -> "interchanges[0].groups[0].transactions[0].header";
            };
            sites.add(new Case("X12", PURCHASE_ORDER, site, path));
        }
        sites.add(new Case("EDIFACT", ORDERS, "interchange", "interchanges[0].header"));
        sites.add(new Case("EDIFACT", ORDERS, "transaction", "interchanges[0].groups[0].transactions[0].header"));
        for (Case c : sites) {
            // missing elements
            Map<String, Object> missing = model(c.document());
            headerOf(missing, c.site()).remove("elements");
            assertThatThrownBy(() -> write(missing))
                    .as("%s %s without elements", c.standard(), c.site())
                    .isInstanceOf(EdiDataException.class)
                    .hasMessageContaining(c.path() + ".elements is required");
            // elements of the wrong type
            Map<String, Object> wrongType = model(c.document());
            headerOf(wrongType, c.site()).put("elements", "ISA");
            assertThatThrownBy(() -> write(wrongType))
                    .as("%s %s elements of the wrong type", c.standard(), c.site())
                    .isInstanceOf(EdiDataException.class)
                    .hasMessageContaining(c.path() + ".elements must be a list");
            // an element that is neither a string, a number nor a list
            Map<String, Object> badElement = model(c.document());
            @SuppressWarnings("unchecked")
            List<Object> elements =
                    (List<Object>) headerOf(badElement, c.site()).get("elements");
            elements.set(referenceIndex(c.standard(), c.site()), new Object());
            assertThatThrownBy(() -> write(badElement))
                    .as("%s %s element of the wrong type", c.standard(), c.site())
                    .isInstanceOf(EdiDataException.class)
                    .hasMessageContaining(c.path() + ".elements[%d]".formatted(referenceIndex(c.standard(), c.site())));
        }
        // a numeric reference is converted as a plain decimal, not a ClassCastException; the reference is the trailer's
        Map<String, Object> numeric = model(ORDERS);
        @SuppressWarnings("unchecked")
        List<Object> unh = (List<Object>) headerOf(numeric, "transaction").get("elements");
        unh.set(0, 1);
        @SuppressWarnings("unchecked")
        List<Object> unb = (List<Object>) headerOf(numeric, "interchange").get("elements");
        unb.set(4, 1001L);
        assertThat(write(numeric))
                .contains("UNH+1+ORDERS")
                .contains("UNB+UNOC:3")
                .contains("+1001'");
    }

    @Test
    void aNumericX12InterchangeReferenceIsWrittenAsAPlainDecimalPaddedToNineDigits() {
        Map<String, Object> interchange = model(PURCHASE_ORDER);
        @SuppressWarnings("unchecked")
        List<Object> isa = (List<Object>) headerOf(interchange, "interchange").get("elements");
        isa.set(12, 905);
        assertThat(write(interchange))
                .isEqualTo(PURCHASE_ORDER)
                .contains("*000000905*")
                .contains("IEA*1*000000905~");
    }

    @Test
    void aMissingSyntaxVersionElementsListNamesThePath() {
        Map<String, Object> interchange = model(PURCHASE_ORDER);
        headerOf(interchange, "interchange").put("elements", new ArrayList<>());
        assertThatThrownBy(() -> write(interchange))
                .isInstanceOf(EdiDataException.class)
                .hasMessage("interchanges[0].header does not carry the syntax version");
    }
}
