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
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 997 and CONTRL: accepted, rejected with the place of each problem, addressed back to the sender, valid themselves. */
class AcknowledgeTest {

    private static final EdiService SERVICE = EdiService.withDefaults();
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 24, 9, 15);

    private static EdiService.Acknowledged ack(String document, String controlNumber, byte[] schema) {
        return SERVICE.acknowledge(bytes(document), StandardCharsets.UTF_8, schema, true, controlNumber, AT);
    }

    private static String text(EdiService.Acknowledged ack) {
        return new String(ack.document(), StandardCharsets.UTF_8);
    }

    // ---- round 1: happy path

    @Test
    void aValidX12InterchangeIsAcknowledgedWithA997AddressedBackToTheSender() {
        EdiService.Acknowledged ack = ack(PURCHASE_ORDER, "42", null);

        assertThat(ack.type()).isEqualTo("997");
        assertThat(ack.accepted()).isTrue();
        assertThat(text(ack))
                .isEqualTo(
                        "ISA*00*          *00*          *14*4098765000008  *14*4012345000009  *261224*0915*U*00401*000000042*0*T*>~"
                                + "GS*FA*4098765000008*4012345000009*20261224*0915*1*X*004010~"
                                + "ST*997*0001~"
                                + "AK1*PO*905*004010~"
                                + "AK2*850*0001~"
                                + "AK5*A~"
                                + "AK9*A*1*1*1~"
                                + "SE*6*0001~"
                                + "GE*1*1~"
                                + "IEA*1*000000042~");
        assertThat(ack.summary()).containsEntry("type", "997").containsEntry("accepted", true);
    }

    @Test
    void aValidEdifactInterchangeIsAcknowledgedWithAContrl() {
        EdiService.Acknowledged ack = ack(ORDERS, "ACK-1", null);

        assertThat(ack.type()).isEqualTo("CONTRL");
        assertThat(ack.accepted()).isTrue();
        assertThat(text(ack))
                .isEqualTo("UNA:+.? '"
                        + "UNB+UNOC:3+4098765000008:14+4012345000009:14+261224:0915+ACK-1'"
                        + "UNH+1+CONTRL:D:3:UN'"
                        + "UCI+IC-1001+4012345000009:14+4098765000008:14+7'"
                        + "UCM+1+ORDERS:D:96A:UN+7'"
                        + "UNT+4+1'"
                        + "UNZ+1+ACK-1'");
    }

    @Test
    void theAcknowledgementIsAValidInterchangeThatNamesTheReceivedOne() {
        for (String received : List.of(PURCHASE_ORDER, ORDERS)) {
            EdiService.Acknowledged ack = ack(received, "7", null);
            EdiService.Parsed parsed = SERVICE.parse(ack.document(), StandardCharsets.UTF_8, null, true, true);
            Map<String, Object> original = SERVICE.parse(bytes(received), StandardCharsets.UTF_8, null, true, true)
                    .interchanges()
                    .get(0);
            Map<String, Object> reply = parsed.interchanges().get(0);
            assertThat(reply.get("sender")).isEqualTo(original.get("receiver"));
            assertThat(reply.get("receiver")).isEqualTo(original.get("sender"));
        }
    }

    @Test
    void aMessageThatMatchesTheSchemaIsAccepted() {
        assertThat(ack(ORDERS, "1", Samples.ordersSchema()).accepted()).isTrue();
    }

    // ---- round 2: rejected

    @Test
    void aTransactionWithAWrongCountOrReferenceIsRejectedInThe997() {
        EdiService.Acknowledged ack = ack(PURCHASE_ORDER.replace("SE*5*0001", "SE*9*0002"), "42", null);

        assertThat(ack.accepted()).isFalse();
        assertThat(text(ack)).contains("AK2*850*0001~AK5*R*3*4~AK9*R*1*1*0~");
        assertThat(ack.summary()).containsEntry("accepted", false);
        assertThat(((List<?>) ack.summary().get("transactions")).get(0))
                .isEqualTo(Map.of("type", "850", "controlNumber", "0001", "status", "REJECTED", "errorCount", 2));
    }

    @Test
    void theSchemaProblemsAreReportedAsAk3AndAk4WithoutValues() {
        String bad = ORDERS.replace("BGM+220+PO-1001+9", "BGM+220+" + "P".repeat(36) + "+9");
        EdiService.Acknowledged ack = ack(bad, "5", Samples.ordersSchema());
        assertThat(ack.type()).isEqualTo("CONTRL");
        assertThat(ack.accepted()).isFalse();
        assertThat(text(ack))
                .contains("UCM+1+ORDERS:D:96A:UN+4'UCS+2'UCD+18+2:1'")
                .doesNotContain("PPPP");
    }

    @Test
    void an997ForASchemaProblemHasTheSegmentAndTheElement() {
        String schemaFree = PURCHASE_ORDER;
        // an X12 document checked against the (EDIFACT) schema: the segments are not in the transaction set
        EdiService.Acknowledged ack = ack(schemaFree, "9", Samples.ordersSchema());
        assertThat(ack.accepted()).isFalse();
        assertThat(text(ack)).contains("AK3*").contains("AK5*R*5~");
    }

    @Test
    void aGroupTrailerCountProblemRejectsTheGroup() {
        EdiService.Acknowledged ack = ack(PURCHASE_ORDER.replace("GE*1*905", "GE*2*905"), "42", null);
        assertThat(ack.accepted()).isFalse();
        assertThat(text(ack)).contains("AK9*R*1*1*1*5~");
    }

    @Test
    void anInterchangeLevelProblemIsCountedAndRejectsEdifactAtTheInterchange() {
        EdiService.Acknowledged ack = ack(ORDERS.replace("UNZ+1+IC-1001", "UNZ+1+IC-9999"), "A", null);
        assertThat(ack.accepted()).isFalse();
        assertThat(text(ack)).contains("UCI+IC-1001+4012345000009:14+4098765000008:14+4+18'");
        assertThat(ack.summary()).containsEntry("interchangeErrorCount", 1);
    }

    // ---- round 3: refused

    @Test
    void aDocumentThatIsNotWellFormedCannotBeAcknowledged() {
        assertThatThrownBy(() -> ack("garbage", "1", null))
                .isInstanceOf(EdiDataException.class)
                .hasMessageContaining("cannot be acknowledged");
    }

    @Test
    void oneInterchangeAtATime() {
        assertThatThrownBy(() -> ack(PURCHASE_ORDER + PURCHASE_ORDER.replace("000000905", "000000906"), "1", null))
                .isInstanceOf(EdiDataException.class)
                .hasMessage("The document holds 2 interchanges; acknowledge one interchange at a time");
    }

    @Test
    void theControlNumberMustFitTheStandard() {
        assertThatThrownBy(() -> ack(PURCHASE_ORDER, "ABC", null))
                .isInstanceOf(EdiOperationException.class)
                .hasMessage("Parameter 'controlNumber' must be 1 to 9 digits for an X12 acknowledgement");
        assertThatThrownBy(() -> ack(PURCHASE_ORDER, "1234567890", null)).isInstanceOf(EdiOperationException.class);
        assertThatThrownBy(() -> ack(ORDERS, "a b", null))
                .isInstanceOf(EdiOperationException.class)
                .hasMessage("Parameter 'controlNumber' must be 1 to 14 letters, digits, '.', '_' or '-' for a CONTRL");
    }

    @Test
    void withoutACreationTimeTheClockDatesTheAcknowledgement() {
        EdiService clocked = new EdiService(
                Settings.defaults(),
                java.time.Clock.fixed(java.time.Instant.parse("2027-01-02T03:04:05Z"), java.time.ZoneOffset.UTC));
        EdiService.Acknowledged ack = clocked.acknowledge(bytes(ORDERS), StandardCharsets.UTF_8, null, true, "1", null);
        assertThat(new String(ack.document(), StandardCharsets.UTF_8)).contains("+270102:0304+1'");
    }

    // ---- the code mappings

    @Test
    void everyStaediErrorMapsToAnX12Code() {
        for (io.xlate.edi.stream.EDIStreamValidationError error :
                io.xlate.edi.stream.EDIStreamValidationError.values()) {
            String segment = Acknowledger.segmentErrorCode(error.name());
            String element = Acknowledger.elementErrorCode(error.name());
            assertThat(segment).as(error.name()).matches("[1-8]");
            assertThat(element).as(error.name()).matches("([1-9]|10)");
            assertThat(Acknowledger.contrlErrorCode(error.name()))
                    .as(error.name())
                    .isIn("12", "13", "15", "16", "18");
        }
    }
}
