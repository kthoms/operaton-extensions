/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.connector;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The provider's message id reaches the backstop ERROR log only with control characters replaced and capped. */
class SmsSendConnectorLogTextTest {

    @Test
    void lineBreaksAndOtherControlCharactersAreReplaced() {
        assertThat(SmsSendConnector.printable("id\r\nFAKE LOG LINE\u2028\u0001end", 200))
                .isEqualTo("id??FAKE LOG LINE??end");
    }

    @Test
    void aTextOverTheCapIsCutAndMarked() {
        assertThat(SmsSendConnector.printable("a".repeat(201), 200)).isEqualTo("a".repeat(200) + "...");
        assertThat(SmsSendConnector.printable("a".repeat(200), 200)).isEqualTo("a".repeat(200));
    }

    @Test
    void noMessageIdIsNone() {
        assertThat(SmsSendConnector.printable(null, 200)).isEqualTo("none");
    }
}
