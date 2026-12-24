/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.AllowanceCharge;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Line;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Party;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Totals;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.VatBreakdown;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The business rules of EN 16931 that can be checked on the semantic model, and the mandatory fields of XRechnung. This
 * is a subset of the Schematron rule set of the standard, written in Java on {@link BigDecimal} arithmetic: the
 * mandatory fields (BR-01 to BR-27), the arithmetic of the totals (BR-CO-10 to BR-CO-17), the decimals of amounts
 * (BR-DEC), the consistency of the VAT breakdown per category (BR-S, BR-Z, BR-E, BR-AE, BR-IC, BR-G, BR-O) and, for the
 * XRechnung profile, BR-DE-1 to BR-DE-9, BR-DE-15, BR-DE-17 and BR-DE-23. It does not check code lists beyond ISO 4217
 * and ISO 3166, nor the syntax binding (the XML schema) of a document. A document that passes is not certified: the
 * README names the official validators to use for that. Stateless and thread-safe.
 */
final class InvoiceRules {

    private static final Pattern VAT_PREFIX = Pattern.compile("^[A-Z]{2}.*");
    private static final Set<String> COUNTRIES = countries();
    private static final Set<String> XRECHNUNG_TYPE_CODES =
            Set.of("326", "380", "381", "384", "389", "875", "876", "877");

    /** VAT category to the suffix of its rule identifiers (BR-S-05, BR-IC-05 for category K, ...). */
    private static final Map<String, String> CATEGORY_RULE =
            Map.of("S", "S", "Z", "Z", "E", "E", "AE", "AE", "K", "IC", "G", "G", "O", "O");

    private static Set<String> countries() {
        Set<String> codes = new java.util.HashSet<>(Set.of(Locale.getISOCountries()));
        // codes EN 16931 adds to ISO 3166-1: Northern Ireland and Kosovo
        codes.add("XI");
        codes.add("1A");
        return Set.copyOf(codes);
    }

    private InvoiceRules() {}

    /**
     * Checks an invoice.
     *
     * @return the findings in the order of the rules; empty for an invoice that passes every rule
     */
    static List<Finding> check(EInvoice invoice, Profile profile) {
        Checks c = new Checks(invoice, profile);
        c.run();
        return c.findings;
    }

    private static final class Checks {
        final EInvoice inv;
        final Profile profile;
        final List<Finding> findings = new ArrayList<>();

        Checks(EInvoice inv, Profile profile) {
            this.inv = inv;
            this.profile = profile;
        }

        void error(String rule, String location, String message) {
            findings.add(new Finding(Finding.ERROR, rule, location, message));
        }

        void warning(String rule, String location, String message) {
            findings.add(new Finding(Finding.WARNING, rule, location, message));
        }

        void require(Object value, String rule, String location, String message) {
            boolean missing = value == null || (value instanceof String text && text.isBlank());
            if (missing) {
                error(rule, location, message);
            }
        }

        void run() {
            profileNotes();
            header();
            parties();
            if (profile.hasLines() || profile == Profile.UNKNOWN) {
                lines();
            }
            totals();
            if (profile.hasLines() || profile == Profile.UNKNOWN) {
                vat();
            }
            decimals();
            if (profile == Profile.XRECHNUNG) {
                xrechnung();
            }
        }

        void profileNotes() {
            if (profile == Profile.MINIMUM || profile == Profile.BASIC_WL) {
                warning(
                        "PROFILE-1",
                        "BT-24",
                        "The profile " + profile + " carries no invoice lines and is not EN 16931 conformant: "
                                + "the line and VAT breakdown rules were not checked");
            } else if (profile == Profile.UNKNOWN) {
                warning(
                        "PROFILE-1",
                        "BT-24",
                        "The specification identifier is not one of MINIMUM, BASIC WL, BASIC, EN 16931, EXTENDED "
                                + "or XRECHNUNG: the EN 16931 core rules were checked, profile specific rules were not");
            }
        }

        void header() {
            require(inv.guidelineId(), "BR-01", "BT-24", "The invoice has no specification identifier");
            require(inv.number(), "BR-02", "BT-1", "The invoice has no invoice number");
            require(inv.issueDate(), "BR-03", "BT-2", "The invoice has no issue date");
            require(inv.typeCode(), "BR-04", "BT-3", "The invoice has no invoice type code");
            require(inv.currency(), "BR-05", "BT-5", "The invoice has no currency code");
            if (inv.currency() != null && !validCurrency(inv.currency())) {
                error("BR-CL-04", "BT-5", "The currency code is not an ISO 4217 code");
            }
        }

