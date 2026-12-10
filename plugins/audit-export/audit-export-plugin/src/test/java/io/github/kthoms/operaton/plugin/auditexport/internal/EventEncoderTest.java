/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.plugin.auditexport.AuditEvent;
import io.github.kthoms.operaton.plugin.auditexport.AuditFormat;
import java.time.Instant;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class EventEncoderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode parse(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException("not JSON: " + json, e);
        }
    }

    private static final SyslogSettings SYSLOG = new SyslogSettings(13, 5, "operaton", "node-1");

    private static AuditEvent event(String id, String property, String orgValue, String newValue) {
        return new AuditEvent(
                id,
                Instant.parse("2026-12-10T08:15:30.123Z"),
                "default",
                "op-7",
                "alice",
                "Admin",
                "Authorization",
                "Create",
                property,
                orgValue,
                newValue,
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
    }

    @Test
    void jsonIsAnObjectWithTheFieldsAndWithoutNulls() {
        EventEncoder encoder = new EventEncoder(AuditFormat.JSON, null, null);

        JsonNode json = parse(encoder.line(event("42", "permissions", null, "READ"), false));

        assertThat(json.get("id").asText()).isEqualTo("42");
        assertThat(json.get("timestamp").asText()).isEqualTo("2026-12-10T08:15:30.123Z");
        assertThat(json.get("userId").asText()).isEqualTo("alice");
        assertThat(json.get("entityType").asText()).isEqualTo("Authorization");
        assertThat(json.get("newValue").asText()).isEqualTo("READ");
        assertThat(json.has("orgValue")).isFalse();
        assertThat(json.has("taskId")).isFalse();
    }

    @Test
    void jsonEscapesQuotesBackslashesControlCharactersAndKeepsUnicode() {
        EventEncoder encoder = new EventEncoder(AuditFormat.JSON, null, null);
        String nasty = "a\"b\\c\nd\te\u0001f ä€";

        JsonNode json = parse(encoder.line(event("1", "p", null, nasty), false));

        assertThat(json.get("newValue").asText()).isEqualTo(nasty);
    }

    @Test
    void anHttpJsonBodyIsAnArrayOfTheBatch() {
        EventEncoder encoder = new EventEncoder(AuditFormat.JSON, null, null);

        JsonNode array = parse(encoder.httpBody(List.of(event("1", "a", null, "x"), event("2", "b", null, "y"))));

        assertThat(array).hasSize(2);
        assertThat(array.get(1).get("id").asText()).isEqualTo("2");
        assertThat(encoder.httpContentType()).isEqualTo("application/json");
    }

    @Test
    void cefHasTheHeaderSeverityAndEscapedExtension() {
        EventEncoder encoder = new EventEncoder(AuditFormat.CEF, null, "2.2.2");

        String cef = encoder.line(event("42", "permissions", "a=b", "x\\y|z"), false);

        assertThat(cef)
                .startsWith("CEF:0|Operaton|Operaton BPM|2.2.2|Authorization.Create|Authorization Create|5|")
                .contains("rt=" + Instant.parse("2026-12-10T08:15:30.123Z").toEpochMilli())
                .contains("externalId=42")
                .contains("suser=alice")
                .contains("act=Create")
                .contains("cat=Admin")
                .contains("cs3Label=orgValue cs3=a\\=b")
                .contains("cs4Label=newValue cs4=x\\\\y|z")
                .doesNotContain("\n");
    }

    @Test
    void cefHeaderFieldsEscapePipesAndBackslashes() {
        EventEncoder encoder = new EventEncoder(AuditFormat.CEF, null, "1|2\\3");

        assertThat(encoder.line(event("1", null, null, null), false)).contains("|Operaton BPM|1\\|2\\\\3|");
    }

    private static final Pattern RFC5424 = Pattern.compile(
            "^<(\\d+)>1 (\\S+) (\\S+) (\\S+) (\\S+) (\\S+) \\[operatonAudit@32473 (.*)\\]( .*)?$", Pattern.DOTALL);

    @Test
    void rfc5424LineHasTheHeaderStructuredDataAndNoMessage() {
        EventEncoder encoder = new EventEncoder(AuditFormat.RFC5424, SYSLOG, null);

        String line = encoder.line(event("42", "perm\"i]ssions", null, "a\\b\nc"), false);

        Matcher m = RFC5424.matcher(line);
        assertThat(m.matches()).as(line).isTrue();
        assertThat(m.group(1)).isEqualTo("109"); // facility 13 * 8 + severity 5
        assertThat(m.group(2)).isEqualTo("2026-12-10T08:15:30.123Z");
        assertThat(m.group(3)).isEqualTo("node-1");
        assertThat(m.group(4)).isEqualTo("operaton");
        assertThat(m.group(5)).isEqualTo("-");
        assertThat(m.group(6)).isEqualTo("Authorization.Create");
        assertThat(m.group(8)).isNull();
        assertThat(m.group(7))
                .contains("id=\"42\"")
                .contains("userId=\"alice\"")
                .contains("property=\"perm\\\"i\\]ssions\"")
                .contains("newValue=\"a\\\\b\\nc\"");
        assertThat(line).doesNotContain("\n");
    }

    private static final Pattern RFC5424_NO_SD =
            Pattern.compile("^<(\\d+)>1 (\\S+) (\\S+) (\\S+) (\\S+) (\\S+) - (.*)$", Pattern.DOTALL);

    @Test
    void jsonAndCefOverSyslogCarryTheTextAsTheMessageAndTheFieldsOnlyOnce() {
        EventEncoder json = new EventEncoder(AuditFormat.JSON, SYSLOG, null);
        EventEncoder cef = new EventEncoder(AuditFormat.CEF, SYSLOG, "2.2.2");
        AuditEvent e = event("42", "p", null, "v");

        Matcher j = RFC5424_NO_SD.matcher(json.line(e, true));
        Matcher c = RFC5424_NO_SD.matcher(cef.line(e, true));

        assertThat(j.matches()).isTrue();
        assertThat(parse(j.group(7)).get("id").asText()).isEqualTo("42");
        assertThat(json.line(e, true)).doesNotContain(EventEncoder.SD_ID);
        assertThat(c.matches()).isTrue();
        assertThat(c.group(7)).startsWith("CEF:0|");
        assertThat(cef.line(e, true)).doesNotContain(EventEncoder.SD_ID);
    }

    @Test
    void theMessageIdIsAtMost32PrintableCharacters() {
        EventEncoder encoder = new EventEncoder(AuditFormat.RFC5424, SYSLOG, null);
        AuditEvent e = new AuditEvent(
                "1",
                Instant.EPOCH,
                "default",
                null,
                null,
                null,
                "An Entity With Spaces And A Very Long Name Exceeding",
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

        Matcher m = RFC5424.matcher(encoder.line(e, false));

        assertThat(m.matches()).isTrue();
        assertThat(m.group(6)).hasSize(32).matches("[\\x21-\\x7e]+");
    }

    @Test
    void syslogHeaderValuesAreValidated() {
        assertThatThrownBy(() -> new SyslogSettings(24, 5, "a", "h")).hasMessageContaining("syslogFacility");
        assertThatThrownBy(() -> new SyslogSettings(1, 8, "a", "h")).hasMessageContaining("syslogSeverity");
        assertThatThrownBy(() -> new SyslogSettings(1, 1, "has space", "h")).hasMessageContaining("syslogAppName");
        assertThatThrownBy(() -> new SyslogSettings(1, 1, "a", "")).hasMessageContaining("syslogHostname");
    }

    @Test
    void formatNamesAreParsedLeniently() {
        assertThat(AuditFormat.parse(" RFC-5424 ")).isEqualTo(AuditFormat.RFC5424);
        assertThat(AuditFormat.parse("cef")).isEqualTo(AuditFormat.CEF);
        assertThatThrownBy(() -> AuditFormat.parse("xml"))
                .hasMessageContaining("format is unknown")
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain("xml"));
    }
}
