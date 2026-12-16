/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The one accepted way to call the function: an expression that is exactly <code>${secret('&lt;name&gt;')}</code>
 * (or <code>#{...}</code>, single or double quotes, white space allowed), with a literal name, as the whole value of
 * an input parameter. Every other text that calls {@code secret(} is refused at deployment, and refused at runtime
 * because only the evaluation of such an input parameter enables the function.
 */
public final class SecretCalls {

    /** {@code secret(} anywhere, not as the end of a longer identifier ({@code mysecret(}). */
    private static final Pattern ANY_CALL = Pattern.compile("(?<![\\w$])secret\\s*\\(");

    private static final Pattern EXACT = Pattern.compile(
            "\\s*[$#]\\{\\s*secret\\s*\\(\\s*(?:'([^'\\\\]*)'|\"([^\"\\\\]*)\")\\s*\\)\\s*}\\s*", Pattern.DOTALL);

    private SecretCalls() {}

    /**
     * Whether a text calls {@code secret(...)} in any way.
     *
     * @param text an expression, attribute value or element text
     * @return {@code true} when it does
     */
    public static boolean callsSecret(String text) {
        return text != null && ANY_CALL.matcher(text).find();
    }

    /**
     * Whether a text holds an expression ({@code ${} or {@code #{} anywhere in it) and calls {@code secret(...)}
     * anywhere in it; plain text such as a task name "Rotate the secret (yearly)" is not an expression.
     *
     * @param text an attribute value or element text of a model
     * @return {@code true} when it does
     */
    public static boolean expressionCallsSecret(String text) {
        return text != null && (text.contains("${") || text.contains("#{")) && callsSecret(text);
    }

    /**
     * The literal name of an exact <code>${secret('name')}</code> expression.
     *
     * @param text the expression text
     * @return the name, or {@code null} when the text is not of that exact form
     */
    public static String literalName(String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = EXACT.matcher(text);
        if (!matcher.matches()) {
            return null;
        }
        return matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
    }
}
