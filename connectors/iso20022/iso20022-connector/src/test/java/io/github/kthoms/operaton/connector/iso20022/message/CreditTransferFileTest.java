/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import static io.github.kthoms.operaton.connector.iso20022.Samples.map;
import static io.github.kthoms.operaton.connector.iso20022.Samples.text;
import static io.github.kthoms.operaton.connector.iso20022.Samples.texts;
import static io.github.kthoms.operaton.connector.iso20022.Samples.xml;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.prowidesoftware.swift.model.mx.MxPain00100109;
import io.github.kthoms.operaton.connector.iso20022.Samples;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

/** The pain.001.001.09 generator: the content of the file and every rule it enforces. */
class CreditTransferFileTest {

    private final Iso20022Service service = Iso20022Service.withDefaults();

    private GeneratedMessage generate(Map<String, Object> parameters) {
        return service.generateCreditTransfer(parameters, false);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> at(Map<String, Object> parameters, int index) {
        return (Map<String, Object>) ((List<Object>) parameters.get("payments")).get(index);
    }

    @Test
    void theMonthEndRunIsAPain001WithTheHeaderTotalsAndEveryPayment() {
        GeneratedMessage message = generate(Samples.creditTransfer());

        assertThat(message.messageId()).isEqualTo("RUN-2026-12");
        assertThat(message.count()).isEqualTo(4);
        assertThat(message.controlSum())
                .isEqualByComparingTo("1649.90")
                .extracting(BigDecimal::scale)
                .isEqualTo(2);
        String xml = new String(message.xml(), StandardCharsets.UTF_8);
        assertThat(xml).startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"");
        Document document = xml(message.xml());
        assertThat(document.getDocumentElement().getNamespaceURI())
                .isEqualTo("urn:iso:std:iso:20022:tech:xsd:pain.001.001.09");
        assertThat(text(document, "/Document/CstmrCdtTrfInitn/GrpHdr/MsgId")).isEqualTo("RUN-2026-12");
        assertThat(text(document, "/Document/CstmrCdtTrfInitn/GrpHdr/CreDtTm")).startsWith("2026-12-28T09:30:00");
        assertThat(text(document, "/Document/CstmrCdtTrfInitn/GrpHdr/NbOfTxs")).isEqualTo("4");
        assertThat(text(document, "/Document/CstmrCdtTrfInitn/GrpHdr/CtrlSum")).isEqualTo("1649.90");
        assertThat(text(document, "/Document/CstmrCdtTrfInitn/GrpHdr/InitgPty/Nm"))
                .isEqualTo("Brandt Maschinenbau GmbH");
        String payments = "/Document/CstmrCdtTrfInitn/PmtInf";
        assertThat(text(document, payments + "/PmtMtd")).isEqualTo("TRF");
        assertThat(text(document, payments + "/BtchBookg")).isEqualTo("true");
        assertThat(text(document, payments + "/PmtTpInf/SvcLvl/Cd")).isEqualTo("SEPA");
        assertThat(text(document, payments + "/ReqdExctnDt/Dt")).isEqualTo("2026-12-29");
        assertThat(text(document, payments + "/DbtrAcct/Id/IBAN")).isEqualTo(Samples.DEBTOR_IBAN);
        assertThat(text(document, payments + "/DbtrAgt/FinInstnId/BICFI")).isEqualTo("COBADEFFXXX");
        assertThat(text(document, payments + "/ChrgBr")).isEqualTo("SLEV");
        assertThat(texts(document, payments + "/CdtTrfTxInf/PmtId/EndToEndId"))
                .containsExactly("INV-2026-1001", "INV-2026-1002", "INV-2026-1003", "INV-2026-1004");
        assertThat(texts(document, payments + "/CdtTrfTxInf/Amt/InstdAmt"))
                .containsExactly("1250.00", "99.90", "100.00", "200.00");
        assertThat(texts(document, payments + "/CdtTrfTxInf/Amt/InstdAmt/@Ccy")).containsOnly("EUR");
        assertThat(texts(document, payments + "/CdtTrfTxInf/CdtrAcct/Id/IBAN"))
                .containsExactly(
                        "FR1420041010050500013M02606",
                        "NL91ABNA0417164300",
                        "GB82WEST12345698765432",
                        "ES9121000418450200051332");
        assertThat(texts(document, payments + "/CdtTrfTxInf/RmtInf/Ustrd")).hasSize(4);
    }

