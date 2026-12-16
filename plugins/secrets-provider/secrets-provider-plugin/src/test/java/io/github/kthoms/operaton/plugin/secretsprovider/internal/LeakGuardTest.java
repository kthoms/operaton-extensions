/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The matching rule at its boundary: secrets of 7 and 8 characters. */
class LeakGuardTest {

    @Test
    void aShortSecretMatchesOnlyTheWholeValue() {
        String seven = "abc1234";
        assertThat(LeakGuard.MIN_CONTAINED_LENGTH).isEqualTo(8);
        assertThat(LeakGuard.matches(seven, seven)).isTrue();
        assertThat(LeakGuard.matches("x" + seven, seven)).isFalse();
        assertThat(LeakGuard.matches(seven.getBytes(StandardCharsets.UTF_8), seven))
                .isTrue();
        assertThat(LeakGuard.matches(("x" + seven).getBytes(StandardCharsets.UTF_8), seven))
                .isFalse();
    }

    @Test
    void aSecretOfEightOrMoreCharactersAlsoMatchesInsideAValue() {
        String eight = "abc12345";
        assertThat(LeakGuard.matches(eight, eight)).isTrue();
        assertThat(LeakGuard.matches("Bearer " + eight, eight)).isTrue();
        assertThat(LeakGuard.matches("{\"t\":\"" + eight + "\"}", eight)).isTrue();
        assertThat(LeakGuard.matches(("prefix" + eight + "suffix").getBytes(StandardCharsets.UTF_8), eight))
                .isTrue();
        assertThat(LeakGuard.matches("abc1234", eight)).isFalse();
        assertThat(LeakGuard.matches("abc1234-5", eight)).isFalse();
        assertThat(LeakGuard.matches((String) null, eight)).isFalse();
        assertThat(LeakGuard.matches((byte[]) null, eight)).isFalse();
        assertThat(LeakGuard.matches(new byte[3], eight)).isFalse();
    }

    @Test
    void nonAsciiSecretsAreComparedAsUtf8() {
        String secret = "pässwörd-ß-1";
        assertThat(LeakGuard.matches(("x" + secret).getBytes(StandardCharsets.UTF_8), secret))
                .isTrue();
    }
}