        boolean validCurrency(String code) {
            try {
                return code.equals(code.toUpperCase(Locale.ROOT)) && Currency.getInstance(code) != null;
            } catch (IllegalArgumentException e) {
                return false;
            }
        }

        void parties() {
            party(inv.seller(), "seller", "BT-27", "BR-06", "BR-08", "BR-09", "BT-40", "BT-31");
            party(inv.buyer(), "buyer", "BT-44", "BR-07", "BR-10", "BR-11", "BT-55", "BT-48");
            Party seller = inv.seller();
            if (seller == null || (blank(seller.legalId()) && blank(seller.vatId()))) {
                error(
                        "BR-CO-26",
                        "BT-30",
                        "The seller has neither a legal registration identifier nor a VAT identifier");
            }
        }

        void party(
                Party p,
                String role,
                String nameBt,
                String nameRule,
                String addressRule,
                String countryRule,
                String countryBt,
                String vatBt) {
            if (p == null) {
                error(nameRule, nameBt, "The invoice has no " + role);
                error(
                        addressRule,
                        "BG-" + (role.equals("seller") ? "5" : "8"),
                        "The invoice has no " + role + " postal address");
                return;
            }
            require(p.name(), nameRule, nameBt, "The " + role + " has no name");
            boolean hasAddress =
                    !blank(p.street()) || !blank(p.city()) || !blank(p.postalCode()) || !blank(p.country());
            if (!hasAddress) {
                error(
                        addressRule,
                        "BG-" + (role.equals("seller") ? "5" : "8"),
                        "The " + role + " has no postal address");
            }
            if (blank(p.country())) {
                error(countryRule, countryBt, "The " + role + " postal address has no country code");
            } else if (!COUNTRIES.contains(p.country())) {
                error("BR-CL-14", countryBt, "The " + role + " country code is not an ISO 3166-1 alpha-2 code");
            }
            if (!blank(p.vatId()) && !VAT_PREFIX.matcher(p.vatId()).matches()) {
                error("BR-CO-09", vatBt, "The " + role + " VAT identifier does not start with a country code");
            }
        }

        static boolean blank(String text) {
            return text == null || text.isBlank();
        }

        void lines() {
            if (profile.hasLines() && inv.lines().isEmpty()) {
                error("BR-16", "BG-25", "The invoice has no invoice line");
            }
            int index = 0;
            for (Line line : inv.lines()) {
                index++;
                String at = "lines[" + index + "]";
                require(line.id(), "BR-21", at + "/BT-126", "The invoice line has no identifier");
                require(line.quantity(), "BR-22", at + "/BT-129", "The invoice line has no quantity");
                require(line.unitCode(), "BR-23", at + "/BT-130", "The invoice line has no unit of measure");
                require(line.lineTotal(), "BR-24", at + "/BT-131", "The invoice line has no net amount");
                require(line.name(), "BR-25", at + "/BT-153", "The invoice line has no item name");
                require(line.unitPrice(), "BR-26", at + "/BT-146", "The invoice line has no item net price");
                if (line.unitPrice() != null && line.unitPrice().signum() < 0) {
                    error("BR-27", at + "/BT-146", "The item net price is negative");
                }
                require(line.vatCategory(), "BR-CO-04", at + "/BT-151", "The invoice line has no VAT category code");
                // Map.of refuses a null key: a line without a category is BR-CO-04 above, not a crash
                String rule = line.vatCategory() == null ? null : CATEGORY_RULE.get(line.vatCategory());
                if (rule != null && line.vatRate() != null) {
                    boolean standard = "S".equals(line.vatCategory());
                    if (standard && line.vatRate().signum() <= 0) {
                        error(
                                "BR-S-05",
                                at + "/BT-152",
                                "The VAT rate of a line with the category S must be greater than 0");
                    }
                    if (!standard && line.vatRate().signum() != 0) {
                        error(
                                "BR-" + rule + "-05",
                                at + "/BT-152",
                                "The VAT rate of a line with the category " + line.vatCategory() + " must be 0");
                    }
                } else if (rule != null && line.vatRate() == null && !"S".equals(line.vatCategory())) {
                    error(
                            "BR-" + rule + "-05",
                            at + "/BT-152",
                            "The line has the VAT category " + line.vatCategory() + " but no rate");
                }
            }
        }

