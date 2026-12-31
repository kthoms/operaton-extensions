/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The ICAO 9303 check digit of the stand-in provider. */
class DocumentVerifierTest {

    private final DocumentVerifier verifier = new DocumentVerifier();

    @Test
    void checksTheCheckDigit() {
        // the specimen passport number of ICAO Doc 9303 part 3: L898902C3, check digit 6
        assertThat(DocumentVerifier.checkDigit("L898902C3")).isEqualTo(6);
        assertThat(verifier.verify("L898902C36")).isTrue();
        assertThat(verifier.verify("L01X00T471")).isTrue();
        assertThat(verifier.verify("L01X00T470")).isFalse();
        assertThat(verifier.verify("AB<<<<<<<9")).isEqualTo(DocumentVerifier.checkDigit("AB<<<<<<<") == 9);
    }

    @Test
    void aWrongFormatIsInvalid() {
        assertThat(verifier.verify("L01X00T47")).isFalse();
        assertThat(verifier.verify("l01x00t471")).isFalse();
        assertThat(verifier.verify("L01X00T47X")).isFalse();
        assertThatThrownBy(() -> verifier.verify(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("no document number to verify (the decrypt step sets it)");
    }
}
