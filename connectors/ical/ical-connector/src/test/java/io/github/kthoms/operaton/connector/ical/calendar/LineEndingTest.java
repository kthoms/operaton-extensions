/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** A calendar checked out with LF line ends (git normalises text files) or sent by a lenient server still reads. */
class LineEndingTest {

    private static final IcalService SERVICE = IcalService.withDefaults();

    private static final String CRLF = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//T//T//EN\r\nBEGIN:VEVENT\r\n"
            + "UID:lf1\r\nDTSTAMP:20260101T000000Z\r\nDTSTART:20260306T100000Z\r\nSUMMARY:Same\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n";

    @Test
    void lfOnlyLineEndsGiveTheSameEventsAsCrlf() {
        var crlf = SERVICE.parse(CRLF.getBytes(StandardCharsets.UTF_8), ZoneOffset.UTC)
                .events();
        var lf = SERVICE.parse(CRLF.replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8), ZoneOffset.UTC)
                .events();

        assertThat(lf).hasSize(1).isEqualTo(crlf);
    }
}