        void totals() {
            Totals t = inv.totals();
            if (t == null) {
                error("BR-12", "BT-106", "The invoice has no document totals");
                error("BR-13", "BT-109", "The invoice has no invoice total amount without VAT");
                error("BR-14", "BT-112", "The invoice has no invoice total amount with VAT");
                error("BR-15", "BT-115", "The invoice has no amount due for payment");
                return;
            }
            require(t.lineTotal(), "BR-12", "BT-106", "The invoice has no sum of invoice line net amounts");
            require(t.taxBasisTotal(), "BR-13", "BT-109", "The invoice has no invoice total amount without VAT");
            require(t.grandTotal(), "BR-14", "BT-112", "The invoice has no invoice total amount with VAT");
            require(t.duePayable(), "BR-15", "BT-115", "The invoice has no amount due for payment");

            if (profile.hasLines() || profile == Profile.UNKNOWN) {
                BigDecimal sumLines = BigDecimal.ZERO;
                for (Line line : inv.lines()) {
                    if (line.lineTotal() != null) {
                        sumLines = sumLines.add(line.lineTotal());
                    }
                }
                if (t.lineTotal() != null && sumLines.compareTo(t.lineTotal()) != 0) {
                    error(
                            "BR-CO-10",
                            "BT-106",
                            "The sum of invoice line net amounts does not equal the sum of the invoice line net amounts of the lines");
                }
            }
            BigDecimal allowances = sum(inv.allowancesCharges(), false);
            BigDecimal charges = sum(inv.allowancesCharges(), true);
            if (!inv.allowancesCharges().isEmpty() || t.allowanceTotal() != null) {
                if (allowances.compareTo(zero(t.allowanceTotal())) != 0) {
                    error(
                            "BR-CO-11",
                            "BT-107",
                            "The sum of document level allowances does not equal the allowances of the document");
                }
            }
            if (!inv.allowancesCharges().isEmpty() || t.chargeTotal() != null) {
                if (charges.compareTo(zero(t.chargeTotal())) != 0) {
                    error(
                            "BR-CO-12",
                            "BT-108",
                            "The sum of document level charges does not equal the charges of the document");
                }
            }
            if (t.lineTotal() != null && t.taxBasisTotal() != null) {
                BigDecimal expected =
                        t.lineTotal().subtract(zero(t.allowanceTotal())).add(zero(t.chargeTotal()));
                if (expected.compareTo(t.taxBasisTotal()) != 0) {
                    error(
                            "BR-CO-13",
                            "BT-109",
                            "The invoice total amount without VAT is not the sum of line net amounts minus allowances plus charges");
                }
            }
            if (!inv.vatBreakdown().isEmpty() || t.taxTotal() != null) {
                BigDecimal sumTax = BigDecimal.ZERO;
                for (VatBreakdown vat : inv.vatBreakdown()) {
                    sumTax = sumTax.add(zero(vat.taxAmount()));
                }
                if (sumTax.compareTo(zero(t.taxTotal())) != 0) {
                    error(
                            "BR-CO-14",
                            "BT-110",
                            "The invoice total VAT amount is not the sum of the VAT category tax amounts");
                }
            }
            if (t.taxBasisTotal() != null && t.grandTotal() != null) {
                BigDecimal expected = t.taxBasisTotal().add(zero(t.taxTotal()));
                if (expected.compareTo(t.grandTotal()) != 0) {
                    error(
                            "BR-CO-15",
                            "BT-112",
                            "The invoice total amount with VAT is not the total without VAT plus the total VAT");
                }
            }
            if (t.grandTotal() != null && t.duePayable() != null) {
                BigDecimal expected = t.grandTotal().subtract(zero(t.prepaid())).add(zero(t.rounding()));
                if (expected.compareTo(t.duePayable()) != 0) {
                    error(
                            "BR-CO-16",
                            "BT-115",
                            "The amount due for payment is not the total with VAT minus the paid amount plus the rounding amount");
                }
            }
            if (t.duePayable() != null
                    && t.duePayable().signum() > 0
                    && inv.dueDate() == null
                    && blank(inv.paymentTerms())) {
                error(
                        "BR-CO-25",
                        "BT-9",
                        "The amount due is positive but the invoice has neither a payment due date nor payment terms");
            }
        }

