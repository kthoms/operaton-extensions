/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.github.kthoms.operaton.connector.n8n.delegate.N8nDelegate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.CommandContextListener;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.bpm.model.bpmn.builder.AbstractFlowNodeBuilder;
import org.operaton.bpm.model.bpmn.builder.ServiceTaskBuilder;

/**
 * The class-level test of the default idempotency key derived inside a job: each row runs in one job (asynchronous
 * after its start event, or a timer start job), whose last element fails. (i) every key of one run is distinct,
 * (ii) the retry of the job sends the same key sequence, (iii) for the signal row a receiver that starts waiting
 * between the two runs leaves the keys of the original receivers unchanged.
 */
class IdempotencyKeyTableTest extends AbstractEngineTest {

    private static final String WEBHOOK = "/webhook/onboarding-abc";

    /**
     * The last element of every row's job: fails the job when its command closes, after every operation the job
     * queued (the receivers of a signal throw run after the thrower's next element), so the job is retried.
     */
    public static class Fail implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            Context.getCommandContext().registerCommandContextListener(new CommandContextListener() {
                @Override
                public void onCommandContextClose(CommandContext commandContext) {
                    throw new IllegalStateException("the last element of the job fails on purpose");
                }

                @Override
                public void onCommandFailed(CommandContext commandContext, Throwable t) {
                    // the failure is the one thrown above; the engine rolls the job back and reports it
                }
            });
        }
    }

    enum Row {
        PARALLEL_MULTI_INSTANCE_TASK,
        LOOP_BACK_THREE_PASSES,
        PARALLEL_MULTI_INSTANCE_CALL_ACTIVITY,
        CALLED_TWICE_WITH_A_MULTI_INSTANCE_TASK,
        SIGNAL_THROW_CONTINUES_THREE_INSTANCES,
        TIMER_START_SENDS_TWICE
    }

    @BeforeEach
    void stub() {
        WIREMOCK.stubFor(
                post(urlEqualTo(WEBHOOK)).willReturn(aResponse().withStatus(200).withBody("{}")));
    }

    private static <B extends AbstractFlowNodeBuilder<?, ?>> ServiceTaskBuilder send(B builder, String id) {
        return builder.serviceTask(id)
                .operatonClass(N8nDelegate.class.getName())
                .operatonInputParameter("operation", "trigger")
                .operatonInputParameter("webhook", "onboarding");
    }

    private static void deployModels(BpmnModelInstance... models) {
        var deployment = engine.getRepositoryService().createDeployment().name("idempotency-key-table");
        for (int i = 0; i < models.length; i++) {
            deployment.addModelInstance("row-" + i + ".bpmn", models[i]);
        }
        engine.manageDeployment(deployment.deploy());
    }

    /** Deploys the row's models, prepares its instances and returns the key of the process whose job is run. */
    private static String prepare(Row row) {
        String fail = Fail.class.getName();
        switch (row) {
            case PARALLEL_MULTI_INSTANCE_TASK -> {
                deployModels(send(
                                Bpmn.createExecutableProcess("row1")
                                        .operatonHistoryTimeToLive(1)
                                        .startEvent()
                                        .operatonAsyncAfter(),
                                "send")
                        .multiInstance()
                        .parallel()
                        .cardinality("3")
                        .multiInstanceDone()
                        .serviceTask("fail")
                        .operatonClass(fail)
                        .endEvent()
                        .done());
                engine.getRuntimeService().startProcessInstanceByKey("row1");
                return "row1";
            }
            case LOOP_BACK_THREE_PASSES -> {
                deployModels(send(
                                Bpmn.createExecutableProcess("row2")
                                        .operatonHistoryTimeToLive(1)
                                        .startEvent()
                                        .operatonAsyncAfter(),
                                "send")
                        .operatonExecutionListenerExpression("end", "${execution.setVariable('pass', pass + 1)}")
                        .exclusiveGateway("gw")
                        .condition("again", "${pass < 3}")
                        .connectTo("send")
                        .moveToNode("gw")
                        .condition("done", "${pass >= 3}")
                        .serviceTask("fail")
                        .operatonClass(fail)
                        .endEvent()
                        .done());
                engine.getRuntimeService().startProcessInstanceByKey("row2", Map.of("pass", 0));
                return "row2";
            }
            case PARALLEL_MULTI_INSTANCE_CALL_ACTIVITY -> {
                deployModels(
                        send(
                                        Bpmn.createExecutableProcess("row3-child")
                                                .operatonHistoryTimeToLive(1)
                                                .startEvent(),
                                        "send")
                                .endEvent()
                                .done(),
                        Bpmn.createExecutableProcess("row3")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .operatonAsyncAfter()
                                .callActivity("call")
                                .calledElement("row3-child")
                                .multiInstance()
                                .parallel()
                                .cardinality("3")
                                .multiInstanceDone()
                                .serviceTask("fail")
                                .operatonClass(fail)
                                .endEvent()
                                .done());
                engine.getRuntimeService().startProcessInstanceByKey("row3");
                return "row3";
            }
            case CALLED_TWICE_WITH_A_MULTI_INSTANCE_TASK -> {
                deployModels(
                        send(
                                        Bpmn.createExecutableProcess("row4-child")
                                                .operatonHistoryTimeToLive(1)
                                                .startEvent(),
                                        "send")
                                .multiInstance()
                                .parallel()
                                .cardinality("2")
                                .multiInstanceDone()
                                .endEvent()
                                .done(),
                        Bpmn.createExecutableProcess("row4")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .operatonAsyncAfter()
                                .callActivity("callA")
                                .calledElement("row4-child")
                                .callActivity("callB")
                                .calledElement("row4-child")
                                .serviceTask("fail")
                                .operatonClass(fail)
                                .endEvent()
                                .done());
                engine.getRuntimeService().startProcessInstanceByKey("row4");
                return "row4";
            }
            case SIGNAL_THROW_CONTINUES_THREE_INSTANCES -> {
                deployModels(
                        send(
                                        Bpmn.createExecutableProcess("row5-receiver")
                                                .operatonHistoryTimeToLive(1)
                                                .startEvent()
                                                .intermediateCatchEvent("wait")
                                                .signal("row5-go"),
                                        "send")
                                .endEvent()
                                .done(),
                        Bpmn.createExecutableProcess("row5")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .operatonAsyncAfter()
                                .intermediateThrowEvent("throw")
                                .signal("row5-go")
                                .serviceTask("fail")
                                .operatonClass(fail)
                                .endEvent()
                                .done());
                for (int i = 0; i < 3; i++) {
                    engine.getRuntimeService().startProcessInstanceByKey("row5-receiver");
                }
                engine.getRuntimeService().startProcessInstanceByKey("row5");
                return "row5";
            }
            case TIMER_START_SENDS_TWICE -> {
                deployModels(send(
                                send(
                                        Bpmn.createExecutableProcess("row6")
                                                .operatonHistoryTimeToLive(1)
                                                .startEvent("timer")
                                                .timerWithDate("2099-01-01T00:00:00"),
                                        "send1"),
                                "send2")
                        .serviceTask("fail")
                        .operatonClass(fail)
                        .endEvent()
                        .done());
                return "row6";
            }
            default -> throw new IllegalStateException("not implemented: row " + row);
        }
    }

    /** Runs the row's one job, which fails, and returns the keys it sent in order. */
    private static List<String> run(String processKey) {
        Job job = engine.getManagementService()
                .createJobQuery()
                .processDefinitionKey(processKey)
                .singleResult();
        Throwable thrown = catchThrowable(() -> engine.getManagementService().executeJob(job.getId()));
        assertThat(thrown).hasStackTraceContaining("fails on purpose");
        List<String> keys = WIREMOCK.findAll(postRequestedFor(urlEqualTo(WEBHOOK))).stream()
                .map(r -> r.getHeader(N8nClient.IDEMPOTENCY_HEADER))
                .toList();
        WIREMOCK.resetRequests();
        return keys;
    }

    private static int expectedCalls(Row row) {
        return switch (row) {
            case PARALLEL_MULTI_INSTANCE_TASK,
                    LOOP_BACK_THREE_PASSES,
                    PARALLEL_MULTI_INSTANCE_CALL_ACTIVITY,
                    SIGNAL_THROW_CONTINUES_THREE_INSTANCES -> 3;
            case CALLED_TWICE_WITH_A_MULTI_INSTANCE_TASK -> 4;
            case TIMER_START_SENDS_TWICE -> 2;
        };
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void everyKeyOfAJobIsDistinctAndTheRetrySendsTheSameKeys(Row row) {
        String processKey = prepare(row);

        List<String> first = run(processKey);
        if (row == Row.SIGNAL_THROW_CONTINUES_THREE_INSTANCES) {
            engine.getRuntimeService().startProcessInstanceByKey("row5-receiver");
        }
        List<String> second = run(processKey);

        assertThat(first).as("(i) one key per call").hasSize(expectedCalls(row));
        assertThat(new HashSet<>(first))
                .as("(i) the keys of one run are distinct")
                .hasSize(first.size());
        assertThat(first)
                .as("(i) every key is printable ASCII of at most 255 characters")
                .allSatisfy(key -> assertThat(key).hasSizeBetween(1, 255).matches("[ -~]+"));
        if (row == Row.SIGNAL_THROW_CONTINUES_THREE_INSTANCES) {
            assertThat(second).as("(iii) a fourth receiver adds one key").hasSize(4);
            assertThat(new HashSet<>(second)).hasSize(4);
            assertThat(second)
                    .as("(iii) the original receivers keep their keys")
                    .containsAll(first);
        } else {
            assertThat(second)
                    .as("(ii) the retry sends the same keys in the same order")
                    .isEqualTo(first);
        }
    }

    // ---- the key changes form at 255 / 256 characters and for non-ASCII ids, inside a job

    private static final String PADDED_PROCESS = "keyboundary";

    /** Deploys an asynchronous-before process whose task id is {@code activityId}; returns its job's single key. */
    private static String keySentByJobOf(String processKey, String activityId) {
        deployModels(send(
                        Bpmn.createExecutableProcess(processKey)
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .operatonAsyncBefore(),
                        activityId)
                .endEvent()
                .done());
        var instance = engine.getRuntimeService().startProcessInstanceByKey(processKey);
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        engine.getManagementService().executeJob(job.getId());
        var requests = WIREMOCK.findAll(postRequestedFor(urlEqualTo(WEBHOOK)));
        assertThat(requests).hasSize(1);
        WIREMOCK.resetRequests();
        return requests.get(0).getHeader(N8nClient.IDEMPOTENCY_HEADER) + "|" + job.getId() + "|" + instance.getId();
    }

    private static String fullKey(String jobId, String instanceId, String processKey, String activityId) {
        return "n8n:" + jobId + ":" + instanceId + ":" + processKey + "/" + activityId + ":1";
    }

    @org.junit.jupiter.api.Test
    void sendableKeepsAtMost255PrintableAsciiCharactersAndHashesTheRest() {
        String at254 = "a".repeat(254);
        String at255 = "a".repeat(255);
        String at256 = "a".repeat(256);
        assertThat(JobContext.sendable(at254)).isEqualTo(at254);
        assertThat(JobContext.sendable(at255)).isEqualTo(at255);
        assertThat(JobContext.sendable("k")).isEqualTo("k");
        assertThat(JobContext.sendable(at256))
                .isEqualTo("n8n:" + TestSupport.sha256Hex(at256))
                .hasSize(68);
        String control = "key\u0000x";
        assertThat(JobContext.sendable(control)).isEqualTo("n8n:" + TestSupport.sha256Hex(control));
        String cyrillic = "ключ";
        assertThat(JobContext.sendable(cyrillic)).isEqualTo("n8n:" + TestSupport.sha256Hex(cyrillic));
    }

    @org.junit.jupiter.api.Test
    void aJobKeyFromALongActivityIdIsSentAsTheSha256OfTheFullKey() {
        String activityId = "a".repeat(250); // ACT_ID_ holds at most 255 characters
        String[] sent = keySentByJobOf(PADDED_PROCESS, activityId).split("\\|");

        String full = fullKey(sent[1], sent[2], PADDED_PROCESS, activityId);
        assertThat(full).as("the full key is over 255 characters").hasSizeGreaterThan(255);
        assertThat(sent[0]).isEqualTo("n8n:" + TestSupport.sha256Hex(full)).hasSize(68);
    }

    @org.junit.jupiter.api.Test
    void aJobKeyFromANonAsciiActivityIdIsSentAsTheSha256OfTheFullKey() {
        String[] sent = keySentByJobOf("keycyrillic", "задача").split("\\|");

        String full = fullKey(sent[1], sent[2], "keycyrillic", "задача");
        assertThat(sent[0]).isEqualTo("n8n:" + TestSupport.sha256Hex(full)).matches("[ -~]+");
    }
}
