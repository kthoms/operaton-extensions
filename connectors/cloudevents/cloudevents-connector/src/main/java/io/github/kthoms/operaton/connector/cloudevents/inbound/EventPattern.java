/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Matches an event attribute (type or subject) against an exact text or a glob in which {@code *} stands for any
 * sequence of characters (also across dots and slashes). Matching is case-sensitive and covers the whole value.
 * Immutable and thread-safe.
 */
public final class EventPattern {

    private final String expression;
    private final Pattern pattern;

    private EventPattern(String expression, Pattern pattern) {
        this.expression = expression;
        this.pattern = pattern;
    }

    /**
     * Parses a pattern.
     *
     * @throws IllegalArgumentException for a blank pattern
     */
    public static EventPattern parse(String expression) {
        Objects.requireNonNull(expression, "pattern");
        if (expression.isBlank()) {
            throw new IllegalArgumentException("an event pattern must not be blank");
        }
        StringBuilder regex = new StringBuilder();
        StringBuilder literal = new StringBuilder();
        for (char c : expression.toCharArray()) {
            if (c == '*') {
                if (literal.length() > 0) {
                    regex.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }
                regex.append(".*");
            } else {
                literal.append(c);
            }
        }
        if (literal.length() > 0) {
            regex.append(Pattern.quote(literal.toString()));
        }
        return new EventPattern(expression, Pattern.compile(regex.toString(), Pattern.DOTALL));
    }

    /** Whether the value matches; {@code null} never matches. */
    public boolean matches(String value) {
        return value != null && pattern.matcher(value).matches();
    }

    @Override
    public String toString() {
        return expression;
    }
}
