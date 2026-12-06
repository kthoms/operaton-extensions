/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import java.util.Locale;

/** How a finding of a rule is treated. {@link #OFF} disables the rule. */
public enum Severity {
    /** Rejects the deployment (unless the plugin is set to report only). */
    ERROR,
    /** Is reported and logged; rejects the deployment only when the plugin fails on warnings. */
    WARNING,
    /** The rule does not run. */
    OFF;

    /** Parses {@code error}, {@code warning}/{@code warn} and {@code off}/{@code none}, ignoring case. */
    public static Severity parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("severity must not be null");
        }
        switch (text.trim().toLowerCase(Locale.ROOT)) {
            case "error":
                return ERROR;
            case "warning":
            case "warn":
                return WARNING;
            case "off":
            case "none":
                return OFF;
            default:
                throw new IllegalArgumentException(
                        "unknown severity '" + text + "', expected one of error, warning, off");
        }
    }
}