    @Test
    void theGeneratedFileReadsBackIntoTheSameModel() {
        GeneratedMessage message = generate(Samples.creditTransfer());

        SecureXml.Scan scan = SecureXml.scan(message.xml(), Settings.defaults());
        MxPain00100109 model = MxPain00100109.parse(scan.text());
        assertThat(model.getCstmrCdtTrfInitn().getGrpHdr().getMsgId()).isEqualTo("RUN-2026-12");
        assertThat(model.getCstmrCdtTrfInitn().getGrpHdr().getCtrlSum()).isEqualByComparingTo("1649.90");
        assertThat(model.getCstmrCdtTrfInitn().getPmtInf().get(0).getCdtTrfTxInf())
                .hasSize(4);
        assertThat(model.getCstmrCdtTrfInitn()
                        .getPmtInf()
                        .get(0)
                        .getCdtTrfTxInf()
                        .get(0)
                        .getAmt()
                        .getInstdAmt()
                        .getValue())
                .isEqualByComparingTo("1250.00");
    }

    @Test
    void aDebtorWithoutBicGetsTheEpcPlaceholderAndACreditorBicIsWrittenWhenGiven() {
        Map<String, Object> parameters = Samples.creditTransfer();
        parameters.put("debtor", map("name", "Brandt Maschinenbau GmbH", "iban", Samples.DEBTOR_IBAN));
        at(parameters, 1).put("creditorBic", "ABNANL2A");

        Document document = xml(generate(parameters).xml());

        assertThat(text(document, "/Document/CstmrCdtTrfInitn/PmtInf/DbtrAgt/FinInstnId/Othr/Id"))
                .isEqualTo("NOTPROVIDED");
        assertThat(texts(document, "/Document/CstmrCdtTrfInitn/PmtInf/CdtTrfTxInf/CdtrAgt/FinInstnId/BICFI"))
                .containsExactly("ABNANL2A");
    }

