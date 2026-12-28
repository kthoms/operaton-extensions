/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import com.prowidesoftware.swift.model.mx.AbstractMX;
import com.prowidesoftware.swift.model.mx.MxWriteConfiguration;
import com.prowidesoftware.swift.model.mx.dic.AccountIdentification4Choice;
import com.prowidesoftware.swift.model.mx.dic.ActiveOrHistoricCurrencyAndAmount;
import com.prowidesoftware.swift.model.mx.dic.BranchAndFinancialInstitutionIdentification6;
import com.prowidesoftware.swift.model.mx.dic.CashAccount38;
import com.prowidesoftware.swift.model.mx.dic.FinancialInstitutionIdentification18;
import com.prowidesoftware.swift.model.mx.dic.GenericFinancialIdentification1;
import com.prowidesoftware.swift.model.mx.dic.PartyIdentification135;
import com.prowidesoftware.swift.model.mx.dic.RemittanceInformation16;
import com.prowidesoftware.swift.model.mx.dic.ServiceLevel8Choice;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.regex.Pattern;

/** What the generators of pain.001 and pain.008 have in common: SEPA building blocks and the marshalling. */
final class PaymentFiles {

    /** The EPC identifier of a SEPA message without a BIC. */
    static final String NOT_PROVIDED = "NOTPROVIDED";

    static final String CURRENCY = "EUR";

    private static final Pattern SEPA_CREDITOR_ID =
            Pattern.compile("[A-Z]{2}[0-9]{2}[A-Za-z0-9]{3}[A-Za-z0-9+?/:().,'-]{1,28}");

    private PaymentFiles() {}

    static PartyIdentification135 party(String name) {
        return new PartyIdentification135().setNm(name);
    }

    static CashAccount38 account(String iban) {
        return new CashAccount38().setId(new AccountIdentification4Choice().setIBAN(iban));
    }

    /** The agent of an account: its BIC, or the EPC placeholder {@code NOTPROVIDED} when only the IBAN is known. */
    static BranchAndFinancialInstitutionIdentification6 agent(String bic) {
        FinancialInstitutionIdentification18 institution = new FinancialInstitutionIdentification18();
        if (bic != null) {
            institution.setBICFI(bic);
        } else {
            institution.setOthr(new GenericFinancialIdentification1().setId(NOT_PROVIDED));
        }
        return new BranchAndFinancialInstitutionIdentification6().setFinInstnId(institution);
    }

    static ServiceLevel8Choice sepa() {
        return new ServiceLevel8Choice().setCd("SEPA");
    }

    static ActiveOrHistoricCurrencyAndAmount euro(BigDecimal amount) {
        return new ActiveOrHistoricCurrencyAndAmount().setValue(amount).setCcy(CURRENCY);
    }

    static RemittanceInformation16 remittance(String text) {
        return text == null ? null : new RemittanceInformation16().addUstrd(text);
    }

    /** The currency of a payment must be EUR when given: SEPA has no other. */
    static void requireEuro(Map<?, ?> payment, String path) {
        Object currency = payment.get("currency");
        if (currency != null
                && !CURRENCY.equals(String.valueOf(currency).strip().toUpperCase(java.util.Locale.ROOT))) {
            throw new Iso20022DataException("%s.currency must be EUR: SEPA files carry euro only".formatted(path));
        }
    }

    /** The creation time of the message: the given date-time as UTC, else now by the clock; whole seconds. */
    static OffsetDateTime creation(Object given, Clock clock) {
        java.time.LocalDateTime local = Fields.optionalDateTime(given, "creationDateTime");
        OffsetDateTime time = local != null
                ? local.atOffset(ZoneOffset.UTC)
                : OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
        return time.truncatedTo(ChronoUnit.SECONDS);
    }

    /**
     * Checks a SEPA creditor identifier: country, two check digits, the three-character business code and the national
     * part; the check digits are the ISO 7064 mod 97-10 digits over the national part, the country and 00.
     */
    static String creditorId(Map<?, ?> map, String key, String path) {
        Object value = map.get(key);
        String fieldPath = Fields.path(path, key);
        if (value == null) {
            throw new Iso20022DataException("%s is required".formatted(fieldPath));
        }
        if (!(value instanceof CharSequence text)) {
            throw new Iso20022DataException("%s must be a string".formatted(fieldPath));
        }
        String id = text.toString().replaceAll("\\s", "").toUpperCase(java.util.Locale.ROOT);
        if (id.length() > 35 || !SEPA_CREDITOR_ID.matcher(id).matches()) {
            throw new Iso20022DataException("%s is not a SEPA creditor identifier".formatted(fieldPath));
        }
        String national = id.substring(7);
        String check = national.replaceAll("[^A-Z0-9]", "") + id.substring(0, 2) + id.substring(2, 4);
        if (Iban.mod97(check) != 1) {
            throw new Iso20022DataException("%s has invalid check digits".formatted(fieldPath));
        }
        return id;
    }

    /** Marshals a message to UTF-8 XML with a declaration. */
    static byte[] marshal(AbstractMX message, long maxBytes) {
        MxWriteConfiguration configuration = new MxWriteConfiguration();
        configuration.includeXMLDeclaration = true;
        configuration.indent = "  ";
        configuration.useCategoryAsDocumentPrefix = false;
        configuration.documentPrefix = null;
        String xml;
        try {
            xml = message.message(configuration);
        } catch (RuntimeException e) {
            throw Iso20022DataException.libraryFailure("The message cannot be written", e);
        }
        if (xml == null || xml.isBlank()) {
            throw new Iso20022OperationException("The message model produced no XML");
        }
        byte[] bytes = xml.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maxBytes) {
            throw new Iso20022DataException(
                    "The generated message is larger than the limit of %d bytes (maxDocumentBytes)"
                            .formatted(maxBytes));
        }
        return bytes;
    }
}
