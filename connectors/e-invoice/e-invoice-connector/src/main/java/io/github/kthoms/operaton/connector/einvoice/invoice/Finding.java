/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One result of a rule check.
 *
 * @param severity {@code ERROR} (the invoice breaks the rule) or {@code WARNING} (the rule cannot be fully checked or
 *     the content is unusual)
 * @param rule the rule identifier of EN 16931 ({@code BR-CO-15}) or XRechnung ({@code BR-DE-15}), or a name of this
 *     connector for a check of its own ({@code SYNTAX-1})
 * @param location the business term or element the finding concerns ({@code BT-1}, {@code /invoice/lines[2]})
 * @param message what is wrong; names fields, never quotes document content
 */
public record Finding(String severity, String rule, String location, String message) {

    public static final String ERROR = "ERROR";
    public static final String WARNING = "WARNING";

    public boolean isError() {
        return ERROR.equals(severity);
    }

    /** The finding as a map for a process variable: {@code severity}, {@code rule}, {@code location}, {@code message}. */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("severity", severity);
        map.put("rule", rule);
        map.put("location", location);
        map.put("message", message);
        return map;
    }
}
