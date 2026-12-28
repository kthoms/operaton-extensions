/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.AllowanceCharge;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Line;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Party;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Payment;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Totals;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.VatBreakdown;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The class "a rule of the README's Validation scope is implemented": one row per rule identifier, each breaking a
 * valid XRechnung model in one place and expecting that identifier among the errors, so a rule that is documented
 * but dropped (or renamed) fails here. {@link #everyDocumentedRuleHasARow} reads the README so a rule added to the
 * list without a row fails too.
 */
class RuleCoverageTest {

    /** A mutable copy of the model, so that a row changes one field. */
    static final class Draft {
        String guideline = Profile.XRECHNUNG.guidelineId();
        String number = "RE-1";
        String typeCode = "380";
        LocalDate issueDate = LocalDate.of(2026, 3, 15);
        LocalDate dueDate = LocalDate.of(2026, 4, 14);
        String currency = "EUR";
        String buyerReference = "04011000-12345-34";
        String paymentTerms = null;
        Party seller = new Party(
                "Muster GmbH",
                "Weg 1",
                null,
                "50667",
                "Koeln",
                "DE",
                "DE123456789",
                null,
                "HRB 1",
                "billing@muster.example",
                "EM",
                "Erika",
                "+49 221 1",
                "e@muster.example");
        Party buyer = new Party(
                "Stadt",
                "Platz 2",
                null,
                "10115",
                "Berlin",
                "DE",
                null,
                null,
                null,
                "rechnung@stadt.example",
                "EM",
                null,
                null,
                null);
        Payment payment = new Payment("58", "DE02120300000000202051", null, null);
        List<Line> lines = new ArrayList<>(
                List.of(new Line("1", "Beratung", null, d("1"), "C62", d("100.00"), d("100.00"), "S", d("19"))));
        List<AllowanceCharge> allowancesCharges = new ArrayList<>();
        List<VatBreakdown> vat =
                new ArrayList<>(List.of(new VatBreakdown("S", d("19"), d("100.00"), d("19.00"), null, null)));
        Totals totals =
                new Totals(d("100.00"), null, null, d("100.00"), d("19.00"), d("119.00"), null, null, d("119.00"));

        EInvoice build() {
            return new EInvoice(
                    guideline,
                    number,
                    typeCode,
                    issueDate,
                    dueDate,
                    null,
                    currency,
                    buyerReference,
                    null,
                    paymentTerms,
                    seller,
                    buyer,
                    payment,
                    lines,
                    allowancesCharges,
                    vat,
                    totals);
        }

        Line line() {
            return lines.get(0);
        }

        VatBreakdown breakdown() {
            return vat.get(0);
        }

        /** The category of the single line and breakdown line, as an exempt or zero rated invoice of that category. */
        Draft category(String category, String exemption) {
            lines.set(0, new Line("1", "Beratung", null, d("1"), "C62", d("100.00"), d("100.00"), category, d("0")));
            vat.set(0, new VatBreakdown(category, d("0"), d("100.00"), d("0.00"), exemption, null));
            totals = new Totals(d("100.00"), null, null, d("100.00"), d("0.00"), d("100.00"), null, null, d("100.00"));
            return this;
        }

        Draft totals(java.util.function.UnaryOperator<TotalsDraft> change) {
            totals = change.apply(new TotalsDraft(totals)).build();
            return this;
        }
    }

    /** The totals as mutable fields. */
    static final class TotalsDraft {
        BigDecimal lineTotal,
                allowanceTotal,
                chargeTotal,
                taxBasisTotal,
                taxTotal,
                grandTotal,
                prepaid,
                rounding,
                duePayable;

        TotalsDraft(Totals t) {
            lineTotal = t.lineTotal();
            allowanceTotal = t.allowanceTotal();
            chargeTotal = t.chargeTotal();
            taxBasisTotal = t.taxBasisTotal();
            taxTotal = t.taxTotal();
            grandTotal = t.grandTotal();
            prepaid = t.prepaid();
            rounding = t.rounding();
            duePayable = t.duePayable();
        }

        Totals build() {
            return new Totals(
                    lineTotal,
                    allowanceTotal,
                    chargeTotal,
                    taxBasisTotal,
                    taxTotal,
                    grandTotal,
                    prepaid,
                    rounding,
                    duePayable);
        }
    }

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private static Party withParty(Party p, String field, String value) {
        return switch (field) {
            case "name" ->
                new Party(
                        value,
                        p.street(),
                        p.additionalStreet(),
                        p.postalCode(),
                        p.city(),
                        p.country(),
                        p.vatId(),
                        p.taxNumber(),
                        p.legalId(),
                        p.endpointId(),
                        p.endpointScheme(),
                        p.contactName(),
                        p.contactPhone(),
                        p.contactEmail());
            case "street" ->
                new Party(
                        p.name(),
                        value,
                        p.additionalStreet(),
                        p.postalCode(),
                        p.city(),
                        p.country(),
                        p.vatId(),
                        p.taxNumber(),
                        p.legalId(),
                        p.endpointId(),
                        p.endpointScheme(),
                        p.contactName(),
                        p.contactPhone(),
                        p.contactEmail());
            case "postalCode" ->
                new Party(
                        p.name(),
                        p.street(),
                        p.additionalStreet(),
                        value,
                        p.city(),
                        p.country(),
                        p.vatId(),
                        p.taxNumber(),
                        p.legalId(),
                        p.endpointId(),
                        p.endpointScheme(),
                        p.contactName(),
                        p.contactPhone(),
                        p.contactEmail());
            case "city" ->
                new Party(
                        p.name(),
                        p.street(),
                        p.additionalStreet(),
                        p.postalCode(),
                        value,
                        p.country(),
                        p.vatId(),
                        p.taxNumber(),
                        p.legalId(),
                        p.endpointId(),
                        p.endpointScheme(),
                        p.contactName(),
                        p.contactPhone(),
                        p.contactEmail());
            case "country" ->
                new Party(
                        p.name(),
                        p.street(),
                        p.additionalStreet(),
                        p.postalCode(),
                        p.city(),
                        value,
                        p.vatId(),
                        p.taxNumber(),
                        p.legalId(),
                        p.endpointId(),
                        p.endpointScheme(),
                        p.contactName(),
                        p.contactPhone(),
                        p.contactEmail());
            case "vatId" ->
                new Party(
                        p.name(),
                        p.street(),
                        p.additionalStreet(),
                        p.postalCode(),
                        p.city(),
                        p.country(),
                        value,
                        p.taxNumber(),
                        p.legalId(),
                        p.endpointId(),
                        p.endpointScheme(),
                        p.contactName(),
                        p.contactPhone(),
                        p.contactEmail());
            case "legalId" ->
                new Party(
                        p.name(),
                        p.street(),
                        p.additionalStreet(),
                        p.postalCode(),
                        p.city(),
                        p.country(),
                        p.vatId(),
                        p.taxNumber(),
                        value,
                        p.endpointId(),
                        p.endpointScheme(),
                        p.contactName(),
                        p.contactPhone(),
                        p.contactEmail());
            case "endpointId" ->
                new Party(
                        p.name(),
                        p.street(),
                        p.additionalStreet(),
                        p.postalCode(),
                        p.city(),
                        p.country(),
                        p.vatId(),
                        p.taxNumber(),
                        p.legalId(),
                        value,
                        p.endpointScheme(),
                        p.contactName(),
                        p.contactPhone(),
                        p.contactEmail());
            case "contactName" ->
                new Party(
                        p.name(),
                        p.street(),
                        p.additionalStreet(),
                        p.postalCode(),
                        p.city(),
                        p.country(),
                        p.vatId(),
                        p.taxNumber(),
                        p.legalId(),
                        p.endpointId(),
                        p.endpointScheme(),
                        value,
                        p.contactPhone(),
                        p.contactEmail());
            case "contactPhone" ->
                new Party(
                        p.name(),
                        p.street(),
                        p.additionalStreet(),
                        p.postalCode(),
                        p.city(),
                        p.country(),
                        p.vatId(),
                        p.taxNumber(),
                        p.legalId(),
                        p.endpointId(),
                        p.endpointScheme(),
                        p.contactName(),
                        value,
                        p.contactEmail());
            case "contactEmail" ->
                new Party(
                        p.name(),
                        p.street(),
                        p.additionalStreet(),
                        p.postalCode(),
                        p.city(),
                        p.country(),
                        p.vatId(),
                        p.taxNumber(),
                        p.legalId(),
                        p.endpointId(),
                        p.endpointScheme(),
                        p.contactName(),
                        p.contactPhone(),
                        value);
            default -> throw new IllegalArgumentException(field);
        };
    }

    private static Line withLine(Line l, Consumer<Object[]> change) {
        Object[] f = {
            l.id(),
            l.name(),
            l.description(),
            l.quantity(),
            l.unitCode(),
            l.unitPrice(),
            l.lineTotal(),
            l.vatCategory(),
            l.vatRate()
        };
        change.accept(f);
        return new Line(
                (String) f[0],
                (String) f[1],
                (String) f[2],
                (BigDecimal) f[3],
                (String) f[4],
                (BigDecimal) f[5],
                (BigDecimal) f[6],
                (String) f[7],
                (BigDecimal) f[8]);
    }

    private static VatBreakdown withVat(VatBreakdown v, Consumer<Object[]> change) {
        Object[] f = {
            v.category(), v.rate(), v.basisAmount(), v.taxAmount(), v.exemptionReason(), v.exemptionReasonCode()
        };
        change.accept(f);
        return new VatBreakdown(
                (String) f[0], (BigDecimal) f[1], (BigDecimal) f[2], (BigDecimal) f[3], (String) f[4], (String) f[5]);
    }

    private static Arguments row(String rule, Consumer<Draft> mutation) {
        return Arguments.of(rule, mutation);
    }

    private static Arguments category(String category, String rule, Consumer<Draft> mutation) {
        return Arguments.of(rule, (Consumer<Draft>) draft -> {
            draft.category(
                    category,
                    "E".equals(category)
                                    || "AE".equals(category)
                                    || "K".equals(category)
                                    || "G".equals(category)
                                    || "O".equals(category)
                            ? "reason"
                            : null);
            mutation.accept(draft);
        });
    }

    static Stream<Arguments> rules() {
        List<Arguments> rows = new ArrayList<>(List.of(
                // document level
                row("BR-01", x -> x.guideline = null),
                row("BR-02", x -> x.number = null),
                row("BR-03", x -> x.issueDate = null),
                row("BR-04", x -> x.typeCode = null),
                row("BR-05", x -> x.currency = null),
                row("BR-06", x -> x.seller = withParty(x.seller, "name", null)),
                row("BR-07", x -> x.buyer = withParty(x.buyer, "name", null)),
                row(
                        "BR-08",
                        x -> x.seller = new Party(
                                "Muster",
                                null,
                                null,
                                null,
                                null,
                                null,
                                "DE123456789",
                                null,
                                null,
                                "a@b.example",
                                "EM",
                                "E",
                                "1",
                                "e@b.example")),
                row("BR-09", x -> x.seller = withParty(x.seller, "country", null)),
                row(
                        "BR-10",
                        x -> x.buyer = new Party(
                                "Stadt",
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                "a@b.example",
                                "EM",
                                null,
                                null,
                                null)),
                row("BR-11", x -> x.buyer = withParty(x.buyer, "country", null)),
                row(
                        "BR-12",
                        x -> x.totals(t -> {
                            t.lineTotal = null;
                            return t;
                        })),
                row(
                        "BR-13",
                        x -> x.totals(t -> {
                            t.taxBasisTotal = null;
                            return t;
                        })),
                row(
                        "BR-14",
                        x -> x.totals(t -> {
                            t.grandTotal = null;
                            return t;
                        })),
                row(
                        "BR-15",
                        x -> x.totals(t -> {
                            t.duePayable = null;
                            return t;
                        })),
                row("BR-16", x -> x.lines.clear()),
                row("BR-21", x -> x.lines.set(0, withLine(x.line(), f -> f[0] = null))),
                row("BR-22", x -> x.lines.set(0, withLine(x.line(), f -> f[3] = null))),
                row("BR-23", x -> x.lines.set(0, withLine(x.line(), f -> f[4] = null))),
                row("BR-24", x -> x.lines.set(0, withLine(x.line(), f -> f[6] = null))),
                row("BR-25", x -> x.lines.set(0, withLine(x.line(), f -> f[1] = null))),
                row("BR-26", x -> x.lines.set(0, withLine(x.line(), f -> f[5] = null))),
                row("BR-27", x -> x.lines.set(0, withLine(x.line(), f -> f[5] = d("-1.00")))),
                row("BR-45", x -> x.vat.set(0, withVat(x.breakdown(), f -> f[2] = null))),
                row("BR-46", x -> x.vat.set(0, withVat(x.breakdown(), f -> f[3] = null))),
                row("BR-48", x -> x.vat.set(0, withVat(x.breakdown(), f -> f[1] = null))),
                // code lists
                row("BR-CL-04", x -> x.currency = "XXQ"),
                row("BR-CL-14", x -> x.seller = withParty(x.seller, "country", "XX")),
                // calculation
                row("BR-CO-04", x -> x.lines.set(0, withLine(x.line(), f -> f[7] = null))),
                row("BR-CO-09", x -> x.seller = withParty(x.seller, "vatId", "123456789")),
                row(
                        "BR-CO-10",
                        x -> x.totals(t -> {
                            t.lineTotal = d("90.00");
                            return t;
                        })),
                row(
                        "BR-CO-11",
                        x -> x.allowancesCharges.add(new AllowanceCharge(false, d("10.00"), "Rabatt", "S", d("19")))),
                row(
                        "BR-CO-12",
                        x -> x.allowancesCharges.add(new AllowanceCharge(true, d("10.00"), "Fracht", "S", d("19")))),
                row(
                        "BR-CO-13",
                        x -> x.totals(t -> {
                            t.taxBasisTotal = d("99.00");
                            return t;
                        })),
                row(
                        "BR-CO-14",
                        x -> x.totals(t -> {
                            t.taxTotal = d("20.00");
                            return t;
                        })),
                row(
                        "BR-CO-15",
                        x -> x.totals(t -> {
                            t.grandTotal = d("120.00");
                            return t;
                        })),
                row(
                        "BR-CO-16",
                        x -> x.totals(t -> {
                            t.prepaid = d("5.00");
                            return t;
                        })),
                row("BR-CO-17", x -> x.vat.set(0, withVat(x.breakdown(), f -> f[3] = d("18.00")))),
                row("BR-CO-18", x -> x.vat.clear()),
                row("BR-CO-25", x -> x.dueDate = null),
                row("BR-CO-26", x -> x.seller = withParty(withParty(x.seller, "legalId", null), "vatId", null)),
                // decimals (each amount with three decimals; other rules may fire too)
                row(
                        "BR-DEC-09",
                        x -> x.totals(t -> {
                            t.lineTotal = d("100.001");
                            return t;
                        })),
                row(
                        "BR-DEC-10",
                        x -> x.totals(t -> {
                            t.allowanceTotal = d("0.001");
                            return t;
                        })),
                row(
                        "BR-DEC-11",
                        x -> x.totals(t -> {
                            t.chargeTotal = d("0.001");
                            return t;
                        })),
                row(
                        "BR-DEC-12",
                        x -> x.totals(t -> {
                            t.taxBasisTotal = d("100.001");
                            return t;
                        })),
                row(
                        "BR-DEC-13",
                        x -> x.totals(t -> {
                            t.taxTotal = d("19.001");
                            return t;
                        })),
                row(
                        "BR-DEC-14",
                        x -> x.totals(t -> {
                            t.grandTotal = d("119.001");
                            return t;
                        })),
                row(
                        "BR-DEC-16",
                        x -> x.totals(t -> {
                            t.prepaid = d("0.001");
                            return t;
                        })),
                row(
                        "BR-DEC-17",
                        x -> x.totals(t -> {
                            t.rounding = d("0.001");
                            return t;
                        })),
                row(
                        "BR-DEC-18",
                        x -> x.totals(t -> {
                            t.duePayable = d("119.001");
                            return t;
                        })),
                row("BR-DEC-19", x -> x.vat.set(0, withVat(x.breakdown(), f -> f[2] = d("100.001")))),
                row("BR-DEC-20", x -> x.vat.set(0, withVat(x.breakdown(), f -> f[3] = d("19.001")))),
                row("BR-DEC-23", x -> x.lines.set(0, withLine(x.line(), f -> f[6] = d("100.001")))),
                // XRechnung
                row("BR-DE-1", x -> x.payment = null),
                row(
                        "BR-DE-2",
                        x -> x.seller = withParty(
                                withParty(withParty(x.seller, "contactName", null), "contactPhone", null),
                                "contactEmail",
                                null)),
                row("BR-DE-3", x -> x.seller = withParty(x.seller, "city", null)),
                row("BR-DE-4", x -> x.seller = withParty(x.seller, "postalCode", null)),
                row("BR-DE-5", x -> x.seller = withParty(x.seller, "contactName", null)),
                row("BR-DE-6", x -> x.seller = withParty(x.seller, "contactPhone", null)),
                row("BR-DE-7", x -> x.seller = withParty(x.seller, "contactEmail", null)),
                row("BR-DE-8", x -> x.buyer = withParty(x.buyer, "city", null)),
                row("BR-DE-9", x -> x.buyer = withParty(x.buyer, "postalCode", null)),
                row("BR-DE-15", x -> x.buyerReference = null),
                row("BR-DE-17", x -> x.typeCode = "999"),
                row("BR-DE-23", x -> x.payment = new Payment("58", null, null, null)),
                row("XRECHNUNG-BT-34", x -> x.seller = withParty(x.seller, "endpointId", null)),
                row("XRECHNUNG-BT-49", x -> x.buyer = withParty(x.buyer, "endpointId", null))));
        // the VAT categories other than S: -01 (no breakdown line), -05 (rate), -08 (taxable amount), -09 (tax amount),
        // -10 (reason)
        for (String category : List.of("Z", "E", "AE", "K", "G", "O")) {
            String id = "K".equals(category) ? "IC" : category;
            rows.add(category(category, "BR-" + id + "-01", x -> x.vat.clear()));
            rows.add(category(
                    category, "BR-" + id + "-05", x -> x.lines.set(0, withLine(x.line(), f -> f[8] = d("19")))));
            rows.add(category(
                    category, "BR-" + id + "-08", x -> x.vat.set(0, withVat(x.breakdown(), f -> f[2] = d("50.00")))));
            rows.add(category(
                    category, "BR-" + id + "-09", x -> x.vat.set(0, withVat(x.breakdown(), f -> f[3] = d("5.00")))));
            if (!"Z".equals(category)) {
                rows.add(category(
                        category,
                        "BR-" + id + "-10",
                        x -> x.vat.set(0, withVat(x.breakdown(), f -> {
                            f[4] = null;
                            f[5] = null;
                        }))));
            }
        }
        // category S: -01, -05, -08
        rows.add(row("BR-S-01", x -> x.vat.set(0, withVat(x.breakdown(), f -> f[1] = d("7")))));
        rows.add(row("BR-S-05", x -> x.lines.set(0, withLine(x.line(), f -> f[8] = d("0")))));
        rows.add(row("BR-S-08", x -> x.vat.set(0, withVat(x.breakdown(), f -> f[2] = d("50.00")))));
        return rows.stream();
    }

    private static List<String> errors(EInvoice invoice, Profile profile) {
        return InvoiceRules.check(invoice, profile).stream()
                .filter(Finding::isError)
                .map(Finding::rule)
                .toList();
    }

    @Test
    void theValidModelHasNoFindingAtAll() {
        assertThat(InvoiceRules.check(new Draft().build(), Profile.XRECHNUNG)).isEmpty();
    }

    @Test
    void everyCategoryBaseModelIsValidSoItsRowsProveTheirOwnRule() {
        for (String category : List.of("Z", "E", "AE", "K", "G", "O")) {
            Draft draft = new Draft().category(category, "reason");
            assertThat(InvoiceRules.check(draft.build(), Profile.XRECHNUNG))
                    .as("category %s", category)
                    .isEmpty();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rules")
    void aBrokenInvoiceReportsTheBrokenRule(String rule, Consumer<Draft> mutation) {
        Draft draft = new Draft();
        mutation.accept(draft);
        assertThat(errors(draft.build(), Profile.XRECHNUNG)).contains(rule);
    }

    @Test
    void everyRuleTheReadmeListsHasARow() throws Exception {
        String readme = java.nio.file.Files.readString(
                java.nio.file.Path.of("..", "README.md").toAbsolutePath().normalize());
        String scope = readme.substring(readme.indexOf("### Validation scope"), readme.indexOf("- own findings:"));
        List<String> tested = rules().map(a -> (String) a.get()[0]).toList();
        // `BR-01` or a range `BR-01`..`BR-16`; the zero padding of the first number is kept in every id of a range
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                        "`([A-Z]+(?:-[A-Z]+)*-)(\\d+)`(?:\\.\\.`\\1(\\d+)`)?")
                .matcher(scope);
        List<String> documented = new ArrayList<>();
        while (m.find()) {
            int first = Integer.parseInt(m.group(2));
            int last = m.group(3) == null ? first : Integer.parseInt(m.group(3));
            for (int n = first; n <= last; n++) {
                documented.add(m.group(1) + String.format("%0" + m.group(2).length() + "d", n));
            }
        }
        assertThat(documented).as("rule ids parsed from the README").hasSizeGreaterThan(60);
        assertThat(tested).containsAll(documented);
    }

    // ---------------------------------------------------------------- profiles

    @Test
    void minimumAndBasicWlHaveNoLinesAndAreOnlyWarned() {
        for (Profile profile : List.of(Profile.MINIMUM, Profile.BASIC_WL)) {
            Draft draft = new Draft();
            draft.lines.clear();
            draft.vat.clear();
            List<Finding> findings = InvoiceRules.check(draft.build(), profile);
            assertThat(findings)
                    .as(profile.name())
                    .noneMatch(f -> f.rule().equals("BR-16") || f.rule().equals("BR-CO-18"));
            assertThat(findings).anyMatch(f -> f.rule().equals("PROFILE-1") && !f.isError());
        }
    }

    @Test
    void theSameInvoiceWithoutLinesIsBrokenInAFullProfile() {
        Draft draft = new Draft();
        draft.lines.clear();
        draft.vat.clear();
        assertThat(errors(draft.build(), Profile.EN16931)).contains("BR-16", "BR-CO-18");
    }

    @Test
    void anUnknownProfileIsWarnedAndTheCoreRulesStillRun() {
        Draft draft = new Draft();
        draft.number = null;
        List<Finding> findings = InvoiceRules.check(draft.build(), Profile.UNKNOWN);
        assertThat(findings).anyMatch(f -> f.rule().equals("PROFILE-1") && !f.isError());
        assertThat(errors(draft.build(), Profile.UNKNOWN)).contains("BR-02");
    }

    @Test
    void theXRechnungRulesApplyOnlyToTheXRechnungProfile() {
        Draft draft = new Draft();
        draft.buyerReference = null;
        assertThat(errors(draft.build(), Profile.EN16931)).doesNotContain("BR-DE-15");
        assertThat(errors(draft.build(), Profile.XRECHNUNG)).contains("BR-DE-15");
    }
}
