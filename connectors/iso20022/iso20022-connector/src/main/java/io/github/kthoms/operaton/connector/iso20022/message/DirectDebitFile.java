/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import com.prowidesoftware.swift.model.mx.MxPain00800108;
import com.prowidesoftware.swift.model.mx.dic.ChargeBearerType1Code;
import com.prowidesoftware.swift.model.mx.dic.CustomerDirectDebitInitiationV08;
import com.prowidesoftware.swift.model.mx.dic.DirectDebitTransaction10;
import com.prowidesoftware.swift.model.mx.dic.DirectDebitTransactionInformation23;
import com.prowidesoftware.swift.model.mx.dic.GenericPersonIdentification1;
import com.prowidesoftware.swift.model.mx.dic.GroupHeader83;
import com.prowidesoftware.swift.model.mx.dic.LocalInstrument2Choice;
import com.prowidesoftware.swift.model.mx.dic.MandateRelatedInformation14;
import com.prowidesoftware.swift.model.mx.dic.Party38Choice;
import com.prowidesoftware.swift.model.mx.dic.PartyIdentification135;
import com.prowidesoftware.swift.model.mx.dic.PaymentIdentification6;
import com.prowidesoftware.swift.model.mx.dic.PaymentInstruction29;
import com.prowidesoftware.swift.model.mx.dic.PaymentMethod2Code;
import com.prowidesoftware.swift.model.mx.dic.PaymentTypeInformation29;
import com.prowidesoftware.swift.model.mx.dic.PersonIdentification13;
import com.prowidesoftware.swift.model.mx.dic.PersonIdentificationSchemeName1Choice;
import com.prowidesoftware.swift.model.mx.dic.SequenceType3Code;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Generates a SEPA direct debit initiation, {@code pain.008.001.08} (EPC implementation guidelines): one message with
 * one payment information block of one creditor, one sequence type, one local instrument and one requested collection
 * date. Stateless and thread-safe.
 */
final class DirectDebitFile {

    private static final Set<String> CREDITOR_KEYS = Set.of("name", "iban", "bic", "creditorId");
    private static final Set<String> COLLECTION_KEYS = Set.of(
            "endToEndId",
            "amount",
            "currency",
            "debtorName",
            "debtorIban",
            "debtorBic",
            "mandateId",
            "mandateSignatureDate",
            "remittanceInfo");

    private final Settings settings;
    private final Clock clock;

    DirectDebitFile(Settings settings, Clock clock) {
        this.settings = settings;
        this.clock = clock;
    }

