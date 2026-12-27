/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import static io.github.kthoms.operaton.connector.iso20022.Samples.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Reading camt.053.001.08 statements and camt.054.001.08 notifications. */
class StatementReaderTest {

    private final Iso20022Service service = Iso20022Service.withDefaults();

    @Test
    void aMonthEndStatementBecomesOneEntryPerTransaction() {
        Iso20022Service.Report report = service.readStatement(fixture("camt053-month-end.xml"));

        assertThat(report.messageId()).isEqualTo("STMT-20261231-000417");
        assertThat(report.creationDateTime()).isEqualTo("2027-01-01T01:30+01:00");
        assertThat(report.reportCount()).isEqualTo(1);
        assertThat(report.accountIbans()).containsExactly("DE89370400440532013000");
        assertThat(report.entries())
                .extracting(e -> e.get("endToEndId"))
                .containsExactly(
                        "INV-2026-1001", "INV-2026-1002", "INV-2026-1003", "INV-2026-1004", null, "NOTPROVIDED");
        assertThat(report.entries())
                .extracting(e -> e.get("amount"))
                .containsExactly(
                        new BigDecimal("1250.00"),
                        new BigDecimal("99.90"),
                        new BigDecimal("100.00"),
                        new BigDecimal("200.00"),
                        new BigDecimal("4.50"),
                        new BigDecimal("750.00"));
    }

    @Test
    void anEntryCarriesTheFieldsAReconciliationNeeds() {
        Map<String, Object> first = service.readStatement(fixture("camt053-month-end.xml"))
                .entries()
                .get(0);

        assertThat(first)
                .containsEntry("statementId", "DE89370400440532013000-202612")
                .containsEntry("accountIban", "DE89370400440532013000")
                .containsEntry("accountCurrency", "EUR")
                .containsEntry("entryReference", "0001")
                .containsEntry("currency", "EUR")
                .containsEntry("creditDebit", "DEBIT")
                .containsEntry("reversal", false)
                .containsEntry("status", "BOOK")
                .containsEntry("bookingDate", "2026-12-28")
                .containsEntry("valueDate", "2026-12-28")
                .containsEntry("accountServicerReference", "2026122800000001")
                .containsEntry("endToEndId", "INV-2026-1001")
                .containsEntry("paymentInformationId", "RUN-2026-12")
                .containsEntry("counterpartyName", "Alpina Werkzeuge GmbH")
                .containsEntry("counterpartyIban", "FR1420041010050500013M02606")
                .containsEntry("remittanceInfo", "Invoice 1001 December")
                .doesNotContainKeys("mandateId", "creditorReference", "instructionId");
        assertThat(first.get("amount")).isInstanceOf(BigDecimal.class);
    }

    @Test
    void aBatchEntryIsSplitIntoItsTransactionsWithTheirOwnAmounts() {
        List<Map<String, Object>> entries =
                service.readStatement(fixture("camt053-month-end.xml")).entries();

        // entry 0003 books 300.00 for two transactions: one has an Amt, one only AmtDtls/TxAmt
        assertThat(entries.get(2))
                .containsEntry("entryReference", "0003")
                .containsEntry("endToEndId", "INV-2026-1003")
                .containsEntry("amount", new BigDecimal("100.00"))
                .containsEntry("creditorReference", "RF18539007547034")
                .containsEntry("counterpartyName", "Nordlicht Verpackung KG");
        assertThat(entries.get(3))
                .containsEntry("entryReference", "0003")
                .containsEntry("endToEndId", "INV-2026-1004")
                .containsEntry("amount", new BigDecimal("200.00"))
                .containsEntry("counterpartyIban", "ES9121000418450200051332");
    }

