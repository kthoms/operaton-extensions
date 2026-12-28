/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import com.prowidesoftware.swift.model.mx.MxCamt05300108;
import com.prowidesoftware.swift.model.mx.MxCamt05400108;
import com.prowidesoftware.swift.model.mx.dic.AccountNotification17;
import com.prowidesoftware.swift.model.mx.dic.AccountStatement9;
import com.prowidesoftware.swift.model.mx.dic.ActiveOrHistoricCurrencyAndAmount;
import com.prowidesoftware.swift.model.mx.dic.AmountAndCurrencyExchangeDetails3;
import com.prowidesoftware.swift.model.mx.dic.BankToCustomerDebitCreditNotificationV08;
import com.prowidesoftware.swift.model.mx.dic.BankToCustomerStatementV08;
import com.prowidesoftware.swift.model.mx.dic.CashAccount38;
import com.prowidesoftware.swift.model.mx.dic.CashAccount39;
import com.prowidesoftware.swift.model.mx.dic.CreditDebitCode;
import com.prowidesoftware.swift.model.mx.dic.DateAndDateTime2Choice;
import com.prowidesoftware.swift.model.mx.dic.EntryDetails9;
import com.prowidesoftware.swift.model.mx.dic.EntryTransaction10;
import com.prowidesoftware.swift.model.mx.dic.GroupHeader81;
import com.prowidesoftware.swift.model.mx.dic.Party40Choice;
import com.prowidesoftware.swift.model.mx.dic.RemittanceInformation16;
import com.prowidesoftware.swift.model.mx.dic.ReportEntry10;
import com.prowidesoftware.swift.model.mx.dic.StructuredRemittanceInformation16;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads {@code camt.053.001.08} statements and {@code camt.054.001.08} notifications into a flat list of entries, one
 * per transaction. The message is first scanned by {@link SecureXml}; only then does the Prowide model parse it.
 * Stateless and thread-safe.
 */
final class StatementReader {

    static final String NAMESPACE_CAMT053 = "urn:iso:std:iso:20022:tech:xsd:camt.053.001.08";
    static final String NAMESPACE_CAMT054 = "urn:iso:std:iso:20022:tech:xsd:camt.054.001.08";

    /** The Max35Text facet of {@code GrpHdr/MsgId}; the id becomes a String process variable, which has a limit. */
    static final int MAX_MESSAGE_ID_LENGTH = 35;

    private final Settings settings;

    StatementReader(Settings settings) {
        this.settings = settings;
    }

    /** The entries of a message. */
    record Report(
            String messageId,
            String creationDateTime,
            int reportCount,
            List<String> accountIbans,
            List<Map<String, Object>> entries) {}

    Report readStatement(byte[] bytes) {
        SecureXml.Scan scan = SecureXml.scan(bytes, settings);
        requireNamespace(scan, NAMESPACE_CAMT053, "camt.053.001.08");
        MxCamt05300108 message;
        try {
            message = MxCamt05300108.parse(scan.text());
        } catch (RuntimeException e) {
            throw Iso20022DataException.libraryFailure("The message cannot be read as camt.053.001.08", e);
        }
        BankToCustomerStatementV08 root = message == null ? null : message.getBkToCstmrStmt();
        if (root == null) {
            throw new Iso20022DataException("The message has no BkToCstmrStmt element: it is not a camt.053.001.08");
        }
        List<Source> sources = new ArrayList<>();
        for (AccountStatement9 statement : root.getStmt()) {
            sources.add(new Source(statement.getId(), statement.getAcct(), statement.getNtry()));
        }
        return read(root.getGrpHdr(), sources);
    }

