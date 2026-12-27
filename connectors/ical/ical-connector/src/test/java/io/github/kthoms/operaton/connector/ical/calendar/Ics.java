/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** Calendar texts for the tests, built line by line with CRLF as RFC 5545 requires. */
public final class Ics {

    private Ics() {}

    /** The VTIMEZONE of Europe/Berlin as Outlook writes it. */
    public static final List<String> BERLIN = List.of(
            "BEGIN:VTIMEZONE",
            "TZID:Europe/Berlin",
            "BEGIN:STANDARD",
            "DTSTART:19701025T030000",
            "TZOFFSETFROM:+0200",
            "TZOFFSETTO:+0100",
            "RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU",
            "END:STANDARD",
            "BEGIN:DAYLIGHT",
            "DTSTART:19700329T020000",
            "TZOFFSETFROM:+0100",
            "TZOFFSETTO:+0200",
            "RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU",
            "END:DAYLIGHT",
            "END:VTIMEZONE");

    /** A calendar with the given component lines between the header and the footer. */
    public static String calendar(String... lines) {
        return withMethod(null, lines);
    }

    /** A calendar with a METHOD (or none) and the given lines. */
    public static String withMethod(String method, String... lines) {
        StringBuilder out = new StringBuilder();
        line(out, "BEGIN:VCALENDAR");
        line(out, "VERSION:2.0");
        line(out, "PRODID:-//Test//Test//EN");
        if (method != null) {
            line(out, "METHOD:" + method);
        }
        for (String line : lines) {
            line(out, line);
        }
        line(out, "END:VCALENDAR");
        return out.toString();
    }

    /** One event; {@code properties} are content lines such as {@code DTSTART:20260302T090000Z}. */
    public static String[] event(String uid, String... properties) {
        String[] lines = new String[properties.length + 4];
        lines[0] = "BEGIN:VEVENT";
        lines[1] = "UID:" + uid;
        lines[2] = "DTSTAMP:20260101T000000Z";
        System.arraycopy(properties, 0, lines, 3, properties.length);
        lines[lines.length - 1] = "END:VEVENT";
        return lines;
    }

    /** Joins line groups: strings and string arrays, in order. */
    public static String[] lines(Object... parts) {
        java.util.ArrayList<String> all = new java.util.ArrayList<>();
        for (Object part : parts) {
            if (part instanceof String text) {
                all.add(text);
            } else if (part instanceof String[] array) {
                all.addAll(List.of(array));
            } else if (part instanceof List<?> list) {
                list.forEach(item -> all.add((String) item));
            } else {
                throw new IllegalArgumentException("unsupported part " + part);
            }
        }
        return all.toArray(String[]::new);
    }

    public static byte[] bytes(String calendar) {
        return calendar.getBytes(StandardCharsets.UTF_8);
    }

    private static void line(StringBuilder out, String line) {
        out.append(line).append("\r\n");
    }
}
