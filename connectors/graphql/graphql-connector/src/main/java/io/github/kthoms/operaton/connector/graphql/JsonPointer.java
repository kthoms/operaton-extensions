/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * JSON Pointer (RFC 6901) over the values {@link Json} reads: {@link Map}, {@link List}, text,
 * numbers, booleans and {@code null}. A pointer that does not resolve is an error, never an empty
 * value: a typo in a mapping must not silently produce {@code null} process variables. Not API.
 */
final class JsonPointer {

    private static final Pattern INDEX = Pattern.compile("0|[1-9][0-9]{0,8}");

    private final List<String> tokens;
    private final String pointer;

    private JsonPointer(String pointer, List<String> tokens) {
        this.pointer = pointer;
        this.tokens = tokens;
    }

    /**
     * Parses a pointer: the empty text (the whole document) or {@code /} followed by reference
     * tokens separated by {@code /}, with {@code ~0} for {@code ~} and {@code ~1} for {@code /}.
     *
     * @param what names the parameter, for the message
     * @throws GraphqlException for a text that is not a JSON Pointer
     */
    static JsonPointer parse(String pointer, String what) {
        if (pointer == null) {
            throw new GraphqlException(what + ": no JSON pointer given");
        }
        if (pointer.isEmpty()) {
            return new JsonPointer(pointer, List.of());
        }
        if (pointer.charAt(0) != '/') {
            throw new GraphqlException(
                    what + ": '" + pointer + "' is not a JSON pointer (RFC 6901): it must be empty or start with '/'");
        }
        List<String> tokens = new ArrayList<>();
        for (String raw : pointer.substring(1).split("/", -1)) {
            StringBuilder token = new StringBuilder();
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (c != '~') {
                    token.append(c);
                    continue;
                }
                char next = i + 1 < raw.length() ? raw.charAt(i + 1) : '\0';
                if (next == '0') {
                    token.append('~');
                } else if (next == '1') {
                    token.append('/');
                } else {
                    throw new GraphqlException(what + ": '" + pointer
                            + "' is not a JSON pointer (RFC 6901): '~' must be followed by 0 or 1");
                }
                i++;
            }
            tokens.add(token.toString());
        }
        return new JsonPointer(pointer, tokens);
    }

    /**
     * The value the pointer addresses in {@code document}.
     *
     * @param what names the parameter, for the message
     * @throws GraphqlException when the pointer does not resolve; the message names the pointer and
     *     the first token that did not, never a value of the document
     */
    Object resolve(Object document, String what) {
        Object current = document;
        for (String token : tokens) {
            if (current instanceof Map<?, ?> map) {
                if (!map.containsKey(token)) {
                    throw unresolved(what, token, "no such member");
                }
                current = map.get(token);
            } else if (current instanceof List<?> list) {
                if (!INDEX.matcher(token).matches()) {
                    throw unresolved(what, token, "not an array index");
                }
                int index = Integer.parseInt(token);
                if (index >= list.size()) {
                    throw unresolved(
                            what, token, "array index out of range, the array has " + list.size() + " elements");
                }
                current = list.get(index);
            } else {
                throw unresolved(what, token, "the value before it is neither an object nor an array");
            }
        }
        return current;
    }

    private GraphqlException unresolved(String what, String token, String reason) {
        return new GraphqlException(what + ": the JSON pointer '" + pointer + "' does not resolve in the result at '"
                + token + "' (" + reason + ")");
    }
}
