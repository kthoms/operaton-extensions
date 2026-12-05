/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.nats.internal.HeaderValues;
import io.nats.client.impl.Headers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The one codec of header values: what it writes the client library accepts, and it reads back exactly. */
class HeaderValuesTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "plain-1",
                "Müller-1",
                "größe",
                "50% off",
                "a+b",
                "1 + 1 = 2",
                "%41",
                " leading and trailing ",
                "tab\there",
                "line\r\nbreak",
                "€ and 😀 emoji",
                "nul\u0000char",
                "",
                "Dlt: reason with 'quotes' and \"more\""
            })
    void encodedValuesAreAcceptedByTheLibraryAndRoundTrip(String value) {
        String encoded = HeaderValues.encode(value);

        assertThat(HeaderValues.isRepresentable(encoded)).isTrue();
        new Headers().add("X", encoded); // the library itself must accept it (it throws for 0x80+ and CR/LF)
        assertThat(HeaderValues.decode(encoded)).isEqualTo(value);
    }

    /** A form decoder turns '+' into a space; '+' is escaped, so every standard decoder reads the text back. */
    @ParameterizedTest
    @ValueSource(strings = {"a+b", "Müller-1 100%", "x y+z", "\u20ac\uD83D\uDE00", " edge "})
    void anyStandardDecoderReadsTheEncodingBack(String value) {
        String encoded = HeaderValues.encode(value);

        assertThat(encoded).doesNotContain("+");
        assertThat(java.net.URLDecoder.decode(encoded, java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo(value);
        assertThat(io.github.kthoms.operaton.connector.nats.NatsHeaderCodec.decode(encoded))
                .isEqualTo(value);
        assertThat(io.github.kthoms.operaton.connector.nats.NatsHeaderCodec.encode(value))
                .isEqualTo(encoded);
    }

    @Test
    void connectorOwnedHeaderNamesAreOperatonAndDlt() {
        assertThat(io.github.kthoms.operaton.connector.nats.NatsHeaderCodec.isConnectorOwned("Operaton-Business-Key"))
                .isTrue();
        assertThat(io.github.kthoms.operaton.connector.nats.NatsHeaderCodec.isConnectorOwned("dlt-reason"))
                .isTrue();
        assertThat(io.github.kthoms.operaton.connector.nats.NatsHeaderCodec.isConnectorOwned("X-Tenant"))
                .isFalse();
        assertThat(io.github.kthoms.operaton.connector.nats.NatsHeaderCodec.isConnectorOwned(null))
                .isFalse();
    }

    @Test
    void aValueWithoutSpecialCharactersIsUnchanged() {
        assertThat(HeaderValues.encode("order-42 / eu_west")).isEqualTo("order-42 / eu_west");
        assertThat(HeaderValues.encode("Müller-1")).isEqualTo("M%C3%BCller-1");
        assertThat(HeaderValues.encode(null)).isNull();
    }

    @Test
    void theLengthIsCappedAfterAWholeCharacter() {
        String encoded = HeaderValues.encode("ü".repeat(100), 20);

        assertThat(encoded).hasSizeLessThanOrEqualTo(20);
        assertThat(HeaderValues.decode(encoded)).isEqualTo("ü".repeat(encoded.length() / 6));
        assertThat(HeaderValues.encode("a".repeat(10_000))).hasSize(HeaderValues.MAX_ENCODED_LENGTH);
        assertThat(HeaderValues.encode("😀".repeat(1000), 100)).hasSize(96);
    }

    @ParameterizedTest
    @ValueSource(strings = {"%", "%4", "%zz", "ü", "%C3", "%FF%FE"})
    void aMalformedEncodedValueFailsLoudly(String encoded) {
        assertThatThrownBy(() -> HeaderValues.decode(encoded)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void userValuesAreCheckedNotChanged() {
        HeaderValues.requireRepresentable("X", "plain text\twith tab");
        assertThatThrownBy(() -> HeaderValues.requireRepresentable("X-Name", "größe"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'X-Name'")
                .hasMessageNotContaining("größe");
        assertThatThrownBy(() -> HeaderValues.requireRepresentable("X", null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