    @Test
    void anAmountWithAHugeExponentIsRejectedQuicklyInsteadOfBeingExpanded() {
        for (BigDecimal huge : List.of(new BigDecimal("1E+500000000"), new BigDecimal("1E-500000000"))) {
            Map<String, Object> parameters = Samples.creditTransfer();
            at(parameters, 0).put("amount", huge);
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    java.time.Duration.ofSeconds(5),
                    () -> assertThatThrownBy(() -> generate(parameters)).isInstanceOf(Iso20022DataException.class));
        }
        Map<String, Object> viaText = Samples.creditTransfer();
        at(viaText, 0).put("amount", "1e500000000");
        assertThatThrownBy(() -> generate(viaText))
                .hasMessage("payments[0].amount must be a plain decimal number such as 1234.50");
    }

    @Test
    void amountsAreExactTwoDecimalNumbersWhateverTheirInputType() {
        Map<String, Object> parameters = Samples.creditTransfer();
        parameters.put(
                "payments",
                List.of(
                        map("endToEndId", "E1", "amount", 7, "creditorName", "A", "creditorIban", "NL91ABNA0417164300"),
                        map(
                                "endToEndId",
                                "E2",
                                "amount",
                                12L,
                                "creditorName",
                                "A",
                                "creditorIban",
                                "NL91ABNA0417164300"),
                        map(
                                "endToEndId",
                                "E3",
                                "amount",
                                "12.5",
                                "creditorName",
                                "A",
                                "creditorIban",
                                "NL91ABNA0417164300"),
                        map(
                                "endToEndId",
                                "E4",
                                "amount",
                                new BigDecimal("0.10"),
                                "creditorName",
                                "A",
                                "creditorIban",
                                "NL91ABNA0417164300"),
                        map(
                                "endToEndId",
                                "E5",
                                "amount",
                                new BigDecimal("3.100"),
                                "creditorName",
                                "A",
                                "creditorIban",
                                "NL91ABNA0417164300"),
                        map(
                                "endToEndId",
                                "E6",
                                "amount",
                                "999999999.99",
                                "creditorName",
                                "A",
                                "creditorIban",
                                "NL91ABNA0417164300")));

        GeneratedMessage message = generate(parameters);

        assertThat(texts(xml(message.xml()), "//CdtTrfTxInf/Amt/InstdAmt"))
                .containsExactly("7.00", "12.00", "12.50", "0.10", "3.10", "999999999.99");
        assertThat(message.controlSum()).isEqualByComparingTo("1000000034.69");
    }

    @Test
    void twoRunsWithTheSameInputProduceTheSameBytes() {
        assertThat(generate(Samples.creditTransfer()).xml())
                .isEqualTo(generate(Samples.creditTransfer()).xml());
    }

    @Test
    void withoutACreationTimeTheClockOfTheServiceStampsTheMessage() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-31T22:59:59.999Z"), ZoneOffset.UTC);
        Map<String, Object> parameters = Samples.creditTransfer();
        parameters.remove("creationDateTime");

        GeneratedMessage message =
                new Iso20022Service(Settings.defaults(), clock).generateCreditTransfer(parameters, false);

        assertThat(text(xml(message.xml()), "/Document/CstmrCdtTrfInitn/GrpHdr/CreDtTm"))
                .isEqualTo("2026-12-31T22:59:59+00:00");
    }

    @Test
    void transliterationIsOptInAndAppliesToNamesAndRemittanceInfo() {
        Map<String, Object> parameters = Samples.creditTransfer();
        at(parameters, 0).put("creditorName", "M\u00fcller & S\u00f6hne");
        at(parameters, 0).put("remittanceInfo", "Gr\u00fc\u00dfe");

        assertThatThrownBy(() -> generate(parameters))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessageContaining("payments[0].creditorName contains a character outside the SEPA character set");

        Document document = xml(service.generateCreditTransfer(parameters, true).xml());
        assertThat(texts(document, "//CdtTrfTxInf/Cdtr/Nm").get(0)).isEqualTo("Mueller + Soehne");
        assertThat(texts(document, "//CdtTrfTxInf/RmtInf/Ustrd").get(0)).isEqualTo("Gruesse");
    }

    @Test
    void batchBookingCanBeSwitchedOff() {
        Map<String, Object> parameters = Samples.creditTransfer();
        parameters.put("batchBooking", "false");
        assertThat(text(xml(generate(parameters).xml()), "//PmtInf/BtchBookg")).isEqualTo("false");
    }

    private record Case(String name, Consumer<Map<String, Object>> change, String message) {}

    @Test
    void everyRuleOfTheMessageFailsLoudlyWithTheFieldAndNeverTheValue() {
        List<Case> cases = List.of(
                new Case("no message id", p -> p.remove("messageId"), "messageId is required"),
                new Case(
                        "long message id",
                        p -> p.put("messageId", "M".repeat(36)),
                        "messageId is longer than 35 characters (36)"),
                new Case(
                        "slash message id",
                        p -> p.put("messageId", "/RUN"),
                        "messageId must not start or end with '/'"),
                new Case("no debtor", p -> p.remove("debtor"), "debtor must be a map (it is missing)"),
                new Case(
                        "bad debtor iban",
                        p -> ((Map<String, Object>) p.get("debtor")).put("iban", "DE89370400440532013001"),
                        "debtor.iban has an invalid checksum"),
                new Case(
                        "bad debtor bic",
                        p -> ((Map<String, Object>) p.get("debtor")).put("bic", "COBADE"),
                        "debtor.bic is not a BIC (8 or 11 characters)"),
                new Case(
                        "unknown debtor field",
                        p -> ((Map<String, Object>) p.get("debtor")).put("adress", "x"),
                        "debtor has an unknown field 'adress'"),
                new Case("no date", p -> p.remove("requestedExecutionDate"), "requestedExecutionDate is required"),
                new Case(
                        "bad date",
                        p -> p.put("requestedExecutionDate", "29.12.2026"),
                        "requestedExecutionDate must be a date such as 2026-12-31"),
                new Case(
                        "a java.util.Date",
                        p -> p.put("requestedExecutionDate", new java.util.Date()),
                        "requestedExecutionDate must be a LocalDate or an ISO date string"),
                new Case(
                        "bad creation time",
                        p -> p.put("creationDateTime", "yesterday"),
                        "creationDateTime must be a date and time such as 2026-12-31T08:00:00"),
                new Case("no payments", p -> p.remove("payments"), "payments must be a list of maps (it is missing)"),
                new Case("empty payments", p -> p.put("payments", List.of()), "payments must not be empty"),
                new Case("payment not a map", p -> p.put("payments", List.of("x")), "payments[0] must be a map"),
                new Case(
                        "three decimals",
                        p -> at(p, 2).put("amount", new BigDecimal("10.001")),
                        "payments[2].amount has more than two decimals"),
                new Case(
                        "three decimals as text",
                        p -> at(p, 2).put("amount", "10.001"),
                        "payments[2].amount has more than two decimals"),
                new Case(
                        "a double",
                        p -> at(p, 2).put("amount", 10.5d),
                        "payments[2].amount must be a BigDecimal, an integer or a decimal string, not Double"),
                new Case(
                        "zero",
                        p -> at(p, 0).put("amount", BigDecimal.ZERO),
                        "payments[0].amount must be greater than zero"),
                new Case(
                        "negative",
                        p -> at(p, 0).put("amount", "-5.00"),
                        "payments[0].amount must be a plain decimal number"),
                new Case(
                        "exponent",
                        p -> at(p, 0).put("amount", "1E3"),
                        "payments[0].amount must be a plain decimal number"),
                new Case(
                        "too large",
                        p -> at(p, 0).put("amount", "1000000000.00"),
                        "payments[0].amount is larger than 999999999.99"),
                new Case(
                        "amount text over the length bound",
                        p -> at(p, 0).put("amount", "1".repeat(Fields.MAX_AMOUNT_TEXT_LENGTH + 1)),
                        "payments[0].amount is longer than 24 characters"),
                new Case("no amount", p -> at(p, 3).remove("amount"), "payments[3].amount is required"),
                new Case("other currency", p -> at(p, 1).put("currency", "USD"), "payments[1].currency must be EUR"),
                new Case(
                        "bad creditor iban",
                        p -> at(p, 1).put("creditorIban", "NL91ABNA0417164301"),
                        "payments[1].creditorIban has an invalid checksum"),
                new Case(
                        "us iban",
                        p -> at(p, 1).put("creditorIban", "US64SVBKUS6S3300958879"),
                        "payments[1].creditorIban has a country code that is not a SEPA country"),
                new Case(
                        "no creditor name",
                        p -> at(p, 1).remove("creditorName"),
                        "payments[1].creditorName is required"),
                new Case(
                        "long creditor name",
                        p -> at(p, 1).put("creditorName", "N".repeat(71)),
                        "payments[1].creditorName is longer than 70 characters (71)"),
                new Case(
                        "long remittance",
                        p -> at(p, 1).put("remittanceInfo", "R".repeat(141)),
                        "payments[1].remittanceInfo is longer than 140 characters (141)"),
                new Case("no end to end id", p -> at(p, 1).remove("endToEndId"), "payments[1].endToEndId is required"),
                new Case(
                        "duplicate end to end id",
                        p -> at(p, 3).put("endToEndId", "INV-2026-1002"),
                        "payments[3].endToEndId repeats the one of payments[1]"),
                new Case(
                        "unknown payment field",
                        p -> at(p, 0).put("ammount", "1.00"),
                        "payments[0] has an unknown field 'ammount'"),
                new Case(
                        "bad batch booking",
                        p -> p.put("batchBooking", "maybe"),
                        "batchBooking must be true or false"));

        for (Case c : cases) {
            Map<String, Object> parameters = Samples.creditTransfer();
            c.change().accept(parameters);
            assertThatThrownBy(() -> generate(parameters))
                    .as(c.name())
                    .isInstanceOf(Iso20022DataException.class)
                    .hasMessageContaining(c.message())
                    .hasMessageNotContaining("DE89370400440532013")
                    .hasMessageNotContaining("NL91ABNA");
        }
    }

    @Test
    void aNotProvidedEndToEndIdMayRepeat() {
        Map<String, Object> parameters = Samples.creditTransfer();
        at(parameters, 0).put("endToEndId", "NOTPROVIDED");
        at(parameters, 1).put("endToEndId", "NOTPROVIDED");
        assertThat(generate(parameters).count()).isEqualTo(4);
    }

    @Test
    void moreThanTheConfiguredNumberOfPaymentsIsRejectedAndExactlyTheLimitIsFine() {
        Iso20022Service small = new Iso20022Service(new Settings(1_000_000, 32, 1000, 10, 4));
        Map<String, Object> parameters = Samples.creditTransfer();
        assertThat(small.generateCreditTransfer(parameters, false).count()).isEqualTo(4);

        @SuppressWarnings("unchecked")
        List<Object> payments = (List<Object>) parameters.get("payments");
        payments.add(Samples.payment("INV-2026-1005", "5.00", "Extra", "NL91ABNA0417164300"));
        assertThatThrownBy(() -> small.generateCreditTransfer(parameters, false))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("payments has 5 items, more than the limit of 4 (maxPayments)");
    }

    @Test
    void aGeneratedFileOverTheSizeLimitIsRejected() {
        Iso20022Service tiny = new Iso20022Service(new Settings(1_000, 32, 1000, 10, 100));
        assertThatThrownBy(() -> tiny.generateCreditTransfer(Samples.creditTransfer(), false))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("The generated message is larger than the limit of 1000 bytes (maxDocumentBytes)");
    }
}
