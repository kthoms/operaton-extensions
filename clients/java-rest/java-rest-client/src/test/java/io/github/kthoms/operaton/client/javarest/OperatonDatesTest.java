/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OperatonDatesTest {

    @ParameterizedTest(name = "{0} is written as {1}")
    @CsvSource(
            delimiter = '|',
            value = {
                "2030-01-23T13:42:42Z|2030-01-23T13:42:42.000+0000",
                "2030-01-23T13:42:42+05:30|2030-01-23T13:42:42.000+0530",
                "2030-01-23T13:42:42-03:30|2030-01-23T13:42:42.000-0330",
                "2030-01-23T13:42:42.000+02:00|2030-01-23T13:42:42.000+0200",
                "2030-01-23T13:42:42.123456+02:00|2030-01-23T13:42:42.123+0200",
                "2030-01-23T13:42:42.999999999+02:00|2030-01-23T13:42:42.999+0200",
                "2030-01-23T13:42:42.100+02:00|2030-01-23T13:42:42.100+0200",
                "1969-12-31T23:59:59.999999+00:00|1969-12-31T23:59:59.999+0000",
                "1900-01-01T00:00:00.5-01:00|1900-01-01T00:00:00.500-0100",
                "0099-06-01T10:00:00Z|0099-06-01T10:00:00.000+0000"
            })
    void formatWritesTheEnginesOneForm(String input, String expected) {
        assertThat(OperatonDates.format(OffsetDateTime.parse(input))).isEqualTo(expected);
    }

    @Test
    void formatCutsFinerDigitsOffTowardsThePastAndDoesNotRound() {
        OffsetDateTime beforeEpoch = Instant.ofEpochSecond(-1, 999_999_999).atOffset(ZoneOffset.UTC);
        assertThat(OperatonDates.format(beforeEpoch)).isEqualTo("1969-12-31T23:59:59.999+0000");
        OffsetDateTime justBeforeASecond = OffsetDateTime.parse("2030-01-01T00:00:00.9996Z");
        assertThat(OperatonDates.format(justBeforeASecond)).isEqualTo("2030-01-01T00:00:00.999+0000");
    }

    @ParameterizedTest(name = "{0} is read")
    @CsvSource(
            delimiter = '|',
            value = {
                "2030-01-23T13:42:42.000+0200|2030-01-23T11:42:42Z",
                "2030-01-23T13:42:42.000+02:00|2030-01-23T11:42:42Z",
                "2030-01-23T11:42:42.000Z|2030-01-23T11:42:42Z",
                "2030-01-23T11:42:42Z|2030-01-23T11:42:42Z",
                "2030-01-23T11:42:42+02|2030-01-23T09:42:42Z",
                "2030-01-23T11:42:42.1Z|2030-01-23T11:42:42.1Z",
                "2030-01-23T11:42:42.123456789+0530|2030-01-23T06:12:42.123456789Z"
            })
    void parseReadsWhatTheEngineAndOtherToolsWrite(String input, String expectedInstant) {
        assertThat(OperatonDates.parse(input).toInstant())
                .isEqualTo(OffsetDateTime.parse(expectedInstant).toInstant());
    }

    @Test
    void parseKeepsTheOffsetOfTheText() {
        assertThat(OperatonDates.parse("2030-01-23T13:42:42.000+0530").getOffset())
                .isEqualTo(ZoneOffset.ofHoursMinutes(5, 30));
    }

    @ParameterizedTest(name = "\"{0}\" is refused")
    @CsvSource(
            delimiter = '|',
            value = {
                "2030-01-23T13:42:42",
                "2030-01-23T13:42:42.000",
                "2030-01-23",
                "2030-01-23T13:42+0200",
                "13:42:42+0200",
                "2030-01-23 13:42:42+0200",
                "2030-13-23T13:42:42+0200",
                "2030-01-23T13:42:42.0000000000Z",
                "garbage"
            })
    void parseRefusesWhatIsNotADateWithATimeAndAnOffset(String input) {
        assertThatThrownBy(() -> OperatonDates.parse(input)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theJacksonModuleWritesAndReadsTheSameForm() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(OperatonDates.module());
        OffsetDateTime value = OffsetDateTime.parse("2030-01-23T13:42:42.123456+05:30");
        assertThat(mapper.writeValueAsString(value)).isEqualTo("\"2030-01-23T13:42:42.123+0530\"");
        assertThat(mapper.readValue("\"2030-01-23T13:42:42.123+0530\"", OffsetDateTime.class))
                .isEqualTo(OffsetDateTime.parse("2030-01-23T13:42:42.123+05:30"));
        assertThatThrownBy(() -> mapper.readValue("\"2030-01-23T13:42:42\"", OffsetDateTime.class))
                .hasMessageContaining("2030-01-23T13:42:42");
        assertThatThrownBy(() -> mapper.readValue("1234567890", OffsetDateTime.class))
                .isInstanceOf(Exception.class);
    }

    @Test
    void anOffsetWithSecondsIsWrittenAsTheSameInstantInUtc() {
        java.time.OffsetDateTime berlinMeanTime = java.time.OffsetDateTime.of(
                1890, 5, 1, 12, 0, 0, 0, java.time.ZoneOffset.ofHoursMinutesSeconds(0, 53, 28));

        String text = OperatonDates.format(berlinMeanTime);

        assertThat(text).endsWith("+0000");
        assertThat(OperatonDates.parse(text).toInstant()).isEqualTo(berlinMeanTime.toInstant());
    }
}
