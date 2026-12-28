/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awseventbridge.outbound.EventBatch;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.EventEntry;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.Limits;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.ScheduleSpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Every size, count and nesting that comes from a process is bounded: the cap passes, the cap plus one fails. */
class LimitsTest {

    private static final Limits DEFAULTS = Limits.defaults();

    private static EventEntry event(String detail) {
        return new EventEntry(null, "s", "t", detail, List.of(), null, null);
    }

    private static String nested(int depth) {
        return "{\"a\":".repeat(depth - 1) + "{}" + "}".repeat(depth - 1);
    }

    @Test
    void theNumberOfEventsOfACallIsBounded() {
        for (int max : new int[] {1, 3, 10}) {
            Limits limits = new Limits(max, DEFAULTS.maxRequestBytes(), 10, 64, 8192);
            assertThatCode(() -> EventBatch.of(events(max), limits)).doesNotThrowAnyException();
            assertThatThrownBy(() -> EventBatch.of(events(max + 1), limits))
                    .isInstanceOf(AwsEventbridgeException.class)
                    .hasMessageContaining("max-entries");
        }
    }

    private static List<EventEntry> events(int count) {
        List<EventEntry> events = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            events.add(event("{}"));
        }
        return events;
    }

    @Test
    void theServiceLimitOfTenEventsIsTheCeilingOfTheSetting() {
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        config.setMaxEntries(11);
        assertThatThrownBy(() -> new AwsEventbridgeRegistry(config))
                .hasMessageContaining("max-entries must be between 1 and 10");
    }

    @Test
    void theBytesOfACallAreCountedAsTheServiceCountsThemAndBounded() {
        // source "s" (1) + detail type "t" (1) + the detail (18) + 2 resources of 14 bytes + a time (14)
        String detail = "{\"k\":\"" + "x".repeat(10) + "\"}";
        long size = 1 + 1 + 18 + 28 + 14;
        EventEntry entry = new EventEntry(
                null, "s", "t", detail, List.of("arn:aws:s3:::a", "arn:aws:s3:::b"), Instant.EPOCH, null);
        assertThat(entry.bytes()).isEqualTo(size);
        Limits exact = new Limits(10, (int) entry.bytes(), 10, 64, 8192);
        Limits oneLess = new Limits(10, (int) entry.bytes() - 1, 10, 64, 8192);

        assertThatCode(() -> EventBatch.of(List.of(entry), exact)).doesNotThrowAnyException();
        assertThatThrownBy(() -> EventBatch.of(List.of(entry), oneLess)).hasMessageContaining("max-request-bytes");
    }

    @Test
    void multiByteCharactersAreCountedAsUtf8Bytes() {
        EventEntry entry = event("{\"k\":\"\u00e4\u20ac\"}");
        // 1 + 1 + (6 + 2 + 3 + 2) bytes
        assertThat(entry.bytes()).isEqualTo(2 + 13);
    }

    @Test
    void theBytesOfTheWholeCallAreBoundedNotOnlyThoseOfOneEvent() {
        Limits limits = new Limits(10, 3 * (int) event("{}").bytes(), 10, 64, 8192);

        assertThatCode(() -> EventBatch.of(events(3), limits)).doesNotThrowAnyException();
        assertThatThrownBy(() -> EventBatch.of(events(4), limits)).hasMessageContaining("max-request-bytes");
    }

    @Test
    void theResourcesOfAnEventAreBounded() {
        Limits limits = new Limits(10, DEFAULTS.maxRequestBytes(), 2, 64, 8192);
        List<String> two = List.of("arn:aws:s3:::a", "arn:aws:s3:::b");
        List<String> three = List.of("arn:aws:s3:::a", "arn:aws:s3:::b", "arn:aws:s3:::c");

        assertThatCode(() -> EventBatch.of(List.of(new EventEntry(null, "s", "t", "{}", two, null, null)), limits))
                .doesNotThrowAnyException();
        assertThatThrownBy(
                        () -> EventBatch.of(List.of(new EventEntry(null, "s", "t", "{}", three, null, null)), limits))
                .hasMessageContaining("max-resources");
    }

    @Test
    void aResourceThatIsNoArnIsRefusedWithoutQuotingIt() {
        EventEntry entry = new EventEntry(null, "s", "t", "{}", List.of("not-an-arn-secret-5"), null, null);

        assertThatThrownBy(() -> EventBatch.of(List.of(entry), DEFAULTS))
                .hasMessageContaining("every resource must be an ARN")
                .hasMessageNotContaining("secret-5");
    }

    @Test
    void theNestingOfADetailIsBoundedAtTheConfiguredDepth() {
        Limits limits = new Limits(10, DEFAULTS.maxRequestBytes(), 10, 5, 8192);

        assertThatCode(() -> EventBatch.of(List.of(event(nested(5))), limits)).doesNotThrowAnyException();
        assertThatThrownBy(() -> EventBatch.of(List.of(event(nested(6))), limits))
                .hasMessageContaining("max-detail-depth");
    }

    @Test
    void aVeryDeepDetailFailsWithTheExceptionNotAStackOverflow() {
        assertThatThrownBy(() -> EventBatch.of(List.of(event(nested(10_000))), DEFAULTS))
                .isInstanceOf(AwsEventbridgeException.class)
                .hasMessageContaining("max-detail-depth");
    }

    @Test
    void aDetailThatIsNotExactlyOneObjectIsRefused() {
        for (String detail : new String[] {"[1]", "\"text\"", "42", "{} {}", "{\"a\":1} trailing", "{\"a\":"}) {
            assertThatThrownBy(() -> EventBatch.of(List.of(event(detail)), DEFAULTS))
                    .isInstanceOf(AwsEventbridgeException.class)
                    .hasMessageContaining("the detail of event 0");
        }
    }

    @Test
    void theInputOfAScheduleIsBoundedInBytes() {
        String at = "2030-01-01T00:00:00Z";
        String arn = "arn:aws:sqs:us-east-1:000000000000:q";
        String input = "{\"k\":\"" + "x".repeat(10) + "\"}";
        Limits exact = new Limits(10, 1000, 10, 64, input.length());
        Limits oneLess = new Limits(10, 1000, 10, 64, input.length() - 1);

        assertThatCode(() -> ScheduleSpec.of("n", null, Instant.parse(at), arn, arn, input, null, null, exact))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> ScheduleSpec.of("n", null, Instant.parse(at), arn, arn, input, null, null, oneLess))
                .hasMessageContaining("max-schedule-input-bytes");
    }

    @Test
    void theNameOfAScheduleIsBoundedAtSixtyFourCharacters() {
        String arn = "arn:aws:sqs:us-east-1:000000000000:q";
        Instant at = Instant.parse("2030-01-01T00:00:00Z");

        assertThatCode(() -> ScheduleSpec.of("n".repeat(64), null, at, arn, arn, null, null, null, DEFAULTS))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> ScheduleSpec.of("n".repeat(65), null, at, arn, arn, null, null, null, DEFAULTS))
                .hasMessageContaining("1 to 64 characters");
    }

    @Test
    void theClientTokenOfAScheduleIsDeterministicAndDependsOnEveryPart() {
        String arn = "arn:aws:sqs:us-east-1:000000000000:q";
        Instant at = Instant.parse("2030-01-01T00:00:00Z");
        ScheduleSpec first = ScheduleSpec.of("n", null, at, arn, arn, "{}", null, null, DEFAULTS);
        ScheduleSpec same = ScheduleSpec.of("n", null, at, arn, arn, "{}", null, null, DEFAULTS);
        ScheduleSpec otherTime = ScheduleSpec.of("n", null, at.plusSeconds(1), arn, arn, "{}", null, null, DEFAULTS);

        assertThat(first.clientToken()).isEqualTo(same.clientToken()).matches("[A-Za-z0-9_-]{1,64}");
        assertThat(otherTime.clientToken()).isNotEqualTo(first.clientToken());
    }
}
