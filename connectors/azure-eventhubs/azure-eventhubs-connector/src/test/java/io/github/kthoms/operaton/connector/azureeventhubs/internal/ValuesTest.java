/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The text form of process values and AMQP application properties. */
class ValuesTest {

    @Test
    void aUuidIsItsCanonicalTextWithoutJsonQuotes() {
        UUID id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        assertThat(Values.toText(id)).isEqualTo("123e4567-e89b-12d3-a456-426614174000");
    }

    @Test
    void aTimestampIsIso8601InUtcNotEpochDigits() {
        Instant at = Instant.parse("2026-12-23T10:15:30.250Z");
        assertThat(Values.toText(Date.from(at))).isEqualTo("2026-12-23T10:15:30.250Z");
        assertThat(Values.toText(at)).isEqualTo("2026-12-23T10:15:30.250Z");
        // java.sql.Date#toInstant() throws: the conversion goes through the epoch milliseconds
        assertThat(Values.toText(new java.sql.Date(at.toEpochMilli()))).isEqualTo("2026-12-23T10:15:30.250Z");
        assertThat(Values.toText(Date.from(Instant.parse("2026-12-23T10:15:30Z"))))
                .isEqualTo("2026-12-23T10:15:30Z");
    }

    @Test
    void theOtherConversionsAreUnchanged() {
        assertThat(Values.toText(null)).isNull();
        assertThat(Values.toText("t")).isEqualTo("t");
        assertThat(Values.toText(42L)).isEqualTo("42");
        assertThat(Values.toText(true)).isEqualTo("true");
        assertThat(Values.toText("é".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .isEqualTo("é");
        assertThat(Values.toText(Map.of("a", List.of(1)))).isEqualTo("{\"a\":[1]}");
        assertThatThrownBy(() -> Values.toText(new Object())).isInstanceOf(IllegalArgumentException.class);
    }
}
