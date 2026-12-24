/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.AllowanceCharge;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Line;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Party;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Payment;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Totals;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.VatBreakdown;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Converts between the {@link EInvoice} model and the maps of process variables. {@link #toMap} writes what a document
 * holds (a key whose value the document lacks is absent). {@link #fromMap} reads the input of {@code CREATE_XML} and
 * {@code CREATE_PDF} strictly: an unknown key, a value of the wrong type, a {@code double} or {@code float} amount
 * (binary floating point cannot hold money) and a date that is not {@code yyyy-MM-dd} or a {@link LocalDate} are
 * errors that name the key and never quote the value. Stateless and thread-safe.
 */
public final class InvoiceMapper {

    private static final Set<String> INVOICE_KEYS = Set.of(
            "number",
            "issueDate",
            "dueDate",
            "deliveryDate",
            "typeCode",
            "currency",
            "buyerReference",
            "note",
            "paymentTerms",
            "seller",
            "buyer",
            "payment",
            "lines");
    private static final Set<String> PARTY_KEYS = Set.of(
            "name",
            "street",
            "additionalStreet",
            "postalCode",
            "city",
            "country",
            "vatId",
            "taxNumber",
            "legalId",
            "endpointId",
            "endpointScheme",
            "contactName",
            "contactPhone",
            "contactEmail");
    private static final Set<String> PAYMENT_KEYS = Set.of("meansCode", "iban", "bic", "accountName");
    private static final Set<String> LINE_KEYS =
            Set.of("id", "name", "description", "quantity", "unit", "unitPrice", "vatCategory", "vatRate");
    private static final Set<String> DERIVED_KEYS =
            Set.of("totals", "vatBreakdown", "allowancesCharges", "guidelineId", "syntax", "profile");

    /** The most digits (and the largest exponent) accepted in an amount, a price, a quantity or a rate. */
    private static final int MAX_DIGITS = 40;

    private InvoiceMapper() {}

    // ---------------------------------------------------------------- model to map

    /** The invoice as nested maps for a process variable; a key whose value the invoice lacks is absent. */
    public static Map<String, Object> toMap(EInvoice invoice) {
        Map<String, Object> map = new LinkedHashMap<>();
        put(map, "guidelineId", invoice.guidelineId());
        put(map, "number", invoice.number());
        put(map, "typeCode", invoice.typeCode());
        put(
                map,
                "issueDate",
                invoice.issueDate() == null ? null : invoice.issueDate().toString());
        put(map, "dueDate", invoice.dueDate() == null ? null : invoice.dueDate().toString());
        put(
                map,
                "deliveryDate",
                invoice.deliveryDate() == null ? null : invoice.deliveryDate().toString());
        put(map, "currency", invoice.currency());
        put(map, "buyerReference", invoice.buyerReference());
        put(map, "note", invoice.note());
        put(map, "paymentTerms", invoice.paymentTerms());
        put(map, "seller", party(invoice.seller()));
        put(map, "buyer", party(invoice.buyer()));
        if (invoice.payment() != null) {
            Payment payment = invoice.payment();
            Map<String, Object> p = new LinkedHashMap<>();
            put(p, "meansCode", payment.meansCode());
            put(p, "iban", payment.iban());
            put(p, "bic", payment.bic());
            put(p, "accountName", payment.accountName());
            map.put("payment", p);
        }
        List<Object> lines = new ArrayList<>();
        for (Line line : invoice.lines()) {
            Map<String, Object> l = new LinkedHashMap<>();
            put(l, "id", line.id());
            put(l, "name", line.name());
            put(l, "description", line.description());
            put(l, "quantity", line.quantity());
            put(l, "unit", line.unitCode());
            put(l, "unitPrice", line.unitPrice());
            put(l, "lineTotal", line.lineTotal());
            put(l, "vatCategory", line.vatCategory());
            put(l, "vatRate", line.vatRate());
            lines.add(l);
        }
        map.put("lines", lines);
        if (!invoice.allowancesCharges().isEmpty()) {
            List<Object> items = new ArrayList<>();
            for (AllowanceCharge item : invoice.allowancesCharges()) {
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("charge", item.charge());
                put(a, "amount", item.amount());
                put(a, "reason", item.reason());
                put(a, "vatCategory", item.vatCategory());
                put(a, "vatRate", item.vatRate());
                items.add(a);
            }
            map.put("allowancesCharges", items);
        }
        List<Object> breakdown = new ArrayList<>();
        for (VatBreakdown vat : invoice.vatBreakdown()) {
            Map<String, Object> v = new LinkedHashMap<>();
            put(v, "category", vat.category());
            put(v, "rate", vat.rate());
            put(v, "basisAmount", vat.basisAmount());
            put(v, "taxAmount", vat.taxAmount());
            put(v, "exemptionReason", vat.exemptionReason());
            put(v, "exemptionReasonCode", vat.exemptionReasonCode());
            breakdown.add(v);
        }
        map.put("vatBreakdown", breakdown);
        if (invoice.totals() != null) {
            map.put("totals", totals(invoice.totals()));
        }
        return map;
    }

    static Map<String, Object> totals(Totals totals) {
        Map<String, Object> t = new LinkedHashMap<>();
        put(t, "lineTotal", totals.lineTotal());
        put(t, "allowanceTotal", totals.allowanceTotal());
        put(t, "chargeTotal", totals.chargeTotal());
        put(t, "taxBasisTotal", totals.taxBasisTotal());
        put(t, "taxTotal", totals.taxTotal());
        put(t, "grandTotal", totals.grandTotal());
        put(t, "prepaid", totals.prepaid());
        put(t, "rounding", totals.rounding());
        put(t, "duePayable", totals.duePayable());
        return t;
    }

    private static Map<String, Object> party(Party party) {
        if (party == null) {
            return null;
        }
        Map<String, Object> p = new LinkedHashMap<>();
        put(p, "name", party.name());
        put(p, "street", party.street());
        put(p, "additionalStreet", party.additionalStreet());
        put(p, "postalCode", party.postalCode());
        put(p, "city", party.city());
        put(p, "country", party.country());
        put(p, "vatId", party.vatId());
        put(p, "taxNumber", party.taxNumber());
        put(p, "legalId", party.legalId());
        put(p, "endpointId", party.endpointId());
        put(p, "endpointScheme", party.endpointScheme());
        put(p, "contactName", party.contactName());
        put(p, "contactPhone", party.contactPhone());
        put(p, "contactEmail", party.contactEmail());
        return p;
    }

    private static void put(Map<String, Object> map, String key, Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    // ---------------------------------------------------------------- map to model

    /**
     * Reads the input of a create operation.
     *
     * @param input the {@code invoice} parameter
     * @param maxLines the most lines accepted
     * @return the invoice with no specification identifier, line totals, VAT breakdown or totals: the writer computes them
     * @throws EInvoiceOperationException for an unknown key or a value of the wrong type
     * @throws EInvoiceDataException for a missing mandatory value
     */
    static EInvoice fromMap(Object input, int maxLines) {
        Map<String, Object> map = map(input, "invoice");
        reject(map, INVOICE_KEYS, "invoice");
        List<Object> lineInputs = list(map.get("lines"), "invoice.lines");
        if (lineInputs == null || lineInputs.isEmpty()) {
            throw new EInvoiceDataException("'invoice.lines' needs at least one line");
        }
        if (lineInputs.size() > maxLines) {
            throw new EInvoiceDataException(
                    "'invoice.lines' has more lines than the limit of %d (maxLines)".formatted(maxLines));
        }
        List<Line> lines = new ArrayList<>();
        int index = 0;
        for (Object lineInput : lineInputs) {
            index++;
            String at = "invoice.lines[" + index + "]";
            Map<String, Object> line = map(lineInput, at);
            reject(line, LINE_KEYS, at);
            String id = string(line, "id", at);
            lines.add(new Line(
                    id == null ? Integer.toString(index) : id,
                    requireString(line, "name", at),
                    string(line, "description", at),
                    require(decimal(line, "quantity", at), "quantity", at),
                    stringOr(line, "unit", at, "C62"),
                    require(decimal(line, "unitPrice", at), "unitPrice", at),
                    null,
                    stringOr(line, "vatCategory", at, "S"),
                    require(decimal(line, "vatRate", at), "vatRate", at)));
        }
        String currency = requireString(map, "currency", "invoice");
        try {
            if (!currency.equals(currency.toUpperCase(Locale.ROOT)) || Currency.getInstance(currency) == null) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new EInvoiceDataException("'invoice.currency' is not an ISO 4217 currency code");
        }
        Map<String, Object> paymentInput = optionalMap(map, "payment", "invoice");
        Payment payment = null;
        if (paymentInput != null) {
            reject(paymentInput, PAYMENT_KEYS, "invoice.payment");
            payment = new Payment(
                    stringOr(paymentInput, "meansCode", "invoice.payment", "58"),
                    requireString(paymentInput, "iban", "invoice.payment"),
                    string(paymentInput, "bic", "invoice.payment"),
                    string(paymentInput, "accountName", "invoice.payment"));
        }
        return new EInvoice(
                null,
                requireString(map, "number", "invoice"),
                stringOr(map, "typeCode", "invoice", "380"),
                require(date(map, "issueDate", "invoice"), "issueDate", "invoice"),
                date(map, "dueDate", "invoice"),
                date(map, "deliveryDate", "invoice"),
                currency,
                string(map, "buyerReference", "invoice"),
                string(map, "note", "invoice"),
                string(map, "paymentTerms", "invoice"),
                party(optionalMap(map, "seller", "invoice"), "invoice.seller"),
                party(optionalMap(map, "buyer", "invoice"), "invoice.buyer"),
                payment,
                lines,
                List.of(),
                List.of(),
                null);
    }

    private static Party party(Map<String, Object> map, String at) {
        if (map == null) {
            throw new EInvoiceDataException("'%s' is required".formatted(at));
        }
        reject(map, PARTY_KEYS, at);
        String country = requireString(map, "country", at);
        if (country.length() != 2 || !country.equals(country.toUpperCase(Locale.ROOT))) {
            throw new EInvoiceDataException("'%s.country' must be an ISO 3166-1 alpha-2 code".formatted(at));
        }
        String endpoint = string(map, "endpointId", at);
        String scheme = string(map, "endpointScheme", at);
        if (endpoint == null && scheme != null) {
            throw new EInvoiceOperationException("'%s.endpointScheme' needs '%s.endpointId'".formatted(at, at));
        }
        return new Party(
                requireString(map, "name", at),
                string(map, "street", at),
                string(map, "additionalStreet", at),
                string(map, "postalCode", at),
                string(map, "city", at),
                country,
                string(map, "vatId", at),
                string(map, "taxNumber", at),
                string(map, "legalId", at),
                endpoint,
                endpoint == null ? null : (scheme == null ? "EM" : scheme),
                string(map, "contactName", at),
                string(map, "contactPhone", at),
                string(map, "contactEmail", at));
    }

    // ---------------------------------------------------------------- typed access

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value, String at) {
        if (value == null) {
            throw new EInvoiceOperationException("'%s' is required: pass a map".formatted(at));
        }
        if (!(value instanceof Map<?, ?> raw)) {
            throw new EInvoiceOperationException(
                    "'%s' must be a map, got %s".formatted(at, value.getClass().getName()));
        }
        for (Object key : raw.keySet()) {
            if (!(key instanceof String)) {
                throw new EInvoiceOperationException("'%s' has a key that is not a string".formatted(at));
            }
        }
        return (Map<String, Object>) raw;
    }

    private static Map<String, Object> optionalMap(Map<String, Object> parent, String key, String at) {
        Object value = parent.get(key);
        return value == null ? null : map(value, at + "." + key);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value, String at) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> list)) {
            throw new EInvoiceOperationException(
                    "'%s' must be a list, got %s".formatted(at, value.getClass().getName()));
        }
        return (List<Object>) list;
    }

    private static void reject(Map<String, Object> map, Set<String> allowed, String at) {
        for (String key : map.keySet()) {
            if (DERIVED_KEYS.contains(key) && at.equals("invoice")) {
                throw new EInvoiceOperationException(
                        "'%s.%s' is derived from the document and cannot be given to a create operation; remove it"
                                .formatted(at, EInvoiceOperationException.name(key)));
            }
            if (!allowed.contains(key)) {
                throw new EInvoiceOperationException("Unknown key '%s.%s'; known: %s"
                        .formatted(
                                at,
                                EInvoiceOperationException.name(key),
                                allowed.stream().sorted().toList()));
            }
        }
    }

    private static String string(Map<String, Object> map, String key, String at) {
        Object value = map.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof CharSequence text)) {
            throw new EInvoiceOperationException("'%s.%s' must be a string, got %s"
                    .formatted(at, key, value.getClass().getName()));
        }
        String stripped = text.toString().strip();
        if (stripped.isEmpty()) {
            throw new EInvoiceDataException("'%s.%s' must not be blank".formatted(at, key));
        }
        for (int i = 0; i < stripped.length(); ) {
            int codePoint = stripped.codePointAt(i);
            i += Character.charCount(codePoint);
            if (!xmlCharacter(codePoint)) {
                throw new EInvoiceDataException("'%s.%s' contains a character that XML cannot hold".formatted(at, key));
            }
        }
        return stripped;
    }

    /** The characters of XML 1.0: tab, line feed, carriage return and everything from space except surrogates and U+FFFE, U+FFFF. */
    private static boolean xmlCharacter(int c) {
        return c == 0x9
                || c == 0xA
                || c == 0xD
                || (c >= 0x20 && c <= 0xD7FF)
                || (c >= 0xE000 && c <= 0xFFFD)
                || (c >= 0x10000 && c <= 0x10FFFF);
    }

    private static String requireString(Map<String, Object> map, String key, String at) {
        String value = string(map, key, at);
        if (value == null) {
            throw new EInvoiceDataException("'%s.%s' is required".formatted(at, key));
        }
        return value;
    }

    private static String stringOr(Map<String, Object> map, String key, String at, String fallback) {
        String value = string(map, key, at);
        return value == null ? fallback : value;
    }

    private static <T> T require(T value, String key, String at) {
        if (value == null) {
            throw new EInvoiceDataException("'%s.%s' is required".formatted(at, key));
        }
        return value;
    }

    private static BigDecimal decimal(Map<String, Object> map, String key, String at) {
        Object value = map.get(key);
        if (value == null) {
            return null;
        }
        BigDecimal result;
        if (value instanceof BigDecimal decimal) {
            result = decimal;
        } else if (value instanceof BigInteger integer) {
            result = new BigDecimal(integer);
        } else if (value instanceof Integer
                || value instanceof Long
                || value instanceof Short
                || value instanceof Byte) {
            result = BigDecimal.valueOf(((Number) value).longValue());
        } else if (value instanceof Double || value instanceof Float) {
            throw new EInvoiceOperationException(
                    "'%s.%s' is a binary floating point number, which cannot hold an amount exactly: pass a BigDecimal, an integer or a string such as \"19.99\""
                            .formatted(at, key));
        } else if (value instanceof CharSequence text) {
            try {
                result = new BigDecimal(text.toString().strip());
            } catch (NumberFormatException e) {
                throw new EInvoiceDataException("'%s.%s' is not a number".formatted(at, key));
            }
        } else {
            throw new EInvoiceOperationException("'%s.%s' must be a number or a numeric string, got %s"
                    .formatted(at, key, value.getClass().getName()));
        }
        if (result.precision() > MAX_DIGITS || Math.abs(result.scale()) > MAX_DIGITS) {
            throw new EInvoiceDataException(
                    "'%s.%s' has more than %d digits or an extreme exponent".formatted(at, key, MAX_DIGITS));
        }
        return result;
    }

    private static LocalDate date(Map<String, Object> map, String key, String at) {
        Object value = map.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof CharSequence text) {
            try {
                return LocalDate.parse(text.toString().strip());
            } catch (DateTimeParseException e) {
                throw new EInvoiceDataException("'%s.%s' is not a date in the form yyyy-MM-dd".formatted(at, key));
            }
        }
        throw new EInvoiceOperationException(
                "'%s.%s' must be a LocalDate or a string yyyy-MM-dd (a java.util.Date depends on the time zone), got %s"
                        .formatted(at, key, value.getClass().getName()));
    }
}
