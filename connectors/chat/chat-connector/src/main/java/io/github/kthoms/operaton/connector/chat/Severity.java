/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import java.util.Locale;

/** How a message is highlighted: the colour bar on Slack and Mattermost, the text colour on Teams. */
public enum Severity {
    /** Neutral information. */
    INFO("info", "#2F80ED"),
    /** Something went well. */
    SUCCESS("success", "#2EB67D"),
    /** Needs attention soon. */
    WARNING("warning", "#ECB22E"),
    /** Something failed or needs action now. */
    ERROR("error", "#E01E5A");

    private final String id;
    private final String color;

    Severity(String id, String color) {
        this.id = id;
        this.color = color;
    }

    /** The name used in process models, for example {@code warning}. */
    public String id() {
        return id;
    }

    /** The hex colour used on Slack, Mattermost and in the generic payload, for example {@code #E01E5A}. */
    public String color() {
        return color;
    }

    /**
     * Parses a severity; accepts {@code warn}, {@code critical}, {@code danger}, {@code good} and
     * {@code ok} as aliases.
     *
     * @throws ChatException for an unknown name
     */
    public static Severity parse(String value) {
        String normalised = value.trim().toLowerCase(Locale.ROOT);
        return switch (normalised) {
            case "info", "information" -> INFO;
            case "success", "good", "ok" -> SUCCESS;
            case "warning", "warn" -> WARNING;
            case "error", "critical", "danger", "failure" -> ERROR;
            default ->
                throw new ChatException("Unknown severity '" + value + "'; use one of info, success, warning, error");
        };
    }

    @Override
    public String toString() {
        return id;
    }
}
