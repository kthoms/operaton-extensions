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
package io.github.kthoms.operaton.plugin.correlationinbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PayloadCodecTest {

    @Test
    void roundTripKeepsValuesAndTheirTypes() {
        Map<String, Object> keys = new LinkedHashMap<>();
        keys.put("i", 1);
        keys.put("l", 2L);
        keys.put("s", "text \"quoted\" \n multi-line ü");
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("d", 1.5d);
        variables.put("b", true);
        variables.put("date", new Date(123456789L));
        variables.put("n", null);

        PayloadCodec.Payload decoded = PayloadCodec.decode("e1", PayloadCodec.encode(keys, variables));

        assertThat(decoded.correlationKeys()).containsExactlyInAnyOrderEntriesOf(keys);
        assertThat(decoded.variables()).containsExactlyInAnyOrderEntriesOf(variables);
        assertThat(decoded.correlationKeys().get("i")).isInstanceOf(Integer.class);
        assertThat(decoded.correlationKeys().get("l")).isInstanceOf(Long.class);
    }

    @Test
    void equalPayloadsGiveEqualTextWhateverTheInsertionOrder() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("x", 1);
        a.put("y", 2);
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("y", 2);
        b.put("x", 1);

        assertThat(PayloadCodec.encode(a, Map.of())).isEqualTo(PayloadCodec.encode(b, Map.of()));
    }

    @Test
    void aDamagedPayloadFailsWithTheEntryId() {
        assertThatThrownBy(() -> PayloadCodec.decode("e7", "{not json"))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("e7");
        assertThatThrownBy(() -> PayloadCodec.decode("e8", "{\"version\":2,\"keys\":{},\"variables\":{}}"))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("version 2");
        assertThatThrownBy(() ->
                        PayloadCodec.decode("e9", "{\"version\":1,\"keys\":{},\"variables\":{\"a\":{\"t\":\"x\"}}}"))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("unknown type 'x'");
        assertThatThrownBy(() -> PayloadCodec.decode("e10", "{\"version\":1}"))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("lacks a keys or variables object");
    }

    @Test
    void settingsComputeTheBackoff() {
        InboxSettings settings = new InboxSettings(
                "", java.time.Duration.ofSeconds(1), 3.0, java.time.Duration.ofSeconds(100), 5, null, 3);

        assertThat(settings.delayAfter(1)).hasSeconds(1);
        assertThat(settings.delayAfter(2)).hasSeconds(3);
        assertThat(settings.delayAfter(3)).hasSeconds(9);
        assertThat(settings.delayAfter(5)).hasSeconds(81);
        assertThat(settings.delayAfter(6)).hasSeconds(100);
        assertThat(settings.delayAfter(500)).hasSeconds(100);
        assertThat(settings.table()).isEqualTo("OPR_CORRELATION_INBOX");
    }
}
