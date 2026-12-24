/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

/** The one check every ARN of this connector passes: an input ARN, a resource ARN and an ARN in the answer of AWS. */
final class Arns {

    private Arns() {}

    /**
     * Whether the value is a plain ARN: starts with {@code arn:}, at most {@code maxLength} characters, and no
     * whitespace and no ISO control character (NUL, ESC, newline, ...), so it can neither smuggle a line into a log nor
     * be stored in a variable as something else than a name.
     */
    static boolean isPlain(String value, int maxLength) {
        return value != null
                && value.startsWith("arn:")
                && value.length() <= maxLength
                && value.chars().noneMatch(c -> Character.isISOControl(c) || Character.isWhitespace(c));
    }
}
