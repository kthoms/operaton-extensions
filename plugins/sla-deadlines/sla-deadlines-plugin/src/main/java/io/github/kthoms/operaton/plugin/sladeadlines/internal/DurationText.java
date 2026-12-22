/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import java.util.regex.Pattern;

/**
 * The text of an {@code sla.duration}: an ISO 8601 duration with whole numbers ({@code PT4H}, {@code P2D},
 * {@code P1DT12H}), optionally preceded by the calendar selector of a business calendar ({@code @support:PT4H}), or an
 * expression ({@code ${slaDuration}}) that evaluates to such a text when the instance or task is created.
 */
public final class DurationText {

    /** Longest accepted duration text, selector included; it is stored in the job configuration. */
    public static final int MAX_LENGTH = 64;

    private static final Pattern ISO = Pattern.compile("(?:@[^:\\s]{1,40}:)?P(?:\\d{1,6}Y)?(?:\\d{1,6}M)?(?:\\d{1,6}W)?"
            + "(?:\\d{1,6}D)?(?:T(?:\\d{1,6}H)?(?:\\d{1,6}M)?(?:\\d{1,6}S)?)?");

    private DurationText() {}

    /** True for {@code ${...}} and {@code #{...}}. */
    public static boolean isExpression(String text) {
        String stripped = text.strip();
        return (stripped.startsWith("${") || stripped.startsWith("#{")) && stripped.endsWith("}");
    }

    /**
     * Checks a literal duration text.
     *
     * @param text the text to check
     * @param where what declares it, for the message
     * @return the text without surrounding blanks
     * @throws SlaDeadlinesException if the text is not a supported duration
     */
    public static String require(String text, String where) {
        if (text == null || text.isBlank()) {
            throw new SlaDeadlinesException(where + ": the duration is empty, expected for example PT4H");
        }
        String stripped = text.strip();
        if (stripped.length() > MAX_LENGTH) {
            throw new SlaDeadlinesException(where + ": the duration is longer than " + MAX_LENGTH + " characters: '"
                    + abbreviate(stripped) + "'");
        }
        if (!ISO.matcher(stripped).matches()
                || stripped.chars().noneMatch(Character::isDigit)
                || stripped.endsWith("T")) {
            throw new SlaDeadlinesException(where + ": '" + stripped
                    + "' is not an ISO 8601 duration with whole numbers (for example PT4H, P2D or P1DT12H),"
                    + " optionally with a calendar selector (@calendar:PT4H)");
        }
        return stripped;
    }

    private static String abbreviate(String text) {
        return text.substring(0, 20) + "...";
    }
}
