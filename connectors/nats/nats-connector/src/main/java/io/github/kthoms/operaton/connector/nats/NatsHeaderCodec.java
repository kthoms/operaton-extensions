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

import io.github.kthoms.operaton.connector.nats.internal.HeaderValues;

/**
 * Public API to read the header values the connector writes itself. The client library only accepts printable ASCII
 * in a header value, so the {@code Operaton-*} headers and every {@code Dlt-*} header are percent-encoded: the UTF-8
 * bytes of every character outside printable ASCII, of {@code %}, of {@code +} and of leading or trailing spaces
 * become {@code %XX}. The encoding is RFC 3986 percent-encoding, so any standard decoder reads it back
 * ({@code java.net.URLDecoder} too, because {@code +} is escaped). A value without such characters is unchanged.
 * Inbound subscriptions decode these headers automatically in {@code header:} sources.
 */
public final class NatsHeaderCodec {

    private NatsHeaderCodec() {}

    /**
     * Restores the text of an encoded header value.
     *
     * @throws IllegalArgumentException when the value is not validly percent-encoded UTF-8
     */
    public static String decode(String encoded) {
        return HeaderValues.decode(encoded);
    }

    /** Encodes a text as the connector does (capped at 4096 characters, cut after a whole character). */
    public static String encode(String text) {
        return HeaderValues.encode(text);
    }

    /** Whether the connector writes the header of that name encoded: {@code Operaton-*} and {@code Dlt-*}. */
    public static boolean isConnectorOwned(String headerName) {
        return HeaderValues.isConnectorOwned(headerName);
    }
}