    @Test
    void multipleUnstructuredRemittanceLinesAreJoinedAndAnEntryWithoutDetailsStillAppears() {
        List<Map<String, Object>> entries =
                service.readStatement(fixture("camt053-month-end.xml")).entries();

        assertThat(entries.get(1)).containsEntry("remittanceInfo", "Invoice 1002 customer 4711");
        assertThat(entries.get(4))
                .containsEntry("amount", new BigDecimal("4.50"))
                .containsEntry("additionalInfo", "Account maintenance fee December")
                .containsEntry("bookingDate", "2026-12-31")
                .doesNotContainKey("endToEndId");
    }

    @Test
    void theCounterpartyOfACreditIsTheDebtor() {
        Map<String, Object> credit = service.readStatement(fixture("camt053-month-end.xml"))
                .entries()
                .get(5);

        assertThat(credit)
                .containsEntry("creditDebit", "CREDIT")
                .containsEntry("counterpartyName", "Kunde Meier")
                .containsEntry("counterpartyIban", "IT60X0542811101000000123456");
    }

    @Test
    void aNotificationIsReadTheSameWayAndKeepsReversalsAndMandates() {
        Iso20022Service.Report report = service.readNotification(fixture("camt054-notification.xml"));

        assertThat(report.messageId()).isEqualTo("NTF-20261230-0093");
        assertThat(report.entries()).hasSize(2);
        assertThat(report.entries().get(0))
                .containsEntry("endToEndId", "DD-2026-0042")
                .containsEntry("mandateId", "MANDATE-0042")
                .containsEntry("creditDebit", "CREDIT")
                .containsEntry("amount", new BigDecimal("180.00"))
                .containsEntry("counterpartyName", "Lena Hofmann")
                .containsEntry("statementId", "NTF-20261230-0093-1");
        assertThat(report.entries().get(1))
                .containsEntry("reversal", true)
                .containsEntry("creditDebit", "DEBIT")
                .containsEntry("endToEndId", "DD-2026-0043");
    }

    @Test
    void aStatementInUtf16WithABomIsRead() {
        String xml = new String(fixture("camt053-month-end.xml"), StandardCharsets.UTF_8)
                .replace("encoding=\"UTF-8\"", "encoding=\"UTF-16\"");
        byte[] body = xml.getBytes(StandardCharsets.UTF_16);

        assertThat(service.readStatement(body).entries()).hasSize(6);
    }

    @Test
    void aStatementWithAPrefixedNamespaceAndALeadingBomIsRead() {
        String xml = new String(fixture("camt053-month-end.xml"), StandardCharsets.UTF_8)
                .replace("<Document xmlns=", "<c:Document xmlns:c=")
                .replace("</Document>", "</c:Document>")
                .replaceAll("<(/?)(?!c:|\\?)([A-Za-z])", "<$1c:$2");
        byte[] body = ("\ufeff" + xml).getBytes(StandardCharsets.UTF_8);

        assertThat(service.readStatement(body).entries()).hasSize(6);
    }

    @Test
    void aMessageThatIsNotTheExpectedTypeIsRejected() {
        assertThatThrownBy(() -> service.readStatement(fixture("camt054-notification.xml")))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("The message is not a camt.053.001.08: its Document element has another namespace");
        assertThatThrownBy(() -> service.readNotification(fixture("camt053-month-end.xml")))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("The message is not a camt.054.001.08: its Document element has another namespace");
    }

    @Test
    void unparseableInputFailsLoudly() {
        for (String garbage : List.of("", "not xml", "<Document", "<a><b></a>", "<root/>", "PK\u0003\u0004")) {
            assertThatThrownBy(() -> service.readStatement(garbage.getBytes(StandardCharsets.UTF_8)))
                    .as(garbage)
                    .isInstanceOf(Iso20022DataException.class);
        }
    }

