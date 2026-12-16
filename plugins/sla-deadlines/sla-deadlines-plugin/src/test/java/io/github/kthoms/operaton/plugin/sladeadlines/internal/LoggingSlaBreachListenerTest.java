/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreach;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaScope;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class LoggingSlaBreachListenerTest {

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(LoggingSlaBreachListener.class);

    @BeforeEach
    void attach() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
    }

    private static SlaBreach breach(String businessKey, String taskName) {
        return new SlaBreach(
                "default",
                SlaScope.TASK,
                "first-response",
                "PT4H",
                "support-ticket",
                "support-ticket:1:7",
                "1504",
                businessKey,
                null,
                "triage",
                "1511",
                taskName,
                "alice",
                Instant.parse("2026-03-06T14:00:00Z"),
                Instant.parse("2026-03-06T14:00:30Z"));
    }

    @Test
    void logsOneWarnLineWithEveryKeyOfTheBreach() {
        new LoggingSlaBreachListener().onBreach(breach("T-1001", "Triage ticket"));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage())
                    .isEqualTo("sla.breach sla=first-response scope=TASK engine=default"
                            + " processDefinitionKey=support-ticket processInstanceId=1504 businessKey=T-1001"
                            + " activityId=triage taskId=1511 taskName=\"Triage ticket\" assignee=alice tenantId=-"
                            + " duration=PT4H deadline=2026-03-06T14:00:00Z detectedAt=2026-03-06T14:00:30Z"
                            + " overdue=PT30S");
        });
    }

    @Test
    void aHostileBusinessKeyCannotForgeALogLine() {
        new LoggingSlaBreachListener().onBreach(breach("T-1\nWARN sla.breach sla=forged", "x\"y"));

        assertThat(appender.list).singleElement().satisfies(event -> {
            String message = event.getFormattedMessage();
            assertThat(message).doesNotContain("\n").doesNotContain("\r");
            assertThat(message).contains("businessKey=\"T-1\\u000aWARN sla.breach sla=forged\"");
            assertThat(message).contains("taskName=\"x\\\"y\"");
        });
    }
}
