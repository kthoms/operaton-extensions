/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PhonesTest {

    @ParameterizedTest
    @ValueSource(strings = {"+15558675310", "+4915112345678", "whatsapp:+14155238886", "WhatsApp:+14155238886"})
    void acceptsE164Addresses(String value) {
        assertThat(Phones.isAddress(value)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "15558675310",
                "+0123456789",
                "+1555",
                "+1555867531012345678",
                "0049151123",
                "+49 151 123456",
                "alice@example.com",
                "whatsapp:15558675310",
                ""
            })
    void rejectsEverythingElse(String value) {
        assertThat(Phones.isAddress(value)).isFalse();
    }

    @Test
    void masksAllButThePlusAndTheLastTwoDigits() {
        assertThat(Phones.mask("+15558675310")).isEqualTo("+*********10");
        assertThat(Phones.mask("whatsapp:+4915112345678")).isEqualTo("whatsapp:+***********78");
        assertThat(Phones.mask(null)).isNull();
    }

    @Test
    void masksNumbersInsideQuotedText() {
        String masked = Phones.maskIn(
                "The 'To' number +15558675310 is not valid; tried 0049 151 1234567 and whatsapp:+14155238886.");
        assertThat(masked)
                .doesNotContain("5558675310", "1511234567", "4155238886")
                .contains("+*********10", "whatsapp:+*********86")
                .startsWith("The 'To' number ");
    }

    @Test
    void leavesTextWithoutNumbersAlone() {
        assertThat(Phones.maskIn("Authenticate (code 20003)")).isEqualTo("Authenticate (code 20003)");
    }

    @Test
    void recognisesAlphanumericSenders() {
        assertThat(Phones.isAlphanumericSender("Operaton")).isTrue();
        assertThat(Phones.isAlphanumericSender("12345")).isFalse();
        assertThat(Phones.isAlphanumericSender("WayTooLongSenderId")).isFalse();
    }
}
