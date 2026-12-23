/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingException;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class JsonTest {

    @Test
    void anExponentThatWouldComputeAHugePowerFailsFastInsteadOfBurningCpu() {
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertThatThrownBy(() -> Json.readObject("{\"a\":1e500000000}")).isInstanceOf(OpenBankingException.class);
            assertThatThrownBy(() -> Money.plain(
                            "test", Json.readObject("{\"a\":1e500000000}").get("a")))
                    .isInstanceOf(OpenBankingException.class);
        });
    }

    @Test
    void aSmallExponentStillParses() {
        assertThat(Json.readObject("{\"a\":1e5}").get("a")).isIn(100000L, new BigDecimal("1E+5"));
        assertThat(Money.plain("test", Json.readObject("{\"a\":1.50}").get("a")))
                .isEqualTo("1.50");
    }

    @Test
    void integersAndDecimalsKeepTheirExactValue() {
        assertThat(Json.readObject("{\"a\":9007199254740993,\"b\":0.1000000000000000055511151231257827}"))
                .containsEntry("a", 9007199254740993L)
                .containsEntry("b", new BigDecimal("0.1000000000000000055511151231257827"));
    }

    @Test
    void malformedJsonFailsWithoutEchoingTheInput() {
        assertThatThrownBy(() -> Json.readObject("{\"secret\": tru"))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageNotContaining("secret");
    }

    private static String nested(int levels) {
        return "[".repeat(levels) + "1" + "]".repeat(levels);
    }

    @Test
    void nestingOf64LevelsParses() {
        assertThat(Json.read(nested(64))).isInstanceOf(java.util.List.class);
    }

    @Test
    void nestingOf65LevelsFailsWithOpenBankingExceptionNotAStackOverflow() {
        assertThatThrownBy(() -> Json.read(nested(65)))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("nesting deeper than 64");
        assertThatThrownBy(() -> Json.read(nested(100_000)))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("nesting deeper than 64");
    }
}
