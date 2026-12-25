/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsAction;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.ScheduleAction;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The confused-deputy guard: what a call may name as schedule target, schedule role and event bus is limited by
 * configuration when the operator sets a list, and the refusal never quotes the value that was given. The per-call bus
 * has the shape check of the configured default.
 */
class AllowlistTest {

    private static final String QUEUE = "arn:aws:sqs:eu-central-1:123456789012:delivery-checks";
    private static final String ROLE = "arn:aws:iam::123456789012:role/scheduler-invoke";

    private static AwsEventbridgeConfig config() {
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        config.setRegion("eu-central-1");
        config.setAccessKey("a");
        config.setSecretKey("b");
        return config;
    }

    private static Map<String, Object> schedule(String target, String role) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("name", "n");
        parameters.put("at", Instant.now().plusSeconds(3600).toString());
        parameters.put("targetArn", target);
        parameters.put("roleArn", role);
        return parameters;
    }

    private static Map<String, Object> event(String bus) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("source", "s");
        parameters.put("detailType", "t");
        parameters.put("detail", "{}");
        if (bus != null) {
            parameters.put("eventBus", bus);
        }
        return parameters;
    }

    private static void buildSchedule(AwsEventbridgeRegistry registry, Map<String, Object> parameters) {
        ScheduleAction.buildSpec(
                registry, new io.github.kthoms.operaton.connector.awseventbridge.internal.Params("t", parameters));
    }

    private static void buildEvent(AwsEventbridgeRegistry registry, Map<String, Object> parameters) {
        PutEventsAction.buildBatch(
                registry, new io.github.kthoms.operaton.connector.awseventbridge.internal.Params("t", parameters));
    }

    @Test
    void withoutListsAnyValidTargetRoleAndBusIsAccepted() {
        try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(config())) {
            assertThatCode(() -> buildSchedule(registry, schedule("arn:aws:lambda:us-east-1:999:function:any", ROLE)))
                    .doesNotThrowAnyException();
            assertThatCode(() -> buildEvent(registry, event("any-bus"))).doesNotThrowAnyException();
        }
    }

    @Test
    void aTargetOutsideThePatternsIsRefusedWithoutEchoingIt() {
        AwsEventbridgeConfig config = config();
        config.setAllowedTargetArnPatterns(
                List.of("arn:aws:sqs:eu-central-1:123456789012:delivery-*", "arn:aws:sns:*:123456789012:*"));
        try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(config)) {
            assertThatCode(() -> buildSchedule(registry, schedule(QUEUE, ROLE))).doesNotThrowAnyException();
            assertThatCode(() -> buildSchedule(registry, schedule("arn:aws:sns:us-west-2:123456789012:topic", ROLE)))
                    .doesNotThrowAnyException();
            for (String other : List.of(
                    "arn:aws:lambda:eu-central-1:123456789012:function:secret-fn-77",
                    "arn:aws:sqs:eu-central-1:999999999999:delivery-checks",
                    "arn:aws:sqs:eu-central-1:123456789012:other-queue")) {
                assertThatThrownBy(() -> buildSchedule(registry, schedule(other, ROLE)))
                        .isInstanceOf(AwsEventbridgeException.class)
                        .hasMessage(
                                "eventbridge-schedule: the target ARN is not allowed by allowed-target-arn-patterns");
            }
        }
    }

    @Test
    void aRoleThatIsNotListedIsRefusedWithoutEchoingIt() {
        AwsEventbridgeConfig config = config();
        config.setAllowedRoleArns(List.of(ROLE));
        try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(config)) {
            assertThatCode(() -> buildSchedule(registry, schedule(QUEUE, ROLE))).doesNotThrowAnyException();
            assertThatThrownBy(() ->
                            buildSchedule(registry, schedule(QUEUE, "arn:aws:iam::123456789012:role/admin-secret-88")))
                    .isInstanceOf(AwsEventbridgeException.class)
                    .hasMessage("eventbridge-schedule: the role ARN is not on allowed-role-arns");
        }
    }

    @Test
    void aBusThatIsNotListedIsRefusedWithoutEchoingItAndTheConfiguredDefaultIsExempt() {
        AwsEventbridgeConfig config = config();
        config.setAllowedEventBuses(List.of("orders"));
        config.setDefaultEventBus("internal-default");
        try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(config)) {
            assertThatCode(() -> buildEvent(registry, event("orders"))).doesNotThrowAnyException();
            assertThatCode(() -> buildEvent(registry, event(null))).doesNotThrowAnyException();
            assertThatThrownBy(() -> buildEvent(registry, event("partner-secret-bus-55")))
                    .isInstanceOf(AwsEventbridgeException.class)
                    .hasMessage("eventbridge-put-events: the event bus is not on allowed-event-buses");
        }
    }

    @Test
    void theEventBusOfACallHasTheShapeCheckOfTheConfiguredDefault() {
        try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(config())) {
            for (String bad : List.of("bad bus secret-99", "bus\nname", "a*b", "x".repeat(257))) {
                assertThatThrownBy(() -> buildEvent(registry, event(bad)))
                        .isInstanceOf(AwsEventbridgeException.class)
                        .hasMessage("eventbridge-put-events: parameter 'eventBus' is not an event bus name or ARN");
            }
            assertThatThrownBy(() -> buildEvent(
                            registry,
                            Map.of(
                                    "events",
                                    List.of(Map.of(
                                            "source", "s", "detailType", "t", "detail", "{}", "eventBus", "bad bus")))))
                    .isInstanceOf(AwsEventbridgeException.class)
                    .hasMessageContaining("is not an event bus name or ARN");
        }
    }

    @Test
    void theListsAreValidatedAtStartupNamingTheSetting() {
        refused(c -> c.setAllowedTargetArnPatterns(List.of("not-an-arn")), "allowed-target-arn-patterns");
        refused(c -> c.setAllowedTargetArnPatterns(List.of("arn:aws:sqs:*", " ")), "allowed-target-arn-patterns");
        refused(c -> c.setAllowedRoleArns(List.of("arn:aws:iam::1:role/*")), "allowed-role-arns");
        refused(c -> c.setAllowedRoleArns(List.of("arn:aws:iam::1:role/a\nb")), "allowed-role-arns");
        refused(c -> c.setAllowedEventBuses(List.of("bad bus")), "allowed-event-buses");
    }

    private static void refused(java.util.function.Consumer<AwsEventbridgeConfig> change, String setting) {
        AwsEventbridgeConfig config = config();
        change.accept(config);
        assertThatThrownBy(() -> new AwsEventbridgeRegistry(config))
                .isInstanceOf(AwsEventbridgeException.class)
                .hasMessageStartingWith(setting + " must hold only")
                .hasMessageNotContaining("not-an-arn");
    }

    @Test
    void theGlobMatchesStarAsAnyRunAndEverythingElseLiterally() {
        assertThat(AwsEventbridgeConfig.globMatches("arn:aws:sqs:*:1:q", "arn:aws:sqs:eu:1:q"))
                .isTrue();
        assertThat(AwsEventbridgeConfig.globMatches("arn:aws:sqs:*:1:q", "arn:aws:sqs:eu:1:q2"))
                .isFalse();
        assertThat(AwsEventbridgeConfig.globMatches("*", "anything")).isTrue();
        assertThat(AwsEventbridgeConfig.globMatches("a*b*c", "aXbYbZc")).isTrue();
        assertThat(AwsEventbridgeConfig.globMatches("a.c", "abc")).isFalse();
        assertThat(AwsEventbridgeConfig.globMatches("abc", "abcd")).isFalse();
        assertThat(AwsEventbridgeConfig.globMatches("abc*", "abc")).isTrue();
    }
}
