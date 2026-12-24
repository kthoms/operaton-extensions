/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import software.amazon.awssdk.services.scheduler.model.ActionAfterCompletion;
import software.amazon.awssdk.services.scheduler.model.GetScheduleResponse;
import software.amazon.awssdk.services.scheduler.model.ResourceNotFoundException;

/** {@code eventbridge-schedule}, as connector and as delegate, in a real engine against the Scheduler in LocalStack. */
class ScheduleEngineTest {

    static final String SCHEDULE = "eventbridge-schedule";
    static final String TARGET = "arn:aws:sqs:us-east-1:000000000000:delivery-checks";
    static final String ROLE = "arn:aws:iam::000000000000:role/scheduler-invoke";
    static final AwsEventbridgePlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static Map<String, Object> variables(String name, String mode) {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("name", name);
        variables.put(
                "at",
                Instant.now()
                        .plus(7, ChronoUnit.DAYS)
                        .truncatedTo(ChronoUnit.SECONDS)
                        .toString());
        variables.put("targetArn", TARGET);
        variables.put("roleArn", ROLE);
        variables.put("input", Map.of("orderId", "o-1"));
        variables.put("description", "check the delivery of order o-1");
        variables.put("deliveryMode", mode);
        return EngineSupport.variables(EngineSupport.scheduleInputs(), variables);
    }

    private static ProcessInstance run(boolean connector, Map<String, Object> variables, Map<String, String> outputs) {
        String key = !connector
                ? "schedule-delegate"
                : outputs.isEmpty() ? "schedule-connector" : "schedule-connector-outputs";
        return ProcessSupport.start(
                engine.getProcessEngine(), ProcessSupport.deploy(engine.getProcessEngine(), key), variables);
    }

    @Test
    void immediateDelegateCreatesAOneOffScheduleAndWritesItsArn() {
        String name = LocalStackSupport.uniqueName("check");
        Map<String, Object> variables = variables(name, "IMMEDIATE");

        ProcessInstance instance = run(false, variables, Map.of());

        GetScheduleResponse schedule = LocalStackSupport.scheduler().getSchedule(b -> b.name(name));
        Instant at = Instant.parse((String) variables.get("at"));
        assertThat(schedule.scheduleExpression())
                .isEqualTo("at(" + at.toString().substring(0, 19) + ")");
        assertThat(schedule.target().arn()).isEqualTo(TARGET);
        assertThat(schedule.target().roleArn()).isEqualTo(ROLE);
        assertThat(schedule.target().input()).isEqualTo("{\"orderId\":\"o-1\"}");
        assertThat(schedule.actionAfterCompletion()).isEqualTo(ActionAfterCompletion.DELETE);
        assertThat(schedule.description()).isEqualTo("check the delivery of order o-1");
        assertThat((String) ProcessSupport.variable(engine.getProcessEngine(), instance, "eventbridgeScheduleArn"))
                .isEqualTo(schedule.arn());
    }

    @Test
    void immediateDelegateCreatesTheScheduleInTheGivenGroupAndKeepsItAfterCompletion() {
        String group = LocalStackSupport.uniqueName("group");
        LocalStackSupport.scheduler().createScheduleGroup(b -> b.name(group));
        String name = LocalStackSupport.uniqueName("check-group");
        Map<String, Object> variables = variables(name, "IMMEDIATE");
        variables.put("group", group);
        variables.put("actionAfterCompletion", "NONE");

        run(false, variables, Map.of());

        GetScheduleResponse schedule =
                LocalStackSupport.scheduler().getSchedule(b -> b.name(name).groupName(group));
        assertThat(schedule.groupName()).isEqualTo(group);
        assertThat(schedule.actionAfterCompletion()).isEqualTo(ActionAfterCompletion.NONE);
    }

    @Test
    void immediateDelegateWritesTheArnUnderTheConfiguredResultPrefix() {
        String name = LocalStackSupport.uniqueName("check-prefix");
        String id = ProcessSupport.deploy(engine.getProcessEngine(), "schedule-delegate-prefix");

        ProcessInstance instance = ProcessSupport.start(engine.getProcessEngine(), id, variables(name, "IMMEDIATE"));

        assertThat((String) ProcessSupport.variable(engine.getProcessEngine(), instance, "shipScheduleArn"))
                .isEqualTo(LocalStackSupport.scheduler()
                        .getSchedule(b -> b.name(name))
                        .arn());
        assertThat(ProcessSupport.variable(engine.getProcessEngine(), instance, "eventbridgeScheduleArn"))
                .isNull();
    }

    @Test
    void immediateConnectorReturnsTheArn() {
        String name = LocalStackSupport.uniqueName("check-connector");

        ProcessInstance instance = run(true, variables(name, "IMMEDIATE"), Map.of("arn", "${scheduleArn}"));

        assertThat((String) ProcessSupport.variable(engine.getProcessEngine(), instance, "arn"))
                .isEqualTo(LocalStackSupport.scheduler()
                        .getSchedule(b -> b.name(name))
                        .arn());
    }

    @Test
    void afterCommitConnectorCreatesTheScheduleOnceTheTransactionCommitted() {
        String name = LocalStackSupport.uniqueName("check-after");

        run(true, variables(name, "AFTER_COMMIT"), Map.of());

        Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> exists(name));
    }

    @Test
    void nothingIsScheduledWhenTheTransactionRollsBack() {
        String name = LocalStackSupport.uniqueName("check-rollback");
        String id = ProcessSupport.deploy(engine.getProcessEngine(), "schedule-connector-then-fail");

        assertThatThrownBy(() -> ProcessSupport.start(engine.getProcessEngine(), id, variables(name, "AFTER_COMMIT")))
                .hasMessageContaining("the process step failed after the put");

        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey(id)
                        .count())
                .isZero();
        // the sender thread would have created it within moments of a commit: it must stay absent for longer than that
        Awaitility.await()
                .during(Duration.ofSeconds(3))
                .atMost(Duration.ofSeconds(10))
                .until(() -> !exists(name));
    }

    private static boolean exists(String name) {
        try {
            return LocalStackSupport.scheduler().getSchedule(b -> b.name(name)) != null;
        } catch (ResourceNotFoundException e) {
            return false;
        }
    }

    @Test
    void aScheduleThatExistsAlreadyFailsTheImmediateStepAndNamesTheCode() {
        String name = LocalStackSupport.uniqueName("check-twice");
        run(false, variables(name, "IMMEDIATE"), Map.of());

        assertThatThrownBy(() -> run(false, variables(name, "IMMEDIATE"), Map.of()))
                .hasMessageContaining("CreateSchedule failed")
                .hasMessageContaining("exists already")
                .hasMessageContaining("ConflictException");
    }

    @Test
    void aBadNameFailsBeforeTheCallWithoutQuotingIt() {
        assertThatThrownBy(() -> run(false, variables("bad name with spaces secret-value-9", "IMMEDIATE"), Map.of()))
                .hasMessageContaining("the schedule name must be 1 to 64 characters")
                .hasMessageNotContaining("secret-value-9");
    }
}
