/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** IBAN, BIC and SEPA text rules at their boundaries. */
class ValidationTest {

    @Test
    void publishedTestIbansAreValid() {
        for (String iban : List.of(
                "DE89370400440532013000",
                "GB82WEST12345698765432",
                "FR1420041010050500013M02606",
                "NL91ABNA0417164300",
                "ES9121000418450200051332",
                "IT60X0542811101000000123456",
                "AT611904300234573201",
                "BE68539007547034",
                "CH9300762011623852957")) {
            assertThat(Iban.problem(iban)).as(iban).isNull();
        }
    }

    @Test
    void anIbanWithAWrongChecksumLengthOrCountryIsRejectedWithAReasonThatHasNoIban() {
        assertThat(Iban.problem("DE89370400440532013001")).isEqualTo("has an invalid checksum");
        // a digit changed anywhere breaks the checksum
        assertThat(Iban.problem("DE88370400440532013000")).isEqualTo("has an invalid checksum");
        assertThat(Iban.problem("DE8937040044053201300")).isEqualTo("has the wrong length for its country");
        assertThat(Iban.problem("DE893704004405320130000")).isEqualTo("has the wrong length for its country");
        // a valid IBAN of a country outside SEPA
        assertThat(Iban.problem("US64SVBKUS6S3300958879")).isEqualTo("has a country code that is not a SEPA country");
        assertThat(Iban.problem("123")).startsWith("is not an IBAN");
        assertThat(Iban.problem("de89370400440532013000")).startsWith("is not an IBAN");
    }

    @Test
    void ibanNormalizationRemovesSpacesAndUppercases() {
        assertThat(Iban.normalize("de89 3704 0044 0532 0130 00")).isEqualTo("DE89370400440532013000");
    }

    @Test
    void aBicHasEightOrElevenCharactersOfTheBicLayout() {
        for (String bic : List.of("COBADEFF", "COBADEFFXXX", "DEUTDEDB110", "ABNANL2A")) {
            assertThat(Bic.isValid(bic)).as(bic).isTrue();
        }
        for (String bic : List.of("COBADEF", "COBADEFFXX", "COBADEFFXXXX", "COBA1EFF", "cobadeff", "")) {
            assertThat(Bic.isValid(bic)).as(bic).isFalse();
        }
    }

    @Test
    void sepaTextAcceptsTheEpcCharacterSetUpToTheLimit() {
        assertThat(SepaText.check("Rechnung 4711/2026 (Dez.), Kunde: A-1 +?'", "f", 70, false, false))
                .isEqualTo("Rechnung 4711/2026 (Dez.), Kunde: A-1 +?'");
        assertThat(SepaText.check("x".repeat(35), "f", 35, false, true)).hasSize(35);
    }

    @Test
    void sepaTextIsNeverTruncatedAndNeverAcceptsOtherCharacters() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> SepaText.check("x".repeat(36), "f", 35, false, true))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("f is longer than 35 characters (36)");
        for (String text : List.of("M\u00fcller", "a&b", "a_b", "\u20ac5", "caf\u00e9", "a\nb", "a@b", "\u4e2d")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> SepaText.check(text, "f", 70, false, false))
                    .as(text)
                    .isInstanceOf(Iso20022DataException.class)
                    .hasMessageContaining("outside the SEPA character set")
                    .hasMessageNotContaining(text);
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> SepaText.check("  ", "f", 70, false, false))
                .hasMessage("f must not be blank");
    }

    @Test
    void referencesMustNotStartOrEndWithASlashOrContainTwo() {
        for (String reference : List.of("/A", "A/", "A//B")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> SepaText.check(reference, "f", 35, false, true))
                    .as(reference)
                    .isInstanceOf(Iso20022DataException.class);
        }
        assertThat(SepaText.check("A/B", "f", 35, false, true)).isEqualTo("A/B");
    }

    @Test
    void transliterationReplacesCommonCharactersAndStillRejectsTheRest() {
        assertThat(SepaText.check("M\u00fcller & S\u00f6hne GmbH", "f", 70, true, false))
                .isEqualTo("Mueller + Soehne GmbH");
        assertThat(SepaText.check("Caf\u00e9 Ni\u00f1o \u00c7a", "f", 70, true, false))
                .isEqualTo("Cafe Nino Ca");
        assertThat(SepaText.check("a_b \u20ac5", "f", 70, true, false)).isEqualTo("a-b EUR5");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> SepaText.check("\u4e2d", "f", 70, true, false))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessageContaining("cannot be transliterated");
        // the result is checked against the limit, not the input
        assertThat(SepaText.check("\u00e4".repeat(17), "f", 35, true, false)).hasSize(34);
    }

    @Test
    void theSepaCreditorIdentifierOfTheBundesbankExampleIsValidAndAChangedDigitIsNot() {
        assertThat(PaymentFiles.creditorId(java.util.Map.of("c", "DE98ZZZ09999999999"), "c", "creditor"))
                .isEqualTo("DE98ZZZ09999999999");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> PaymentFiles.creditorId(java.util.Map.of("c", "DE97ZZZ09999999999"), "c", "creditor"))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("creditor.c has invalid check digits");
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        PaymentFiles.creditorId(java.util.Map.of("c", "DE98ZZZ0999999999\u00e4"), "c", "creditor"))
                .hasMessage("creditor.c is not a SEPA creditor identifier");
    }

    @Test
    void anAmountStringOfExactlyTheLengthBoundIsReadAndOneLongerIsRefused() {
        String atBound = "0".repeat(Fields.MAX_AMOUNT_TEXT_LENGTH - 4) + "1.50";
        assertThat(atBound).hasSize(Fields.MAX_AMOUNT_TEXT_LENGTH);
        assertThat(Fields.amount(java.util.Map.of("a", atBound), "a", "p")).isEqualByComparingTo("1.50");

        assertThatThrownBy(() -> Fields.amount(java.util.Map.of("a", "0" + atBound), "a", "p"))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("p.a is longer than 24 characters");
    }

    @Test
    void theRangeIsCheckedBeforeTheTrailingZerosAreStripped() {
        assertThatThrownBy(
                        () -> Fields.amount(java.util.Map.of("a", new java.math.BigDecimal("1E+500000000")), "a", "p"))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("p.a is larger than 999999999.99");
        assertThat(Fields.amount(java.util.Map.of("a", new java.math.BigDecimal("999999999.990")), "a", "p"))
                .isEqualByComparingTo("999999999.99");
    }
}