        static BigDecimal sum(List<AllowanceCharge> items, boolean charge) {
            BigDecimal sum = BigDecimal.ZERO;
            for (AllowanceCharge item : items) {
                if (item.charge() == charge && item.amount() != null) {
                    sum = sum.add(item.amount());
                }
            }
            return sum;
        }

        static BigDecimal zero(BigDecimal value) {
            return value == null ? BigDecimal.ZERO : value;
        }

        void vat() {
            if (profile.hasLines() && inv.vatBreakdown().isEmpty()) {
                error("BR-CO-18", "BG-23", "The invoice has no VAT breakdown");
            }
            // every (category, rate) of the lines and the document level allowances and charges needs a breakdown line
            Map<String, BigDecimal> expectedBasis = new LinkedHashMap<>();
            for (Line line : inv.lines()) {
                if (line.vatCategory() != null && line.lineTotal() != null) {
                    expectedBasis.merge(key(line.vatCategory(), line.vatRate()), line.lineTotal(), BigDecimal::add);
                }
            }
            for (AllowanceCharge item : inv.allowancesCharges()) {
                if (item.vatCategory() != null && item.amount() != null) {
                    BigDecimal signed =
                            item.charge() ? item.amount() : item.amount().negate();
                    expectedBasis.merge(key(item.vatCategory(), item.vatRate()), signed, BigDecimal::add);
                }
            }
            Set<String> present = new java.util.HashSet<>();
            int breakdownIndex = 0;
            for (VatBreakdown vat : inv.vatBreakdown()) {
                breakdownIndex++;
                String category = vat.category();
                String rule = category == null ? null : CATEGORY_RULE.get(category);
                // the location is the position, never the category code or rate of the document: it would put a
                // value of the document, of any length, into the messages of the exception and the BPMN error
                String at = "vatBreakdown[" + breakdownIndex + "]";
                require(category, "BR-CO-18", at + "/BT-118", "A VAT breakdown line has no category code");
                require(vat.basisAmount(), "BR-45", at + "/BT-116", "A VAT breakdown line has no taxable amount");
                require(vat.taxAmount(), "BR-46", at + "/BT-117", "A VAT breakdown line has no tax amount");
                if (category == null) {
                    continue;
                }
                present.add(key(category, vat.rate()));
                if (vat.rate() == null && "S".equals(category)) {
                    error("BR-48", at + "/BT-119", "A VAT breakdown line with the category S has no rate");
                }
                if (vat.basisAmount() != null) {
                    BigDecimal expected = expectedBasis.get(key(category, vat.rate()));
                    if (rule != null && (expected == null || expected.compareTo(vat.basisAmount()) != 0)) {
                        error(
                                "BR-" + rule + "-08",
                                at + "/BT-116",
                                "The VAT category taxable amount is not the sum of the line net amounts of the category and rate, minus allowances plus charges");
                    }
                }
                if (vat.taxAmount() != null && vat.basisAmount() != null && vat.rate() != null) {
                    BigDecimal expected = vat.basisAmount()
                            .multiply(vat.rate())
                            .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
                    if (expected.compareTo(vat.taxAmount()) != 0) {
                        error(
                                "BR-CO-17",
                                at + "/BT-117",
                                "The VAT category tax amount is not the taxable amount times the rate, rounded to two decimals");
                    }
                }
                if (rule != null
                        && !"S".equals(category)
                        && vat.taxAmount() != null
                        && vat.taxAmount().signum() != 0) {
                    error(
                            "BR-" + rule + "-09",
                            at + "/BT-117",
                            "The VAT category tax amount of the category " + category + " must be 0");
                }
                if (rule != null
                        && Set.of("E", "AE", "K", "G", "O").contains(category)
                        && blank(vat.exemptionReason())
                        && blank(vat.exemptionReasonCode())) {
                    error(
                            "BR-" + rule + "-10",
                            at + "/BT-120",
                            "The VAT breakdown of the category " + category
                                    + " has neither an exemption reason text nor a code");
                }
            }
            for (String needed : expectedBasis.keySet()) {
                if (!present.contains(needed)) {
                    String category = needed.substring(0, needed.indexOf('|'));
                    String rule = CATEGORY_RULE.get(category);
                    // only a category of the closed set is named; any other is a value of the document
                    error(
                            rule == null ? "BR-CO-18" : "BR-" + rule + "-01",
                            "BG-23",
                            "The invoice uses the VAT category " + (rule == null ? "(unknown)" : category)
                                    + " but has no VAT breakdown for it and its rate");
                }
            }
        }