    Report readNotification(byte[] bytes) {
        SecureXml.Scan scan = SecureXml.scan(bytes, settings);
        requireNamespace(scan, NAMESPACE_CAMT054, "camt.054.001.08");
        MxCamt05400108 message;
        try {
            message = MxCamt05400108.parse(scan.text());
        } catch (RuntimeException e) {
            throw Iso20022DataException.libraryFailure("The message cannot be read as camt.054.001.08", e);
        }
        BankToCustomerDebitCreditNotificationV08 root = message == null ? null : message.getBkToCstmrDbtCdtNtfctn();
        if (root == null) {
            throw new Iso20022DataException(
                    "The message has no BkToCstmrDbtCdtNtfctn element: it is not a camt.054.001.08");
        }
        List<Source> sources = new ArrayList<>();
        for (AccountNotification17 notification : root.getNtfctn()) {
            sources.add(new Source(notification.getId(), notification.getAcct(), notification.getNtry()));
        }
        return read(root.getGrpHdr(), sources);
    }

    private static void requireNamespace(SecureXml.Scan scan, String expected, String name) {
        if (!expected.equals(scan.documentNamespace())) {
            throw new Iso20022DataException(
                    "The message is not a %s: its Document element has another namespace".formatted(name));
        }
    }

    private record Source(String id, CashAccount39 account, List<ReportEntry10> entries) {}

    private Report read(GroupHeader81 header, List<Source> sources) {
        if (header == null || header.getMsgId() == null) {
            throw new Iso20022DataException("The message has no GrpHdr/MsgId");
        }
        if (header.getMsgId().length() > MAX_MESSAGE_ID_LENGTH) {
            throw new Iso20022DataException(
                    "GrpHdr/MsgId is longer than %d characters (Max35Text)".formatted(MAX_MESSAGE_ID_LENGTH));
        }
        List<Map<String, Object>> entries = new ArrayList<>();
        Set<String> ibans = new LinkedHashSet<>();
        for (Source source : sources) {
            String iban =
                    source.account() == null ? null : iban(source.account().getId());
            if (iban != null) {
                ibans.add(iban);
            }
            String currency = source.account() == null ? null : source.account().getCcy();
            for (ReportEntry10 entry : source.entries()) {
                readEntry(entry, source.id(), iban, currency, entries);
            }
        }
        return new Report(
                header.getMsgId(),
                header.getCreDtTm() == null ? null : header.getCreDtTm().toString(),
                sources.size(),
                new ArrayList<>(ibans),
                entries);
    }

    private void readEntry(
            ReportEntry10 entry,
            String statementId,
            String accountIban,
            String accountCurrency,
            List<Map<String, Object>> out) {
        List<EntryTransaction10> transactions = new ArrayList<>();
        for (EntryDetails9 details : entry.getNtryDtls()) {
            transactions.addAll(details.getTxDtls());
        }
        if (transactions.isEmpty()) {
            transactions.add(null);
        }
        for (EntryTransaction10 transaction : transactions) {
            // the pre-scan bounds Ntry and TxDtls each by maxEntries; their sum (rows = transactions, or one per entry
            // without any) can still exceed it, which only this count sees
            if (out.size() >= settings.maxEntries()) {
                throw new Iso20022DataException("The message has more entries than the limit of %d (maxEntries)"
                        .formatted(settings.maxEntries()));
            }
            out.add(toMap(entry, transaction, transactions.size(), statementId, accountIban, accountCurrency));
        }
    }

