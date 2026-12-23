/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import static io.github.kthoms.operaton.connector.iso20022.Samples.text;
import static io.github.kthoms.operaton.connector.iso20022.Samples.texts;
import static io.github.kthoms.operaton.connector.iso20022.Samples.xml;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.prowidesoftware.swift.model.mx.MxPain00800108;
import io.github.kthoms.operaton.connector.iso20022.Samples;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

/** The pain.008.001.08 generator: the content of the file and every rule it enforces. */
class DirectDebitFileTest {

    private final Iso20022Service service = Iso20022Service.withDefaults();

    private GeneratedMessage generate(Map<String, Object> parameters) {
        return service.generateDirectDebit(parameters, false);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> collection(Map<String, Object> parameters) {
        return (Map<String, Object>) ((List<Object>) parameters.get("collections")).get(0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> creditor(Map<String, Object> parameters) {
        return (Map<String, Object>) parameters.get("creditor");
    }

    @Test
    void aCoreCollectionCarriesTheMandateTheSchemeIdAndTheSequenceType() {
        GeneratedMessage message = generate(Samples.directDebit());

        assertThat(message.count()).isEqualTo(1);
        assertThat(message.controlSum()).isEqualByComparingTo("180.00");
        Document document = xml(message.xml());
        assertThat(document.getDocumentElement().getNamespaceURI())
                .isEqualTo("urn:iso:std:iso:20022:tech:xsd:pain.008.001.08");
        String info = "/Document/CstmrDrctDbtInitn/PmtInf";
        assertThat(text(document, info + "/PmtMtd")).isEqualTo("DD");
        assertThat(text(document, info + "/PmtTpInf/SvcLvl/Cd")).isEqualTo("SEPA");
        assertThat(text(document, info + "/PmtTpInf/LclInstrm/Cd")).isEqualTo("CORE");
        assertThat(text(document, info + "/PmtTpInf/SeqTp")).isEqualTo("RCUR");
        assertThat(text(document, info + "/ReqdColltnDt")).isEqualTo("2027-01-04");
        assertThat(text(document, info + "/CdtrAcct/Id/IBAN")).isEqualTo(Samples.DEBTOR_IBAN);
        assertThat(text(document, info + "/CdtrSchmeId/Id/PrvtId/Othr/Id")).isEqualTo("DE98ZZZ09999999999");
        assertThat(text(document, info + "/CdtrSchmeId/Id/PrvtId/Othr/SchmeNm/Prtry"))
                .isEqualTo("SEPA");
        assertThat(text(document, info + "/DrctDbtTxInf/PmtId/EndToEndId")).isEqualTo("DD-2026-0042");
        assertThat(text(document, info + "/DrctDbtTxInf/InstdAmt")).isEqualTo("180.00");
        assertThat(text(document, info + "/DrctDbtTxInf/DrctDbtTx/MndtRltdInf/MndtId"))
                .isEqualTo("MANDATE-0042");
        assertThat(text(document, info + "/DrctDbtTxInf/DrctDbtTx/MndtRltdInf/DtOfSgntr"))
                .isEqualTo("2025-11-03");
        assertThat(text(document, info + "/DrctDbtTxInf/DbtrAcct/Id/IBAN")).isEqualTo("NL91ABNA0417164300");
        assertThat(text(document, info + "/DrctDbtTxInf/DbtrAgt/FinInstnId/Othr/Id"))
                .isEqualTo("NOTPROVIDED");
        assertThat(texts(document, info + "/DrctDbtTxInf/RmtInf/Ustrd")).containsExactly("Membership 2027");
    }

    @Test
    void theGeneratedFileReadsBackIntoTheSameModel() {
        GeneratedMessage message = generate(Samples.directDebit());

        MxPain00800108 model = MxPain00800108.parse(
                SecureXml.scan(message.xml(), Settings.defaults()).text());
        var info = model.getCstmrDrctDbtInitn().getPmtInf().get(0);
        assertThat(info.getReqdColltnDt()).isEqualTo(LocalDate.of(2027, 1, 4));
        assertThat(info.getDrctDbtTxInf().get(0).getDrctDbtTx().getMndtRltdInf().getMndtId())
                .isEqualTo("MANDATE-0042");
        assertThat(info.getDrctDbtTxInf().get(0).getInstdAmt().getValue()).isEqualByComparingTo("180.00");
    }

    @Test
    void b2bAndTheOtherSequenceTypesAreSupported() {
        for (String type : List.of("OOFF", "FRST", "RCUR", "FNAL", "frst")) {
            Map<String, Object> parameters = Samples.directDebit();
            parameters.put("sequenceType", type);
            parameters.put("localInstrument", "b2b");
            Document document = xml(generate(parameters).xml());
            assertThat(text(document, "//PmtTpInf/SeqTp")).isEqualTo(type.toUpperCase());
            assertThat(text(document, "//PmtTpInf/LclInstrm/Cd")).isEqualTo("B2B");
        }
    }

    private record Case(String name, Consumer<Map<String, Object>> change, String message) {}

    @Test
    void everyRuleOfTheMessageFailsLoudlyWithTheFieldAndNeverTheValue() {
        List<Case> cases = List.of(
                new Case("no creditor id", p -> creditor(p).remove("creditorId"), "creditor.creditorId is required"),
                new Case(
                        "bad creditor id",
                        p -> creditor(p).put("creditorId", "DE97ZZZ09999999999"),
                        "creditor.creditorId has invalid check digits"),
                new Case(
                        "not a creditor id",
                        p -> creditor(p).put("creditorId", "XX"),
                        "creditor.creditorId is not a SEPA creditor identifier"),
                new Case(
                        "bad creditor iban",
                        p -> creditor(p).put("iban", "DE89370400440532013001"),
                        "creditor.iban has an invalid checksum"),
                new Case("no sequence type", p -> p.remove("sequenceType"), "sequenceType is required"),
                new Case(
                        "bad sequence type",
                        p -> p.put("sequenceType", "ONCE"),
                        "sequenceType must be OOFF, FRST, RCUR or FNAL"),
                new Case(
                        "bad local instrument",
                        p -> p.put("localInstrument", "COR1"),
                        "localInstrument must be CORE or B2B"),
                new Case(
                        "no collection date",
                        p -> p.remove("requestedCollectionDate"),
                        "requestedCollectionDate is required"),
                new Case(
                        "no collections",
                        p -> p.remove("collections"),
                        "collections must be a list of maps (it is missing)"),
                new Case(
                        "no mandate id",
                        p -> collection(p).remove("mandateId"),
                        "collections[0].mandateId is required"),
                new Case(
                        "no signature date",
                        p -> collection(p).remove("mandateSignatureDate"),
                        "collections[0].mandateSignatureDate is required"),
                new Case(
                        "bad signature date",
                        p -> collection(p).put("mandateSignatureDate", "2025-02-30"),
                        "collections[0].mandateSignatureDate must be a date"),
                new Case(
                        "bad debtor iban",
                        p -> collection(p).put("debtorIban", "NL91ABNA0417164301"),
                        "collections[0].debtorIban has an invalid checksum"),
                new Case(
                        "bad debtor bic",
                        p -> collection(p).put("debtorBic", "ABNANL"),
                        "collections[0].debtorBic is not a BIC"),
                new Case(
                        "long debtor name",
                        p -> collection(p).put("debtorName", "D".repeat(71)),
                        "collections[0].debtorName is longer than 70 characters"),
                new Case(
                        "amount precision",
                        p -> collection(p).put("amount", "1.005"),
                        "collections[0].amount has more than two decimals"),
                new Case(
                        "unknown field",
                        p -> collection(p).put("iban", "x"),
                        "collections[0] has an unknown field 'iban'"),
                new Case(
                        "other currency",
                        p -> collection(p).put("currency", "GBP"),
                        "collections[0].currency must be EUR"));

        for (Case c : cases) {
            Map<String, Object> parameters = Samples.directDebit();
            c.change().accept(parameters);
            assertThatThrownBy(() -> generate(parameters))
                    .as(c.name())
                    .isInstanceOf(Iso20022DataException.class)
                    .hasMessageContaining(c.message())
                    .hasMessageNotContaining("NL91ABNA")
                    .hasMessageNotContaining("MANDATE-0042");
        }
    }

    @Test
    void aDebtorBicIsWrittenWhenGiven() {
        Map<String, Object> parameters = Samples.directDebit();
        collection(parameters).put("debtorBic", "abna nl2a");
        assertThat(text(xml(generate(parameters).xml()), "//DrctDbtTxInf/DbtrAgt/FinInstnId/BICFI"))
                .isEqualTo("ABNANL2A");
    }
}
