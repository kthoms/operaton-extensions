/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.sms.callback.CallbackRequest;
import io.github.kthoms.operaton.connector.sms.provider.SmsProvider;
import org.junit.jupiter.api.Test;

/** {@link SmsSender#longestResultText} knows every provider id and refuses to guess for an unknown one. */
class SmsSenderBoundTest {

    private static SmsProvider provider(String id) {
        return new SmsProvider() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public void validate(SmsMessage message, SmsReference reference) {
                throw new UnsupportedOperationException("not needed");
            }

            @Override
            public SmsSendResult send(SmsMessage message, SmsReference reference) {
                throw new UnsupportedOperationException("not needed");
            }

            @Override
            public DeliveryReport parseCallback(CallbackRequest request) {
                throw new UnsupportedOperationException("not needed");
            }
        };
    }

    private static SmsProviderRegistry.Entry entry(String id) {
        return new SmsProviderRegistry.Entry("cfg", new SmsProviderConfig(), provider(id));
    }

    @Test
    void theThreeKnownProvidersHaveTheirBounds() {
        assertThat(SmsSender.longestResultText(entry("twilio"), DeliveryMode.IMMEDIATE))
                .isEqualTo(112);
        assertThat(SmsSender.longestResultText(entry("vonage"), DeliveryMode.IMMEDIATE))
                .isEqualTo(112);
        assertThat(SmsSender.longestResultText(entry("http"), DeliveryMode.IMMEDIATE))
                .isEqualTo(255);
        assertThat(SmsSender.longestResultText(entry("http"), DeliveryMode.JOB)).isEqualTo(112);
    }

    @Test
    void anUnknownProviderIdFailsLoudlyInsteadOfInheritingTheGatewayBound() {
        assertThatThrownBy(() -> SmsSender.longestResultText(entry("carrier-pigeon"), DeliveryMode.IMMEDIATE))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unknown SMS provider id 'carrier-pigeon'")
                .hasMessageContaining("'cfg'");
    }
}
