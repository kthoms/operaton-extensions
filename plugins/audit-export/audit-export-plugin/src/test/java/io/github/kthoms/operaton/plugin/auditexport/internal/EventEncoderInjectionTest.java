/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.plugin.auditexport.AuditEvent;
import io.github.kthoms.operaton.plugin.auditexport.AuditFormat;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Attacker-controlled values (user id, annotation, property values) must not break out of their field in any format. */
class EventEncoderInjectionTest {

    private static final SyslogSettings SYSLOG = new SyslogSettings(13, 5, "operaton", "node-1");
    private static final String EVIL = "a\"b]c\\d|e=f\ng\rh\u0000 i";

    private static AuditEvent event(String user, String annotation, String newValue) {
        return new AuditEvent(
                "1",
                Instant.parse("2026-12-10T08:15:30Z"),
                "default",
                "op",
                user,
                "Admin",
                "Task",
                "Claim",
                "p",
                null,
                newValue,
                annotation,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    /** One RFC 5424 SD-PARAM: name="value" where value escapes only " \ ] and has no raw one of them. */
    private static final Pattern SD_PARAM = Pattern.compile("(\\w+)=\"((?:[^\"\\\\\\]]|\\\\[\"\\\\\\]nr])*)\"");

    @Test
    void rfc5424ValuesCannotCloseTheStructuredDataElementNorStartANewLine() {
        EventEncoder encoder = new EventEncoder(AuditFormat.RFC5424, SYSLOG, "2.x");

        String line = encoder.line(event(EVIL, EVIL, EVIL), true);

        assertThat(line).doesNotContain("\n").doesNotContain("\r");
        String sd = line.substring(line.indexOf('[') + 1, line.lastIndexOf(']'));
        assertThat(sd).startsWith(EventEncoder.SD_ID + " ");
        Matcher m = SD_PARAM.matcher(sd.substring(EventEncoder.SD_ID.length() + 1));
        int params = 0;
        int consumed = 0;
        while (m.find()) {
            assertThat(m.start())
                    .as("params are separated by exactly one space")
                    .isEqualTo(consumed);
            consumed = m.end() + 1;
            params++;
            if (m.group(1).equals("userId")) {
                assertThat(m.group(2)).isEqualTo("a\\\"b\\]c\\\\d|e=f\\ng\\rh\\\\u0000 i");
            }
        }
        assertThat(params).isGreaterThanOrEqualTo(6);
        assertThat(line.endsWith("]")).isTrue();
    }

    @Test
    void cefValuesCannotForgeAnotherExtensionKeyOrALine() {
        EventEncoder encoder = new EventEncoder(AuditFormat.CEF, SYSLOG, "2.x");

        String cef = encoder.line(event("bob", "x suser=root act=Delete\nCEF:0|evil|x|1|1|1|10|", "v\\"), false);

        assertThat(cef).doesNotContain("\n").doesNotContain("\r");
        // every "=" that came from the value is escaped, so no unescaped forged key can appear
        assertThat(cef).doesNotContain(" suser=root").doesNotContain(" act=Delete");
        assertThat(cef).contains("annotation\\=x suser\\=root act\\=Delete\\nCEF:0|evil|x|1|1|1|10|");
        assertThat(cef).contains("cs4=v\\\\ ").doesNotContain("cs4=v\\ ");
        assertThat(cef).startsWith("CEF:0|Operaton|Operaton BPM|2.x|Task.Claim|Task Claim|3|");
    }

    @Test
    void jsonValuesRoundTripExactlyAndStayOnOneLine() throws Exception {
        EventEncoder encoder = new EventEncoder(AuditFormat.JSON, SYSLOG, "2.x");

        String line = encoder.line(event(EVIL, EVIL, EVIL), false);

        assertThat(line).doesNotContain("\n").doesNotContain("\r");
        assertThat(new ObjectMapper().readTree(line).get("userId").asText()).isEqualTo(EVIL);
        assertThat(new ObjectMapper().readTree(line).get("annotation").asText()).isEqualTo(EVIL);
    }

    @Test
    void aJsonOrCefMessageInsideSyslogStaysOneLineSoNewlineFramingIsSafe() {
        for (AuditFormat format : new AuditFormat[] {AuditFormat.JSON, AuditFormat.CEF, AuditFormat.RFC5424}) {
            String line = new EventEncoder(format, SYSLOG, "2.x").line(event(EVIL, EVIL, EVIL), true);
            assertThat(line).as(format.name()).doesNotContain("\n").doesNotContain("\r");
        }
    }

    @Test
    void cefEscapesPipeAndBackslashInTheHeaderAndBackslashEqualsAndLineBreaksInTheExtension() {
        EventEncoder encoder = new EventEncoder(AuditFormat.CEF, SYSLOG, "2.x");
        AuditEvent e = new AuditEvent(
                "1",
                Instant.EPOCH,
                "default",
                null,
                "u|1",
                null,
                "Ta|sk\\",
                "Cl=aim",
                null,
                null,
                "a|b\\c=d\ne\rf",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);

        String cef = encoder.line(e, false);

        // header: | and \ escaped, = is literal there
        assertThat(cef).startsWith("CEF:0|Operaton|Operaton BPM|2.x|Ta\\|sk\\\\.Cl=aim|Ta\\|sk\\\\ Cl=aim|3|");
        // extension: | is literal, \ = and line breaks escaped
        assertThat(cef).contains("suser=u|1 ").contains("cs4=a|b\\\\c\\=d\\ne\\rf");
    }

    @Test
    void controlCharactersAreVisibleEscapesInCefAndRfc5424AndNeverRaw() {
        String controls = "x\u0000\u001b[31m\u0007\u007f\u0085\u2028\u2029\ty";
        for (AuditFormat format : new AuditFormat[] {AuditFormat.CEF, AuditFormat.RFC5424}) {
            String line = new EventEncoder(format, SYSLOG, "2.x").line(event(controls, controls, controls), true);
            assertThat(line.chars().filter(c -> c < 0x20 || (c >= 0x7f && c <= 0x9f) || c == 0x2028 || c == 0x2029))
                    .as(format.name())
                    .isEmpty();
            assertThat(line).as(format.name()).contains("x\\\\u0000\\\\u001b[31m\\\\u0007\\\\u007f");
        }
    }

    @Test
    void aNullEntityTypeAndTheGapEventHaveACefSeverity() {
        EventEncoder encoder = new EventEncoder(AuditFormat.CEF, SYSLOG, "2.x");
        AuditEvent noType = new AuditEvent(
                "1",
                Instant.EPOCH,
                "default",
                null,
                null,
                null,
                null,
                "Op",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        AuditEvent gap = new AuditEvent(
                "gap-x",
                Instant.EPOCH,
                "default",
                null,
                null,
                null,
                "AuditExport",
                "LateRowsBeyondOverlap",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);

        assertThat(encoder.line(noType, false)).contains("|3|");
        assertThat(encoder.line(gap, false))
                .contains("|AuditExport.LateRowsBeyondOverlap|")
                .contains("|8|");
    }
}