        static String key(String category, BigDecimal rate) {
            return category + "|"
                    + (rate == null ? "" : rate.stripTrailingZeros().toPlainString());
        }

        void decimals() {
            Totals t = inv.totals();
            if (t != null) {
                decimals(t.lineTotal(), "BR-DEC-09", "BT-106");
                decimals(t.allowanceTotal(), "BR-DEC-10", "BT-107");
                decimals(t.chargeTotal(), "BR-DEC-11", "BT-108");
                decimals(t.taxBasisTotal(), "BR-DEC-12", "BT-109");
                decimals(t.taxTotal(), "BR-DEC-13", "BT-110");
                decimals(t.grandTotal(), "BR-DEC-14", "BT-112");
                // BR-DEC-15 is BT-111, the VAT total in the accounting currency, which this connector does not read
                decimals(t.prepaid(), "BR-DEC-16", "BT-113");
                decimals(t.rounding(), "BR-DEC-17", "BT-114");
                decimals(t.duePayable(), "BR-DEC-18", "BT-115");
            }
            for (VatBreakdown vat : inv.vatBreakdown()) {
                decimals(vat.basisAmount(), "BR-DEC-19", "BT-116");
                decimals(vat.taxAmount(), "BR-DEC-20", "BT-117");
            }
            int index = 0;
            for (Line line : inv.lines()) {
                index++;
                decimals(line.lineTotal(), "BR-DEC-23", "lines[" + index + "]/BT-131");
            }
        }

        void decimals(BigDecimal amount, String rule, String location) {
            if (amount != null && amount.stripTrailingZeros().scale() > 2) {
                error(rule, location, "The amount has more than two decimals");
            }
        }

        void xrechnung() {
            Party seller = inv.seller();
            Party buyer = inv.buyer();
            if (seller != null) {
                require(seller.city(), "BR-DE-3", "BT-37", "XRechnung requires the seller city");
                require(seller.postalCode(), "BR-DE-4", "BT-38", "XRechnung requires the seller postal code");
                if (blank(seller.contactName()) && blank(seller.contactPhone()) && blank(seller.contactEmail())) {
                    error("BR-DE-2", "BG-6", "XRechnung requires the seller contact");
                }
                require(seller.contactName(), "BR-DE-5", "BT-41", "XRechnung requires the seller contact name");
                require(seller.contactPhone(), "BR-DE-6", "BT-42", "XRechnung requires the seller contact telephone");
                require(
                        seller.contactEmail(),
                        "BR-DE-7",
                        "BT-43",
                        "XRechnung requires the seller contact e-mail address");
                require(
                        seller.endpointId(),
                        "XRECHNUNG-BT-34",
                        "BT-34",
                        "XRechnung requires the seller electronic address");
            }
            if (buyer != null) {
                require(buyer.city(), "BR-DE-8", "BT-52", "XRechnung requires the buyer city");
                require(buyer.postalCode(), "BR-DE-9", "BT-53", "XRechnung requires the buyer postal code");
                require(
                        buyer.endpointId(),
                        "XRECHNUNG-BT-49",
                        "BT-49",
                        "XRechnung requires the buyer electronic address");
            }
            if (inv.payment() == null || blank(inv.payment().meansCode())) {
                error("BR-DE-1", "BG-16", "XRechnung requires payment instructions with a payment means type code");
            } else if (("30".equals(inv.payment().meansCode())
                            || "58".equals(inv.payment().meansCode()))
                    && blank(inv.payment().iban())) {
                error(
                        "BR-DE-23",
                        "BT-84",
                        "XRechnung requires the payment account identifier (IBAN) for a credit transfer");
            }
            require(inv.buyerReference(), "BR-DE-15", "BT-10", "XRechnung requires the buyer reference");
            if (inv.typeCode() != null && !XRECHNUNG_TYPE_CODES.contains(inv.typeCode())) {
                error("BR-DE-17", "BT-3", "The invoice type code is not one XRechnung allows");
            }
        }
    }

    /** Whether any finding is an error. */
    public static boolean hasErrors(List<Finding> findings) {
        return findings.stream().anyMatch(Finding::isError);
    }
}
