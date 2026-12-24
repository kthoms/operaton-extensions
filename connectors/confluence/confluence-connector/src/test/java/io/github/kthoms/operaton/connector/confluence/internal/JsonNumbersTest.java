/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonNumbersTest {

    @Test
    void aNumberBeyondLongOrDoubleRangeIsReadAndWrittenAsValidJsonNotRejected() {
        Map<String, Object> read = Json.readObject("{\"a\":12345678901234567890123,\"b\":1e999,\"c\":7,\"d\":1.5}");

        assertThat(read.get("a")).isEqualTo(new BigInteger("12345678901234567890123"));
        assertThat(read.get("b")).isEqualTo(new BigDecimal("1e999"));
        assertThat(read.get("c")).isEqualTo(7L);
        assertThat(read.get("d")).isEqualTo(1.5);
        assertThat(Json.write(read)).doesNotContain("Infinity").doesNotContain("NaN");
        assertThat(Json.readObject(Json.write(read))).isEqualTo(read);
    }
}
