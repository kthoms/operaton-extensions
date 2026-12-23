/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;

/**
 * The class of the default idempotency key derived inside an engine job, one row per way a job runs the same step more
 * than once: every key of one run is distinct (i), and the retry of the failed job derives the same sequence of keys
 * (ii). A real embedded engine of the build's Operaton version runs every row.
 */
class DefaultIdempotencyKeyClassTest extends AbstractWhatsappTest {

    /** One way a single job runs a sending step several times; {@code start} returns the id of that job. */
    enum Row {
        MULTI_INSTANCE_TASK(3, test -> test.startAndTakeJob("kc-mi-task")),
        LOOP_THROUGH_A_GATEWAY(3, test -> test.startAndTakeJob("kc-loop")),
        MULTI_INSTANCE_CALL_ACTIVITY(3, test -> test.startAndTakeJob("kc-mi-call")),
        CALLED_MULTI_INSTANCE_CALLED_TWICE(6, test -> test.startAndTakeJob("kc-call-twice")),
        SIGNAL_THROW_CONTINUES_THREE_INSTANCES(3, test -> {
            FailAtCall.arm(3);
            for (int i = 0; i < 3; i++) {
                test.runtime().startProcessInstanceByKey("kc-receiver");
            }
            return test.startAndTakeJob("kc-thrower");
        }),
        TIMER_START_SENDS_TWICE(
                2,
                test -> test.management()
                        .createJobQuery()
                        .processDefinitionKey("kc-timer-start")
                        .singleResult()
                        .getId());

        final int keys;
        final Function<DefaultIdempotencyKeyClassTest, String> start;

        Row(int keys, Function<DefaultIdempotencyKeyClassTest, String> start) {
            this.keys = keys;
            this.start = start;
        }
    }

    @BeforeEach
    void prepare() {
        startEngine(config());
        deploy("wa-key-class.bpmn");
        FailOnceDelegate.CALLS.set(0);
        FailAtCall.arm(0);
        KeyRecorder.take();
        wiremock.stubFor(sendRequest().willReturn(accepted("wamid.CLASS", Fixtures.PHONE)));
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void everyKeyOfOneJobIsDistinctAndTheRetryDerivesTheSameKeys(Row row) {
        String job = row.start.apply(this);

        List<String> first = failingRun(job);

        assertThat(first).as("(i) one key per send in the job").hasSize(row.keys);
        assertThat(first).as("(i) the keys of one run are pairwise distinct").doesNotHaveDuplicates();

        management().executeJob(job);
        assertThat(KeyRecorder.take())
                .as("(ii) the retry derives the same keys")
                .containsExactlyElementsOf(first);
    }

    @Test
    void aFourthReceiverStartedBetweenTheRunsLeavesTheKeysOfTheOtherThreeUnchanged() {
        String job = Row.SIGNAL_THROW_CONTINUES_THREE_INSTANCES.start.apply(this);
        List<String> first = failingRun(job);

        runtime().startProcessInstanceByKey("kc-receiver");
        management().executeJob(job);

        List<String> second = KeyRecorder.take();
        assertThat(second).as("(iii) four receivers now").hasSize(4).doesNotHaveDuplicates();
        assertThat(second).as("(iii) the original three keep their keys").containsAll(first);
    }

    @Test
    void aStepThatIsNeitherRepeatedNorCalledKeepsTheKeyEarlierVersionsDerived() {
        String job = startAndTakeJob("kc-loop");

        // job:<job>:<activity>:<visit from 0> is the key before the canonical derivation: a job that failed under an
        // earlier version keeps its keys when it is retried after the upgrade
        assertThat(failingRun(job))
                .containsExactly(
                        "job:" + job + ":kc-loop.send:0",
                        "job:" + job + ":kc-loop.send:1",
                        "job:" + job + ":kc-loop.send:2");
    }

    @Test
    void aKeyNamesTheRootInstanceOrTheStartedDefinitionAndThePathDownToTheStep() {
        String instance = runtime().startProcessInstanceByKey("kc-mi-call").getId();
        String job = management()
                .createJobQuery()
                .processInstanceId(instance)
                .singleResult()
                .getId();
        String prefix = "job:" + job + ":" + instance + ":kc-mi-call#";
        assertThat(failingRun(job))
                .containsExactly(
                        prefix + "0/kc-mi-call.call/kc-child/kc-child.send:1",
                        prefix + "1/kc-mi-call.call/kc-child/kc-child.send:1",
                        prefix + "2/kc-mi-call.call/kc-child/kc-child.send:1");

        FailOnceDelegate.CALLS.set(0);
        String timer = Row.TIMER_START_SENDS_TWICE.start.apply(this);
        // the instance is created by the job, so its new id is not part of the key: the definition key is
        String started = "job:" + timer + ":+kc-timer-start:kc-timer-start/kc-timer-start.send:";
        assertThat(failingRun(timer)).containsExactly(started + 1, started + 2);
    }

    @Test
    void aMultiInstanceCallActivitySendsToEveryRecipientAndTheRetrySendsNothingAgain() {
        String other = "491709876543";
        String job = startAndTakeJob("kc-mi-call-send", Map.of("recipients", List.of(Fixtures.PHONE, other)));

        assertThatThrownBy(() -> management().executeJob(job))
                .hasStackTraceContaining("simulated failure after the send");
        wiremock.verify(2, postRequestedFor(urlEqualTo(SEND_PATH)));
        wiremock.verify(
                1,
                postRequestedFor(urlEqualTo(SEND_PATH))
                        .withRequestBody(equalToJson("{\"to\":\"" + other + "\"}", true, true)));

        management().executeJob(job);

        wiremock.verify(2, postRequestedFor(urlEqualTo(SEND_PATH)));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("kc-mi-call-send")
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    private List<String> failingRun(String job) {
        assertThatThrownBy(() -> management().executeJob(job))
                .hasStackTraceContaining("simulated failure after the send");
        return KeyRecorder.take();
    }

    String startAndTakeJob(String process) {
        return startAndTakeJob(process, Map.of());
    }

    String startAndTakeJob(String process, Map<String, Object> variables) {
        String instance =
                runtime().startProcessInstanceByKey(process, variables).getId();
        return management()
                .createJobQuery()
                .processInstanceId(instance)
                .singleResult()
                .getId();
    }

    RuntimeService runtime() {
        return engine().getRuntimeService();
    }

    ManagementService management() {
        return engine().getManagementService();
    }

    private ProcessEngine engine() {
        return engine;
    }
}