    GeneratedMessage generate(Map<String, Object> parameters, boolean transliterate) {
        Fields fields = new Fields(transliterate);
        String messageId = fields.text(parameters, "messageId", "", true, 35, true);
        Map<?, ?> creditor = Fields.map(parameters.get("creditor"), "creditor");
        Fields.onlyKeys(creditor, "creditor", CREDITOR_KEYS);
        String creditorName = fields.text(creditor, "name", "creditor", true, 70, false);
        String creditorIban = Fields.iban(creditor, "iban", "creditor");
        String creditorBic = Fields.optionalBic(creditor, "bic", "creditor");
        String creditorId = PaymentFiles.creditorId(creditor, "creditorId", "creditor");
        String initiatingParty = fields.text(parameters, "initiatingPartyName", "", false, 70, false);
        String paymentInformationId = fields.text(parameters, "paymentInformationId", "", false, 35, true);
        LocalDate collectionDate = Fields.date(parameters, "requestedCollectionDate", "");
        SequenceType3Code sequenceType = sequenceType(parameters.get("sequenceType"));
        String localInstrument = localInstrument(parameters.get("localInstrument"));
        boolean batchBooking = Fields.bool(parameters.get("batchBooking"), "batchBooking", true);

        List<Map<?, ?>> collections =
                Fields.mapList(parameters.get("collections"), "collections", settings.maxPayments());
        PartyIdentification135 schemeId = new PartyIdentification135()
                .setId(new Party38Choice()
                        .setPrvtId(new PersonIdentification13()
                                .addOthr(new GenericPersonIdentification1()
                                        .setId(creditorId)
                                        .setSchmeNm(new PersonIdentificationSchemeName1Choice().setPrtry("SEPA")))));
        PaymentInstruction29 instruction = new PaymentInstruction29()
                .setPmtInfId(paymentInformationId == null ? messageId : paymentInformationId)
                .setPmtMtd(PaymentMethod2Code.DD)
                .setBtchBookg(batchBooking)
                .setPmtTpInf(new PaymentTypeInformation29()
                        .addSvcLvl(PaymentFiles.sepa())
                        .setLclInstrm(new LocalInstrument2Choice().setCd(localInstrument))
                        .setSeqTp(sequenceType))
                .setReqdColltnDt(collectionDate)
                .setCdtr(PaymentFiles.party(creditorName))
                .setCdtrAcct(PaymentFiles.account(creditorIban))
                .setCdtrAgt(PaymentFiles.agent(creditorBic))
                .setChrgBr(ChargeBearerType1Code.SLEV)
                .setCdtrSchmeId(schemeId);

        BigDecimal sum = BigDecimal.ZERO;
        Map<String, Integer> endToEndIds = new HashMap<>();
        int index = 0;
        for (Map<?, ?> collection : collections) {
            String path = "collections[%d]".formatted(index);
            Fields.onlyKeys(collection, path, COLLECTION_KEYS);
            String endToEndId = fields.text(collection, "endToEndId", path, true, 35, true);
            Integer earlier = PaymentFiles.NOT_PROVIDED.equals(endToEndId) ? null : endToEndIds.put(endToEndId, index);
            if (earlier != null) {
                throw new Iso20022DataException(
                        "%s.endToEndId repeats the one of collections[%d]: reconciliation matches on it"
                                .formatted(path, earlier));
            }
            BigDecimal amount = Fields.amount(collection, "amount", path);
            PaymentFiles.requireEuro(collection, path);
            String debtorName = fields.text(collection, "debtorName", path, true, 70, false);
            String debtorIban = Fields.iban(collection, "debtorIban", path);
            String debtorBic = Fields.optionalBic(collection, "debtorBic", path);
            String mandateId = fields.text(collection, "mandateId", path, true, 35, true);
            LocalDate signed = Fields.date(collection, "mandateSignatureDate", path);
            String remittance = fields.text(collection, "remittanceInfo", path, false, 140, false);

            DirectDebitTransactionInformation23 transaction = new DirectDebitTransactionInformation23()
                    .setPmtId(new PaymentIdentification6().setEndToEndId(endToEndId))
                    .setInstdAmt(PaymentFiles.euro(amount))
                    .setDrctDbtTx(new DirectDebitTransaction10()
                            .setMndtRltdInf(new MandateRelatedInformation14()
                                    .setMndtId(mandateId)
                                    .setDtOfSgntr(signed)))
                    .setDbtrAgt(PaymentFiles.agent(debtorBic))
                    .setDbtr(PaymentFiles.party(debtorName))
                    .setDbtrAcct(PaymentFiles.account(debtorIban))
                    .setRmtInf(PaymentFiles.remittance(remittance));
            instruction.addDrctDbtTxInf(transaction);
            sum = sum.add(amount);
            index++;
        }
        String count = Integer.toString(collections.size());
        instruction.setNbOfTxs(count).setCtrlSum(sum);

        GroupHeader83 header = new GroupHeader83()
                .setMsgId(messageId)
                .setCreDtTm(PaymentFiles.creation(parameters.get("creationDateTime"), clock))
                .setNbOfTxs(count)
                .setCtrlSum(sum)
                .setInitgPty(PaymentFiles.party(initiatingParty == null ? creditorName : initiatingParty));
        MxPain00800108 message = new MxPain00800108()
                .setCstmrDrctDbtInitn(
                        new CustomerDirectDebitInitiationV08().setGrpHdr(header).addPmtInf(instruction));
        return new GeneratedMessage(
                PaymentFiles.marshal(message, settings.maxDocumentBytes()), messageId, collections.size(), sum);
    }

    private static SequenceType3Code sequenceType(Object value) {
        if (value == null) {
            throw new Iso20022DataException("sequenceType is required (OOFF, FRST, RCUR or FNAL)");
        }
        return switch (String.valueOf(value).strip().toUpperCase(java.util.Locale.ROOT)) {
            case "OOFF" -> SequenceType3Code.OOFF;
            case "FRST" -> SequenceType3Code.FRST;
            case "RCUR" -> SequenceType3Code.RCUR;
            case "FNAL" -> SequenceType3Code.FNAL;
            default -> throw new Iso20022DataException("sequenceType must be OOFF, FRST, RCUR or FNAL");
        };
    }

    private static String localInstrument(Object value) {
        if (value == null) {
            return "CORE";
        }
        String text = String.valueOf(value).strip().toUpperCase(java.util.Locale.ROOT);
        if (!text.equals("CORE") && !text.equals("B2B")) {
            throw new Iso20022DataException("localInstrument must be CORE or B2B");
        }
        return text;
    }
}