    private static Map<String, Object> toMap(
            ReportEntry10 entry,
            EntryTransaction10 transaction,
            int transactionCount,
            String statementId,
            String accountIban,
            String accountCurrency) {
        Map<String, Object> map = new LinkedHashMap<>();
        put(map, "statementId", statementId);
        put(map, "accountIban", accountIban);
        put(map, "accountCurrency", accountCurrency);
        put(map, "entryReference", entry.getNtryRef());

        ActiveOrHistoricCurrencyAndAmount amount = amount(entry, transaction, transactionCount);
        if (amount == null || amount.getValue() == null || amount.getCcy() == null) {
            throw new Iso20022DataException(
                    "An entry has no amount: a batch entry needs an amount on each of its transactions");
        }
        map.put("amount", amount.getValue());
        map.put("currency", amount.getCcy());
        CreditDebitCode direction = transaction != null && transaction.getCdtDbtInd() != null
                ? transaction.getCdtDbtInd()
                : entry.getCdtDbtInd();
        if (direction == null) {
            throw new Iso20022DataException("An entry has no CdtDbtInd (credit or debit)");
        }
        // "as booked": creditDebit and the counterparty follow the CdtDbtInd of the entry, whatever its reversal flag
        // says
        map.put("creditDebit", direction == CreditDebitCode.CRDT ? "CREDIT" : "DEBIT");
        map.put("reversal", Boolean.TRUE.equals(entry.isRvslInd()));
        put(
                map,
                "status",
                entry.getSts() == null
                        ? null
                        : entry.getSts().getCd() != null
                                ? entry.getSts().getCd()
                                : entry.getSts().getPrtry());
        put(map, "bookingDate", date(entry.getBookgDt()));
        put(map, "valueDate", date(entry.getValDt()));
        put(map, "accountServicerReference", entry.getAcctSvcrRef());
        if (transaction != null) {
            if (transaction.getRefs() != null) {
                put(map, "endToEndId", transaction.getRefs().getEndToEndId());
                put(map, "instructionId", transaction.getRefs().getInstrId());
                put(map, "paymentInformationId", transaction.getRefs().getPmtInfId());
                put(map, "mandateId", transaction.getRefs().getMndtId());
            }
            boolean credit = direction == CreditDebitCode.CRDT;
            if (transaction.getRltdPties() != null) {
                // the counterparty of a credit is the debtor, of a debit the creditor
                put(
                        map,
                        "counterpartyName",
                        partyName(
                                credit
                                        ? transaction.getRltdPties().getDbtr()
                                        : transaction.getRltdPties().getCdtr()));
                CashAccount38 counterpartyAccount = credit
                        ? transaction.getRltdPties().getDbtrAcct()
                        : transaction.getRltdPties().getCdtrAcct();
                put(map, "counterpartyIban", counterpartyAccount == null ? null : iban(counterpartyAccount.getId()));
            }
            RemittanceInformation16 remittance = transaction.getRmtInf();
            if (remittance != null) {
                if (!remittance.getUstrd().isEmpty()) {
                    put(map, "remittanceInfo", String.join(" ", remittance.getUstrd()));
                }
                for (StructuredRemittanceInformation16 structured : remittance.getStrd()) {
                    if (structured.getCdtrRefInf() != null
                            && structured.getCdtrRefInf().getRef() != null) {
                        put(map, "creditorReference", structured.getCdtrRefInf().getRef());
                        break;
                    }
                }
            }
            put(map, "additionalInfo", transaction.getAddtlTxInf());
        }
        if (!map.containsKey("additionalInfo")) {
            put(map, "additionalInfo", entry.getAddtlNtryInf());
        }
        return map;
    }

    /**
     * The amount of one transaction: its own amount, else its transaction amount detail, else the amount of the entry
     * when the entry holds at most one transaction.
     */
    private static ActiveOrHistoricCurrencyAndAmount amount(
            ReportEntry10 entry, EntryTransaction10 transaction, int transactionCount) {
        if (transaction != null) {
            if (transaction.getAmt() != null) {
                return transaction.getAmt();
            }
            if (transaction.getAmtDtls() != null) {
                AmountAndCurrencyExchangeDetails3 details =
                        transaction.getAmtDtls().getTxAmt();
                if (details != null && details.getAmt() != null) {
                    return details.getAmt();
                }
            }
        }
        return transactionCount <= 1 ? entry.getAmt() : null;
    }

    private static String date(DateAndDateTime2Choice choice) {
        if (choice == null) {
            return null;
        }
        if (choice.getDt() != null) {
            return choice.getDt().toString();
        }
        return choice.getDtTm() == null ? null : choice.getDtTm().toLocalDate().toString();
    }

    private static String partyName(Party40Choice party) {
        return party == null || party.getPty() == null ? null : party.getPty().getNm();
    }

    private static String iban(com.prowidesoftware.swift.model.mx.dic.AccountIdentification4Choice id) {
        return id == null ? null : id.getIBAN();
    }

    private static void put(Map<String, Object> map, String key, Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }
}
