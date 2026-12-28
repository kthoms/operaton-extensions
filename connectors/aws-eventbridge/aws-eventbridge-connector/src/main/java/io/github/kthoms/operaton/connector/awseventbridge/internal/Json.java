/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.internal;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeException;
import java.io.IOException;

/** Checks of JSON text that comes from a process. Not API. */
public final class Json {

    private Json() {}

    /**
     * Requires the text to be exactly one JSON object whose nesting is at most {@code maxDepth} (the object itself is
     * level 1). The parser is iterative, so a deeply nested text fails here and never with a stack overflow. The text
     * is not kept.
     *
     * @param what the parameter, for the message
     * @throws AwsEventbridgeException when the text is not one JSON object or is nested deeper; the message holds no
     *     part of the text
     */
    public static void requireObject(String text, int maxDepth, String what) {
        try (JsonParser parser = Values.MAPPER.getFactory().createParser(text)) {
            JsonToken token = parser.nextToken();
            if (token != JsonToken.START_OBJECT) {
                throw new AwsEventbridgeException(what + " must be a JSON object");
            }
            int depth = 0;
            while (token != null) {
                if (token.isStructStart()) {
                    depth++;
                    if (depth > maxDepth) {
                        throw new AwsEventbridgeException(what + " is nested deeper than max-detail-depth (" + maxDepth
                                + "); raise it or flatten the JSON");
                    }
                } else if (token.isStructEnd()) {
                    depth--;
                    if (depth == 0) {
                        break;
                    }
                }
                token = parser.nextToken();
            }
            if (parser.nextToken() != null) {
                throw new AwsEventbridgeException(what + " must be exactly one JSON object, found more text after it");
            }
        } catch (IOException e) {
            throw new AwsEventbridgeException(
                    what + " is not valid JSON (" + Values.describeJsonError(e) + ")", RedactedCause.of(e));
        }
    }
}
