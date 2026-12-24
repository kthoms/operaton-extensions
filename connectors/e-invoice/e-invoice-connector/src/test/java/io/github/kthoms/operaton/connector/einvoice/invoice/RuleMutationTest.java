/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.einvoice.Samples;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Class-level table over the rules documented under "Validation scope": every row breaks the valid UBL sample in
 * one place and expects exactly that rule among the errors, so a rule that is documented but silently dropped, or
 * that fires on the valid sample, is caught.
 */
class RuleMutationTest {

    private final EInvoiceService service = EInvoiceService.withDefaults();

    private static String sample() {
        return new String(Samples.fixture("xrechnung-ubl.xml"), StandardCharsets.UTF_8);
    }

    private List<String> errorRules(String xml) {
        return service.validate(xml.getBytes(StandardCharsets.UTF_8)).findings().stream()
                .filter(Finding::isError)
                .map(Finding::rule)
                .toList();
    }

    static Stream<Arguments> mutations() {
        return Stream.of(
                Arguments.of(
                        "BR-CO-13 tax basis off",
                        "<cbc:TaxExclusiveAmount currencyID=\"EUR\">1000.00",
                        "<cbc:TaxExclusiveAmount currencyID=\"EUR\">999.00",
                        "BR-CO-13"),
                Arguments.of(
                        "BR-CO-14 tax total off",
                        "<cbc:TaxAmount currencyID=\"EUR\">190.00</cbc:TaxAmount>\n    <cac:TaxSubtotal>",
                        "<cbc:TaxAmount currencyID=\"EUR\">191.00</cbc:TaxAmount>\n    <cac:TaxSubtotal>",
                        "BR-CO-14"),
                Arguments.of(
                        "BR-CO-10 line sum off",
                        "<cbc:LineExtensionAmount currencyID=\"EUR\">1000.00</cbc:LineExtensionAmount>\n    <cbc:TaxExclusiveAmount",
                        "<cbc:LineExtensionAmount currencyID=\"EUR\">900.00</cbc:LineExtensionAmount>\n    <cbc:TaxExclusiveAmount",
                        "BR-CO-10"),
                Arguments.of(
                        "BR-CL-04 currency outside the code list",
                        "<cbc:DocumentCurrencyCode>EUR<",
                        "<cbc:DocumentCurrencyCode>XXQ<",
                        "BR-CL-04"),
                Arguments.of(
                        "BR-DE-1 payment means code missing",
                        "<cbc:PaymentMeansCode>58</cbc:PaymentMeansCode>",
                        "<cbc:PaymentMeansCode></cbc:PaymentMeansCode>",
                        "BR-DE-1"),
                Arguments.of(
                        "BR-DE-15 buyer reference missing",
                        "<cbc:BuyerReference>04011000-12345-34</cbc:BuyerReference>",
                        "",
                        "BR-DE-15"),
                Arguments.of(
                        "BR-S-08 VAT breakdown basis does not match the lines",
                        "<cbc:TaxableAmount currencyID=\"EUR\">1000.00",
                        "<cbc:TaxableAmount currencyID=\"EUR\">500.00",
                        "BR-S-08"));
    }

    @Test
    void theValidSampleHasNoErrorSoEveryRowBelowProvesItsOwnRule() {
        assertThat(errorRules(sample())).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mutations")
    void aBrokenInvoiceReportsTheBrokenRule(String name, String from, String to, String rule) {
        String xml = sample();
        assertThat(xml).as("mutation anchor present in the fixture").contains(from);
        assertThat(errorRules(xml.replace(from, to))).contains(rule);
    }
}