    @Test
    void aMessageWithoutGroupHeaderIdOrAmountIsRejectedWithoutValues() {
        String xml = new String(fixture("camt053-month-end.xml"), StandardCharsets.UTF_8);
        assertThatThrownBy(() -> service.readStatement(
                        xml.replace("<MsgId>STMT-20261231-000417</MsgId>", "").getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("The message has no GrpHdr/MsgId");
        assertThatThrownBy(() -> service.readStatement(
                        xml.replace("<Amt Ccy=\"EUR\">4.50</Amt>", "").getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessageContaining("An entry has no amount");
        assertThatThrownBy(() -> service.readStatement(xml.replace(
                                "<CdtDbtInd>DBIT</CdtDbtInd>\n        <Sts><Cd>BOOK</Cd></Sts>\n        <BookgDt><DtTm>",
                                "<Sts><Cd>BOOK</Cd></Sts>\n        <BookgDt><DtTm>")
                        .getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("An entry has no CdtDbtInd (credit or debit)");
    }

    @Test
    void moreEntriesThanTheLimitAreRejectedAndExactlyTheLimitIsRead() {
        byte[] message = fixture("camt053-month-end.xml");
        assertThat(new Iso20022Service(new Settings(1_000_000, 32, 100_000, 6, 10))
                        .readStatement(message)
                        .entries())
                .hasSize(6);
        assertThatThrownBy(
                        () -> new Iso20022Service(new Settings(1_000_000, 32, 100_000, 5, 10)).readStatement(message))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("The message has more entries than the limit of 5 (maxEntries)");
    }

    @Test
    void aMessageIdOfExactly35CharactersIsReadAndOneOf36IsADataError() {
        String xml = new String(fixture("camt053-month-end.xml"), StandardCharsets.UTF_8);
        String id35 = "M".repeat(35);
        String id36 = "M".repeat(36);

        assertThat(service.readStatement(withMessageId(xml, id35)).messageId()).isEqualTo(id35);
        assertThatThrownBy(() -> service.readStatement(withMessageId(xml, id36)))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("GrpHdr/MsgId is longer than 35 characters (Max35Text)");
    }

    @Test
    void aTooLongMessageIdBecomesABpmnErrorWhenAnErrorCodeIsGiven() {
        String xml = new String(fixture("camt053-month-end.xml"), StandardCharsets.UTF_8);
        byte[] document = withMessageId(xml, "M".repeat(36));

        assertThatThrownBy(() -> io.github.kthoms.operaton.connector.iso20022.operation.Iso20022Action.execute(
                        service,
                        io.github.kthoms.operaton.connector.iso20022.Samples.map(
                                "operation", "PARSE_CAMT053", "document", document, "bpmnErrorCode", "BAD_STATEMENT"),
                        null))
                .isInstanceOf(org.operaton.bpm.engine.delegate.BpmnError.class)
                .extracting(e -> ((org.operaton.bpm.engine.delegate.BpmnError) e).getErrorCode())
                .isEqualTo("BAD_STATEMENT");
    }

    @Test
    void aReversalKeepsItsBookedDirectionAndCounterpartyAsBooked() {
        String xml = new String(fixture("camt054-notification.xml"), StandardCharsets.UTF_8);
        // the reversal entry (DBIT, RvslInd true) gets a debtor and a creditor: the counterparty follows CdtDbtInd only
        xml = xml.replace(
                "<Refs><EndToEndId>DD-2026-0043</EndToEndId></Refs>",
                "<Refs><EndToEndId>DD-2026-0043</EndToEndId></Refs><RltdPties>"
                        + "<Dbtr><Pty><Nm>Booked Debtor</Nm></Pty></Dbtr>"
                        + "<Cdtr><Pty><Nm>Booked Creditor</Nm></Pty></Cdtr></RltdPties>");

        Map<String, Object> reversal = service.readNotification(xml.getBytes(StandardCharsets.UTF_8))
                .entries()
                .get(1);

        assertThat(reversal)
                .containsEntry("reversal", true)
                .containsEntry("creditDebit", "DEBIT")
                .containsEntry("counterpartyName", "Booked Creditor");
    }

    private static byte[] withMessageId(String xml, String id) {
        return xml.replace("<MsgId>STMT-20261231-000417</MsgId>", "<MsgId>" + id + "</MsgId>")
                .getBytes(StandardCharsets.UTF_8);
    }
}
