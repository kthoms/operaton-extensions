/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A validated secret name: one or more segments of {@code A-Z a-z 0-9 _ . -} separated by {@code /}, at most
 * {@value #MAX_LENGTH} characters, no segment {@code .} or {@code ..}. The rule keeps a name from leaving the
 * secrets directory or changing the Vault request path, whatever an expression computes it from.
 *
 * @param value the name as written
 * @param segments the parts between the slashes
 */
public record SecretName(String value, List<String> segments) {

    /** The longest accepted name. */
    public static final int MAX_LENGTH = 256;

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)*");
    private static final Pattern ENV_SEPARATORS = Pattern.compile("[/.-]");

    /**
     * Validates a name.
     *
     * @param text the name passed to {@code secret(...)}
     * @return the name
     * @throws SecretsProviderException when the name is null, empty, too long or has a character or segment
     *     outside the rule
     */
    public static SecretName parse(Object raw) {
        if (!(raw instanceof String text)) {
            throw new SecretsProviderException("secret(name) needs a text name, got "
                    + (raw == null
                            ? "null"
                            : "a value of type " + raw.getClass().getName()));
        }
        if (text.length() > MAX_LENGTH) {
            throw new SecretsProviderException(
                    "Invalid secret name: longer than " + MAX_LENGTH + " characters (" + text.length() + ")");
        }
        if (!NAME.matcher(text).matches()) {
            throw new SecretsProviderException("Invalid secret name '" + printable(text)
                    + "': use segments of A-Z a-z 0-9 _ . - separated by '/', for example 'crm/api-token'");
        }
        List<String> segments = List.of(text.split("/"));
        for (String segment : segments) {
            if (segment.equals(".") || segment.equals("..")) {
                throw new SecretsProviderException(
                        "Invalid secret name '" + text + "': the segments '.' and '..' are not allowed");
            }
        }
        return new SecretName(text, segments);
    }

    /**
     * The environment variable this name maps to: the prefix, then the name in upper case with {@code /}, {@code .}
     * and {@code -} replaced by {@code _} ({@code crm/api-token} gives {@code OPERATON_SECRET_CRM_API_TOKEN}).
     *
     * @param prefix the configured prefix
     * @return the variable name
     */
    public String environmentVariable(String prefix) {
        return prefix + ENV_SEPARATORS.matcher(value.toUpperCase(Locale.ROOT)).replaceAll("_");
    }

    /**
     * A name that failed the rule, made safe for a message and a log line: characters outside printable ASCII
     * become {@code ?} (no line breaks to forge log entries), and at most 64 characters are shown.
     */
    private static String printable(String text) {
        StringBuilder shown = new StringBuilder();
        for (int i = 0; i < Math.min(text.length(), 64); i++) {
            char c = text.charAt(i);
            shown.append(c >= 0x20 && c < 0x7f && c != '\'' ? c : '?');
        }
        return text.length() > 64 ? shown + "..." : shown.toString();
    }

    @Override
    public String toString() {
        return value;
    }
}
