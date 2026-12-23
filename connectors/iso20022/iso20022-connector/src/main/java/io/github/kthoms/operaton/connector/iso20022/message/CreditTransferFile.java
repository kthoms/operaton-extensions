/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import com.prowidesoftware.swift.model.mx.MxPain00100109;
import com.prowidesoftware.swift.model.mx.dic.AmountType4Choice;
import com.prowidesoftware.swift.model.mx.dic.ChargeBearerType1Code;
import com.prowidesoftware.swift.model.mx.dic.CreditTransferTransaction34;
import com.prowidesoftware.swift.model.mx.dic.CustomerCreditTransferInitiationV09;
import com.prowidesoftware.swift.model.mx.dic.DateAndDateTime2Choice;
import com.prowidesoftware.swift.model.mx.dic.GroupHeader85;
import com.prowidesoftware.swift.model.mx.dic.PaymentIdentification6;
import com.prowidesoftware.swift.model.mx.dic.PaymentInstruction30;
import com.prowidesoftware.swift.model.mx.dic.PaymentMethod3Code;
import com.prowidesoftware.swift.model.mx.dic.PaymentTypeInformation26;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Generates a SEPA credit transfer initiation, {@code pain.001.001.09} (EPC implementation guidelines): one message
 * with one payment information block of one debtor and one requested execution date. Stateless and thread-safe.
 */
final class CreditTransferFile {

    private static final Set<String> DEBTOR_KEYS = Set.of("name", "iban", "bic");
    private static final Set<String> PAYMENT_KEYS = Set.of(
            "endToEndId",
            "instructionId",
            "amount",
            "currency",
            "creditorName",
            "creditorIban",
            "creditorBic",
            "remittanceInfo");

    private final Settings settings;
    private final Clock clock;

    CreditTransferFile(Settings settings, Clock clock) {
        this.settings = settings;
        this.clock = clock;
    }

    GeneratedMessage generate(Map<String, Object> parameters, boolean transliterate) {
        Fields fields = new Fields(transliterate);
        String messageId = fields.text(parameters, "messageId", "", true, 35, true);
        Map<?, ?> debtor = Fields.map(parameters.get("debtor"), "debtor");
        Fields.onlyKeys(debtor, "debtor", DEBTOR_KEYS);
        String debtorName = fields.text(debtor, "name", "debtor", true, 70, false);
        String debtorIban = Fields.iban(debtor, "iban", "debtor");
        String debtorBic = Fields.optionalBic(debtor, "bic", "debtor");
        String initiatingParty = fields.text(parameters, "initiatingPartyName", "", false, 70, false);
        String paymentInformationId = fields.text(parameters, "paymentInformationId", "", false, 35, true);
        LocalDate executionDate = Fields.date(parameters, "requestedExecutionDate", "");
        boolean batchBooking = Fields.bool(parameters.get("batchBooking"), "batchBooking", true);

        List<Map<?, ?>> payments = Fields.mapList(parameters.get("payments"), "payments", settings.maxPayments());
        PaymentInstruction30 instruction = new PaymentInstruction30()
                .setPmtInfId(paymentInformationId == null ? messageId : paymentInformationId)
                .setPmtMtd(PaymentMethod3Code.TRF)
                .setBtchBookg(batchBooking)
                .setPmtTpInf(new PaymentTypeInformation26().addSvcLvl(PaymentFiles.sepa()))
                .setReqdExctnDt(new DateAndDateTime2Choice().setDt(executionDate))
                .setDbtr(PaymentFiles.party(debtorName))
                .setDbtrAcct(PaymentFiles.account(debtorIban))
                .setDbtrAgt(PaymentFiles.agent(debtorBic))
                .setChrgBr(ChargeBearerType1Code.SLEV);

        BigDecimal sum = BigDecimal.ZERO;
        Map<String, Integer> endToEndIds = new HashMap<>();
        int index = 0;
        for (Map<?, ?> payment : payments) {
            String path = "payments[%d]".formatted(index);
            Fields.onlyKeys(payment, path, PAYMENT_KEYS);
            String endToEndId = fields.text(payment, "endToEndId", path, true, 35, true);
            Integer earlier = PaymentFiles.NOT_PROVIDED.equals(endToEndId) ? null : endToEndIds.put(endToEndId, index);
            if (earlier != null) {
                throw new Iso20022DataException(
                        "%s.endToEndId repeats the one of payments[%d]: reconciliation matches on it"
                                .formatted(path, earlier));
            }
            String instructionId = fields.text(payment, "instructionId", path, false, 35, true);
            BigDecimal amount = Fields.amount(payment, "amount", path);
            PaymentFiles.requireEuro(payment, path);
            String creditorName = fields.text(payment, "creditorName", path, true, 70, false);
            String creditorIban = Fields.iban(payment, "creditorIban", path);
            String creditorBic = Fields.optionalBic(payment, "creditorBic", path);
            String remittance = fields.text(payment, "remittanceInfo", path, false, 140, false);

            PaymentIdentification6 id = new PaymentIdentification6().setEndToEndId(endToEndId);
            if (instructionId != null) {
                id.setInstrId(instructionId);
            }
            CreditTransferTransaction34 transaction = new CreditTransferTransaction34()
                    .setPmtId(id)
                    .setAmt(new AmountType4Choice().setInstdAmt(PaymentFiles.euro(amount)))
                    .setCdtr(PaymentFiles.party(creditorName))
                    .setCdtrAcct(PaymentFiles.account(creditorIban))
                    .setRmtInf(PaymentFiles.remittance(remittance));
            if (creditorBic != null) {
                transaction.setCdtrAgt(PaymentFiles.agent(creditorBic));
            }
            instruction.addCdtTrfTxInf(transaction);
            sum = sum.add(amount);
            index++;
        }
        String count = Integer.toString(payments.size());
        instruction.setNbOfTxs(count).setCtrlSum(sum);

        GroupHeader85 header = new GroupHeader85()
                .setMsgId(messageId)
                .setCreDtTm(PaymentFiles.creation(parameters.get("creationDateTime"), clock))
                .setNbOfTxs(count)
                .setCtrlSum(sum)
                .setInitgPty(PaymentFiles.party(initiatingParty == null ? debtorName : initiatingParty));
        MxPain00100109 message = new MxPain00100109()
                .setCstmrCdtTrfInitn(new CustomerCreditTransferInitiationV09()
                        .setGrpHdr(header)
                        .addPmtInf(instruction));
        return new GeneratedMessage(
                PaymentFiles.marshal(message, settings.maxDocumentBytes()), messageId, payments.size(), sum);
    }
}
