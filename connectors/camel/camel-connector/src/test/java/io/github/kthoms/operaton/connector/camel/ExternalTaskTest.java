/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.camel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.camel.externaltask.NoSuchExternalTaskException;
import io.github.kthoms.operaton.connector.camel.externaltask.SetExternalTaskRetries;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.camel.CamelExecutionException;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.externaltask.ExternalTask;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * The consumer {@code operaton-bpm:poll-externalTasks} and the producer {@code operaton-bpm:async-externalTask} on a
 * real embedded engine: how the route's result answers the task, and the retry and failure semantics.
 */
class ExternalTaskTest {

    static final CamelEngine CE = new CamelEngine();

    @RegisterExtension
    static ProcessEngineExtension engine = CE.extension;

    private static final String POLL = "operaton-bpm:poll-externalTasks?delay=30&initialDelay=0";

    /** What the route saw of an exchange. */
    record Seen(
            String taskId,
            Object retriesLeft,
            Object attemptsStarted,
            Object processInstanceId,
            Object definitionKey,
            Object businessKey,
            Object priority,
            Map<String, Object> body) {}

    static final List<Seen> seen = new CopyOnWriteArrayList<>();

    @SetExternalTaskRetries(retries = 0)
    static class FatalException extends RuntimeException {
        FatalException(String message) {
            super(message);
        }
    }

    @SetExternalTaskRetries(retries = -1, relative = true)
    static class OneLessException extends RuntimeException {
        OneLessException(String message) {
            super(message);
        }
    }

    @SetExternalTaskRetries(retries = 0, relative = true)
    static class KeepRetriesException extends RuntimeException {
        KeepRetriesException(String message) {
            super(message);
        }
    }

    private static Seen see(Exchange exchange) {
        Map<String, Object> body = new HashMap<>(exchange.getMessage().getBody(Map.class));
        Seen entry = new Seen(
                exchange.getMessage().getHeader("CamelOperatonBpmExternalTaskId", String.class),
                exchange.getMessage().getHeader("CamelOperatonBpmExternalRetriesLeft"),
                exchange.getMessage().getHeader("CamelOperatonBpmExternalAttemptsStarted"),
                exchange.getProperty("CamelOperatonBpmProcessInstanceId"),
                exchange.getProperty("CamelOperatonBpmProcessDefinitionKey"),
                exchange.getProperty("CamelOperatonBpmBusinessKey"),
                exchange.getProperty("CamelOperatonBpmProcessInstancePrio"),
                body);
        seen.add(entry);
        return entry;
    }

    ProducerTemplate template;

    @BeforeEach
    void start() throws Exception {
        CE.start(new RouteBuilder() {
            @Override
            public void configure() {
                from(POLL + "&topic=double&workerId=test-worker").process(exchange -> {
                    Seen entry = see(exchange);
                    exchange.getMessage()
                            .setBody(Map.of("result", ((Integer) entry.body().get("x")) * 2));
                });
                from(POLL + "&topic=string-code").process(exchange -> {
                    see(exchange);
                    exchange.getMessage().setBody("OUT_OF_STOCK");
                });
                from(POLL + "&topic=error-header").process(exchange -> {
                    see(exchange);
                    exchange.getMessage().setHeader("CamelOperatonBpmErrorCode", "OUT_OF_STOCK");
                    exchange.getMessage().setHeader("CamelOperatonBpmErrorMessage", "no stock left");
                    exchange.getMessage().setBody(Map.of("ignored", true));
                });
                from(POLL + "&topic=old-error-header").process(exchange -> {
                    see(exchange);
                    // the header name a peer could have sent before the names got the Camel prefix: no effect
                    exchange.getMessage().setHeader("OperatonBpmErrorCode", "OUT_OF_STOCK");
                });
                from(POLL + "&topic=one-less&retries=0").process(exchange -> {
                    see(exchange);
                    throw new OneLessException("one less than nothing");
                });
                from(POLL + "&topic=slow&maxTasksPerPoll=2&lockDuration=300ms").process(exchange -> {
                    see(exchange);
                    Thread.sleep(700);
                });
                from(POLL + "&topic=bpmn-error").process(exchange -> {
                    see(exchange);
                    throw new BpmnError("OUT_OF_STOCK", "no stock left");
                });
                from(POLL + "&topic=ignore").process(exchange -> {
                    see(exchange);
                    exchange.getMessage().setBody("OperatonBpmExternalTaskIgnore");
                });
                from(POLL + "&topic=retry&retries=2&retryTimeout=40ms").process(exchange -> {
                    see(exchange);
                    throw new IllegalStateException("boom");
                });
                from(POLL + "&topic=no-retry").process(exchange -> {
                    see(exchange);
                    throw new IllegalStateException("boom");
                });
                from(POLL + "&topic=fatal&retries=5").process(exchange -> {
                    see(exchange);
                    throw new FatalException("not worth a retry");
                });
                from(POLL + "&topic=keep&retries=5&retryTimeout=10s").process(exchange -> {
                    see(exchange);
                    throw new KeepRetriesException("not my fault");
                });
                from(POLL + "&topic=only-a&variablesToFetch=a").process(exchange -> {
                    see(exchange);
                    exchange.getMessage().setBody(null);
                });
                from(POLL + "&topic=object-off").process(exchange -> {
                    see(exchange);
                });
                from(POLL + "&topic=object-on&deserializeVariables=true").process(exchange -> {
                    Seen entry = see(exchange);
                    exchange.getMessage()
                            .setBody(Map.of(
                                    "kind", entry.body().get("list").getClass().getName()));
                });
                from(POLL + "&topic=bad-key").process(exchange -> {
                    see(exchange);
                    exchange.getMessage().setBody(Map.of(1, "one"));
                });
                from(POLL + "&topic=async&async=true&workerId=async-worker").process(see -> ExternalTaskTest.see(see));
                from(POLL + "&topic=async-fails&async=true&workerId=async-worker&retries=0")
                        .process(exchange -> {
                            see(exchange);
                            throw new IllegalStateException("async boom");
                        });
                from("direct:answer").to("operaton-bpm:async-externalTask?topic=async&workerId=async-worker");
                from("direct:answer-other-worker")
                        .to("operaton-bpm:async-externalTask?topic=async&workerId=somebody-else");
                from("direct:answer-other-topic").to("operaton-bpm:async-externalTask?topic=other");
                from("direct:answer-failing")
                        .to(
                                "operaton-bpm:async-externalTask?topic=async&workerId=async-worker&retries=0&onCompletion=true")
                        .process(exchange -> {
                            throw new IllegalStateException("answer says no");
                        });
                from("direct:answer-on-completion")
                        .to("operaton-bpm:async-externalTask?topic=async&workerId=async-worker&onCompletion=true")
                        .setBody(constant(Map.of("late", true)));
            }
        });
        template = CE.camel.createProducerTemplate();
        seen.clear();
    }

    @AfterEach
    void cleanUp() throws Exception {
        template.close();
        CE.cleanUp();
    }

    @AfterAll
    static void stop() throws Exception {
        CE.stop();
    }

    private static String task(String topic) {
        return """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                <serviceTask id="work" operaton:type="external" operaton:topic="%s"/>
                <sequenceFlow id="f2" sourceRef="work" targetRef="ok"/>
                <endEvent id="ok"/>
                """.formatted(topic);
    }

    private static String taskWithErrorBoundary(String topic) {
        return task(topic) + """
                <boundaryEvent id="onError" attachedToRef="work">
                  <errorEventDefinition id="e1" errorRef="err"/>
                </boundaryEvent>
                <sequenceFlow id="f3" sourceRef="onError" targetRef="handled"/>
                <endEvent id="handled"/>
                """;
    }

    private ProcessInstance startProcess(String id, Map<String, Object> variables) {
        return CE.engine().getRuntimeService().startProcessInstanceByKey(id, "bk-" + id, variables);
    }

    private boolean ended(ProcessInstance instance) {
        return CE.engine()
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count()
                == 0;
    }

    private String endEventOf(ProcessInstance instance) {
        return CE.engine()
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityType("noneEndEvent")
                .singleResult()
                .getActivityId();
    }

    private Incident awaitIncident(ProcessInstance instance) {
        await().atMost(Duration.ofSeconds(10))
                .until(() -> CE.engine()
                                .getRuntimeService()
                                .createIncidentQuery()
                                .processInstanceId(instance.getId())
                                .count()
                        == 1);
        return CE.engine()
                .getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    private ExternalTask externalTaskOf(ProcessInstance instance) {
        return CE.engine()
                .getExternalTaskService()
                .createExternalTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    @Test
    void theRouteGetsTheTaskAsAnExchangeAndTheMapReplyCompletesItWithVariables() {
        CE.deploy("double", task("double"));

        ProcessInstance instance = startProcess("double", Map.of("x", 21));

        await().atMost(Duration.ofSeconds(10)).until(() -> ended(instance));
        assertThat(seen).hasSize(1);
        Seen entry = seen.get(0);
        assertThat(entry.body()).isEqualTo(Map.of("x", 21));
        assertThat(entry.processInstanceId()).isEqualTo(instance.getId());
        assertThat(entry.definitionKey()).isEqualTo("double");
        assertThat(entry.businessKey()).isEqualTo("bk-double");
        assertThat(entry.priority()).isEqualTo(0L);
        assertThat(entry.taskId()).isNotBlank();
        // no retries configured: the first failure would create the incident
        assertThat(entry.retriesLeft()).isEqualTo(0);
        assertThat(entry.attemptsStarted()).isEqualTo(0);
        assertThat(CE.engine()
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("result")
                        .singleResult()
                        .getValue())
                .isEqualTo(42);
        assertThat(endEventOf(instance)).isEqualTo("ok");
    }

    @Test
    void theTaskIsLockedByTheConfiguredWorker() {
        CE.deploy("ignore-worker", task("async"));
        ProcessInstance instance = startProcess("ignore-worker", Map.of("x", 1));

        await().atMost(Duration.ofSeconds(10))
                .until(() -> externalTaskOf(instance).getWorkerId() != null);

        assertThat(externalTaskOf(instance).getWorkerId()).isEqualTo("async-worker");
    }

    @Test
    void aStringReplyCompletesTheTaskAndNeverRaisesABpmnError() {
        CE.deploy(
                "string-code", "<error id=\"err\" errorCode=\"OUT_OF_STOCK\"/>", taskWithErrorBoundary("string-code"));

        ProcessInstance instance = startProcess("string-code", Map.of("x", 1));

        await().atMost(Duration.ofSeconds(10)).until(() -> ended(instance));
        // the text is not an error code, even when it equals the code of a boundary event
        assertThat(endEventOf(instance)).isEqualTo("ok");
        assertThat(CE.engine().getRuntimeService().createIncidentQuery().count())
                .isZero();
        assertThat(CE.engine()
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    void theErrorCodeHeaderOfTheReplyRaisesABpmnErrorEvenWithAMapBody() {
        CE.deploy(
                "error-header",
                "<error id=\"err\" errorCode=\"OUT_OF_STOCK\"/>",
                taskWithErrorBoundary("error-header"));

        ProcessInstance instance = startProcess("error-header", Map.of("x", 1));

        await().atMost(Duration.ofSeconds(10)).until(() -> ended(instance));
        assertThat(endEventOf(instance)).isEqualTo("handled");
        assertThat(CE.engine()
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("ignored")
                        .count())
                .isZero();
    }

    @Test
    void anErrorCodeHeaderWithoutTheCamelPrefixIsNotReadFromTheReply() {
        CE.deploy(
                "old-error-header",
                "<error id=\"err\" errorCode=\"OUT_OF_STOCK\"/>",
                taskWithErrorBoundary("old-error-header"));

        ProcessInstance instance = startProcess("old-error-header", Map.of("x", 1));

        await().atMost(Duration.ofSeconds(10)).until(() -> ended(instance));
        assertThat(endEventOf(instance)).isEqualTo("ok");
    }

    @Test
    void aRelativeMinusOneAnnotationOnTheFirstFailureCreatesTheIncidentInsteadOfLoopingOnARefusedAnswer() {
        CE.deploy("one-less", task("one-less"));

        ProcessInstance instance = startProcess("one-less", Map.of("x", 1));

        Incident incident = awaitIncident(instance);
        assertThat(incident.getIncidentMessage()).isEqualTo("one less than nothing");
        assertThat(externalTaskOf(instance).getRetries()).isZero();
        // one attempt only: the task did not come back
        assertThat(seen).hasSize(1);
    }

    /** Engine source: HandleExternalTaskFailureCmd ensures retries >= 0, which is why the policy clamps. */
    @Test
    void theEngineRefusesNegativeRetriesOfAFailure() {
        CE.deploy("engine-negative", task("engine-negative"));
        ProcessInstance instance = startProcess("engine-negative", Map.of("x", 1));
        var locked = CE.engine()
                .getExternalTaskService()
                .fetchAndLock(1, "negative-worker")
                .topic("engine-negative", 60_000)
                .execute();
        assertThat(locked).hasSize(1);

        assertThatThrownBy(() -> CE.engine()
                        .getExternalTaskService()
                        .handleFailure(locked.get(0).getId(), "negative-worker", "m", "d", -1, 0))
                .isInstanceOf(org.operaton.bpm.engine.ProcessEngineException.class)
                .hasMessageContaining("retries");

        // nothing was recorded: no error message, no incident, the lock is still held
        ExternalTask task = externalTaskOf(instance);
        assertThat(task.getErrorMessage()).isNull();
        assertThat(task.getRetries()).isNull();
        assertThat(CE.engine().getRuntimeService().createIncidentQuery().count())
                .isZero();
    }

    @Test
    void negativeRetriesOfAnEndpointAreRejectedWhenTheRouteStarts() {
        assertThatThrownBy(() -> CE.camel
                        .getEndpoint("operaton-bpm:poll-externalTasks?topic=t&retries=-1")
                        .createConsumer(e -> {}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Option retries must not be negative: -1");
        assertThatThrownBy(() -> CE.camel
                        .getEndpoint("operaton-bpm:async-externalTask?retries=-1")
                        .createProducer())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Option retries must not be negative: -1");
    }

    @Test
    void aTaskWhoseLockRanOutWhileAnEarlierTaskWasWorkedIsNotRunByThisConsumer() {
        CE.deploy("slow", task("slow"));
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(
                io.github.kthoms.operaton.connector.camel.externaltask.ExternalTaskConsumer.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            // both instances in ONE transaction: a poll sees both external tasks or none, so one fetch locks both
            // (the route polls continuously: two separate starts could land in two polls and nothing would be skipped)
            java.util.List<ProcessInstance> started = ((org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)
                            CE.engine().getProcessEngineConfiguration())
                    .getCommandExecutorTxRequired()
                    .execute(commandContext -> java.util.List.of(
                            startProcess("slow", Map.of("x", 1)), startProcess("slow", Map.of("x", 2))));
            ProcessInstance first = started.get(0);
            ProcessInstance second = started.get(1);

            await().atMost(Duration.ofSeconds(15)).until(() -> ended(first) && ended(second));

            // one of the two was fetched with a lock that ran out during the other's 700 ms route: skipped with a
            // warning, fetched again by a later poll, so every task ran exactly once
            assertThat(appender.list)
                    .filteredOn(event -> event.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .extracting(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                    .anyMatch(message -> message.startsWith("Skipping external task ")
                            && message.contains("its lock expired before the route could start"));
            assertThat(seen).hasSize(2);
            assertThat(seen).extracting(Seen::taskId).doesNotHaveDuplicates();
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void aBpmnErrorOfTheRouteIsRaisedInTheProcess() {
        CE.deploy("bpmn-error", "<error id=\"err\" errorCode=\"OUT_OF_STOCK\"/>", taskWithErrorBoundary("bpmn-error"));

        ProcessInstance instance = startProcess("bpmn-error", Map.of("x", 1));

        await().atMost(Duration.ofSeconds(10)).until(() -> ended(instance));
        assertThat(endEventOf(instance)).isEqualTo("handled");
        assertThat(CE.engine().getRuntimeService().createIncidentQuery().count())
                .isZero();
    }

    @Test
    void anUnhandledBpmnErrorOfTheRouteEndsTheInstanceWithoutAnIncident() {
        CE.deploy("unhandled-error", task("bpmn-error"));

        ProcessInstance instance = startProcess("unhandled-error", Map.of("x", 1));

        await().atMost(Duration.ofSeconds(10)).until(() -> ended(instance));
        assertThat(CE.engine().getRuntimeService().createIncidentQuery().count())
                .isZero();
        assertThat(CE.engine()
                        .getHistoryService()
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("ok")
                        .count())
                .isZero();
    }

    @Test
    void theIgnoreReplyLeavesTheTaskLockedAndUntouched() {
        CE.deploy("ignore", task("ignore"));
        ProcessInstance instance = startProcess("ignore", Map.of("x", 1));

        await().atMost(Duration.ofSeconds(10)).until(() -> seen.size() == 1);

        // locked for the lock duration, so not fetched again, and neither completed nor failed
        await().during(Duration.ofMillis(600)).atMost(Duration.ofSeconds(5)).until(() -> seen.size() == 1);
        ExternalTask task = externalTaskOf(instance);
        assertThat(task).isNotNull();
        assertThat(task.getLockExpirationTime()).isNotNull();
        assertThat(task.getRetries()).isNull();
        assertThat(ended(instance)).isFalse();
    }

    @Test
    void aFailingRouteIsRetriedAsConfiguredAndThenBecomesAnIncident() {
        CE.deploy("retry", task("retry"));

        ProcessInstance instance = startProcess("retry", Map.of("x", 1));

        Incident incident = awaitIncident(instance);
        assertThat(incident.getIncidentType()).isEqualTo("failedExternalTask");
        assertThat(incident.getIncidentMessage()).isEqualTo("boom");
        assertThat(incident.getActivityId()).isEqualTo("work");
        // one attempt plus two retries, the counters as the engine and the route see them
        assertThat(seen).extracting(Seen::retriesLeft).containsExactly(2, 1, 0);
        assertThat(seen).extracting(Seen::attemptsStarted).containsExactly(0, 1, 2);
        ExternalTask task = externalTaskOf(instance);
        assertThat(task.getRetries()).isZero();
        assertThat(task.getErrorMessage()).isEqualTo("boom");
        assertThat(CE.engine().getExternalTaskService().getExternalTaskErrorDetails(task.getId()))
                .contains("java.lang.IllegalStateException: boom");
        // an incident ends the polling of the task
        await().during(Duration.ofMillis(400)).atMost(Duration.ofSeconds(5)).until(() -> seen.size() == 3);
    }

    @Test
    void withoutConfiguredRetriesTheFirstFailureCreatesTheIncident() {
        CE.deploy("no-retry", task("no-retry"));

        ProcessInstance instance = startProcess("no-retry", Map.of("x", 1));

        Incident incident = awaitIncident(instance);
        assertThat(incident.getIncidentMessage()).isEqualTo("boom");
        assertThat(seen).hasSize(1);
    }

    @Test
    void anExceptionAnnotatedWithZeroRetriesCreatesTheIncidentAtOnce() {
        CE.deploy("fatal", task("fatal"));

        ProcessInstance instance = startProcess("fatal", Map.of("x", 1));

        Incident incident = awaitIncident(instance);
        assertThat(incident.getIncidentMessage()).isEqualTo("not worth a retry");
        assertThat(seen).hasSize(1);
        assertThat(externalTaskOf(instance).getRetries()).isZero();
    }

    @Test
    void anExceptionAnnotatedWithRelativeZeroLeavesTheCounterUnchanged() {
        CE.deploy("keep", task("keep"));

        ProcessInstance instance = startProcess("keep", Map.of("x", 1));

        await().atMost(Duration.ofSeconds(10))
                .until(() -> externalTaskOf(instance).getRetries() != null);
        ExternalTask task = externalTaskOf(instance);
        assertThat(task.getRetries()).isEqualTo(5);
        assertThat(task.getErrorMessage()).isEqualTo("not my fault");
        assertThat(CE.engine().getRuntimeService().createIncidentQuery().count())
                .isZero();
    }

    @Test
    void onlyTheRequestedVariablesAreFetched() {
        CE.deploy("only-a", task("only-a"));

        ProcessInstance instance = startProcess("only-a", Map.of("a", 1, "b", 2));

        await().atMost(Duration.ofSeconds(10)).until(() -> ended(instance));
        assertThat(seen.get(0).body()).isEqualTo(Map.of("a", 1));
    }

    @Test
    void aSerializedJavaObjectIsNotDeserializedByDefaultAndFailsTheTask() {
        CE.deploy("object-off", task("object-off"));

        ProcessInstance instance = startProcess(
                "object-off",
                Map.of(
                        "list",
                        Variables.objectValue(new ArrayList<>(List.of("a"))).create()));

        Incident incident = awaitIncident(instance);
        assertThat(incident.getIncidentMessage())
                .contains("Variable 'list'")
                .contains("is a serialized object")
                .contains("deserializeVariables=true");
        // the route never saw the object
        assertThat(seen).isEmpty();
    }

    @Test
    void aSerializedJavaObjectIsReadWhenDeserializationIsSwitchedOn() {
        CE.deploy("object-on", task("object-on"));

        ProcessInstance instance = startProcess(
                "object-on",
                Map.of(
                        "list",
                        Variables.objectValue(new ArrayList<>(List.of("a"))).create()));

        await().atMost(Duration.ofSeconds(10)).until(() -> ended(instance));
        assertThat(CE.engine()
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("kind")
                        .singleResult()
                        .getValue())
                .isEqualTo("java.util.ArrayList");
    }

    @Test
    void aReplyMapWithAKeyThatIsNotAStringFailsTheTask() {
        CE.deploy("bad-key", task("bad-key"));

        ProcessInstance instance = startProcess("bad-key", Map.of("x", 1));

        Incident incident = awaitIncident(instance);
        assertThat(incident.getIncidentMessage())
                .contains("has a key that is not a string")
                .contains("java.lang.Integer");
    }

    @Test
    void asyncModeLeavesTheTaskLockedUntilARouteAnswersIt() {
        CE.deploy("async", task("async"));
        ProcessInstance instance = startProcess("async", Map.of("x", 1));
        await().atMost(Duration.ofSeconds(10)).until(() -> seen.size() == 1);
        assertThat(ended(instance)).isFalse();

        template.sendBodyAndHeader(
                "direct:answer",
                Map.of("shipped", true),
                "CamelOperatonBpmExternalTaskId",
                seen.get(0).taskId());

        assertThat(ended(instance)).isTrue();
        assertThat(CE.engine()
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("shipped")
                        .singleResult()
                        .getValue())
                .isEqualTo(true);
    }

    @Test
    void asyncModeReportsAFailureOfTheRouteToTheEngine() {
        CE.deploy("async-fails", task("async-fails"));

        ProcessInstance instance = startProcess("async-fails", Map.of("x", 1));

        assertThat(awaitIncident(instance).getIncidentMessage()).isEqualTo("async boom");
    }

    @Test
    void theAnswerRouteCanReportAFailureOfTheCallerToTheEngine() {
        CE.deploy("async-answer-fails", task("async"));
        ProcessInstance instance = startProcess("async-answer-fails", Map.of("x", 1));
        await().atMost(Duration.ofSeconds(10)).until(() -> seen.size() == 1);

        Exchange reply = template.send(
                "direct:answer-failing",
                exchange -> exchange.getIn()
                        .setHeader("CamelOperatonBpmExternalTaskId", seen.get(0).taskId()));

        assertThat(reply.getException()).hasMessage("answer says no");
        assertThat(awaitIncident(instance).getIncidentMessage()).isEqualTo("answer says no");
    }

    @Test
    void theAnswerRouteCanAnswerOnCompletionOfTheWholeRoute() {
        CE.deploy("async-on-completion", task("async"));
        ProcessInstance instance = startProcess("async-on-completion", Map.of("x", 1));
        await().atMost(Duration.ofSeconds(10)).until(() -> seen.size() == 1);

        template.sendBodyAndHeader(
                "direct:answer-on-completion",
                "ignored",
                "CamelOperatonBpmExternalTaskId",
                seen.get(0).taskId());

        // the body at the end of the route, not the one at the endpoint, answers the task
        assertThat(ended(instance)).isTrue();
        assertThat(CE.engine()
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("late")
                        .singleResult()
                        .getValue())
                .isEqualTo(true);
    }

    @Test
    void onCompletionBelongsToTheAnswerEndpointOnly() {
        assertThatThrownBy(() -> CE.camel
                        .getEndpoint("operaton-bpm:start?processDefinitionKey=x&onCompletion=true")
                        .createProducer())
                .hasMessageContaining("does not support the option onCompletion");
        assertThatThrownBy(() -> CE.camel
                        .getEndpoint("operaton-bpm:poll-externalTasks?topic=t&onCompletion=true")
                        .createConsumer(e -> {}))
                .hasMessageContaining("does not support the option onCompletion");
    }

    @Test
    void answeringATaskThatIsGoneFailsLoudly() {
        assertThatThrownBy(() -> template.sendBodyAndHeader(
                        "direct:answer", Map.of(), "CamelOperatonBpmExternalTaskId", "no-such-task"))
                .isInstanceOf(CamelExecutionException.class)
                .hasCauseInstanceOf(NoSuchExternalTaskException.class)
                .rootCause()
                .hasMessageContaining("'no-such-task' does not exist any more");
    }

    @Test
    void answeringWithoutATaskIdFailsLoudly() {
        assertThatThrownBy(() -> template.sendBody("direct:answer", Map.of()))
                .isInstanceOf(CamelExecutionException.class)
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .rootCause()
                .hasMessageContaining("no external task to answer");
    }

    @Test
    void anAnswerChecksTheWorkerAndTheTopicOfTheTask() {
        CE.deploy("async-check", task("async"));
        startProcess("async-check", Map.of("x", 1));
        await().atMost(Duration.ofSeconds(10)).until(() -> seen.size() == 1);
        String taskId = seen.get(0).taskId();

        assertThatThrownBy(() -> template.sendBodyAndHeader(
                        "direct:answer-other-worker", Map.of(), "CamelOperatonBpmExternalTaskId", taskId))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .rootCause()
                .hasMessageContaining(
                        "is locked by the worker 'async-worker', not by the configured worker 'somebody-else'");
        assertThatThrownBy(() -> template.sendBodyAndHeader(
                        "direct:answer-other-topic", Map.of(), "CamelOperatonBpmExternalTaskId", taskId))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .rootCause()
                .hasMessageContaining("belongs to the topic 'async', not to the configured topic 'other'");
        // the refused answers changed nothing
        assertThat(CE.engine()
                        .getExternalTaskService()
                        .createExternalTaskQuery()
                        .externalTaskId(taskId)
                        .count())
                .isEqualTo(1);
    }

    @Test
    void theConsumerRejectsOptionsThatAreMissingOrInvalid() {
        assertThatThrownBy(() ->
                        CE.camel.getEndpoint("operaton-bpm:poll-externalTasks").createConsumer(e -> {}))
                .hasMessageContaining("needs the option topic");
        assertThatThrownBy(() -> CE.camel
                        .getEndpoint("operaton-bpm:poll-externalTasks?topic=t&lockDuration=soon")
                        .createConsumer(e -> {}))
                .hasMessageContaining("Option lockDuration is not a duration");
        assertThatThrownBy(() -> CE.camel
                        .getEndpoint("operaton-bpm:poll-externalTasks?topic=t&maxTasksPerPoll=0")
                        .createConsumer(e -> {}))
                .hasMessageContaining("maxTasksPerPoll must be at least 1");
        assertThatThrownBy(() -> CE.camel
                        .getEndpoint("operaton-bpm:async-externalTask?retryTimeouts=1s,x")
                        .createProducer())
                .hasMessageContaining("Option retryTimeouts is not a duration");
    }

    @Test
    void theComponentFailsToStartWithoutAProcessEngine() {
        org.apache.camel.impl.DefaultCamelContext lonely =
                new org.apache.camel.impl.DefaultCamelContext(new org.apache.camel.support.SimpleRegistry());
        assertThatThrownBy(() -> {
                    lonely.start();
                    lonely.getEndpoint("operaton-bpm:start?processDefinitionKey=x");
                })
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("The operaton-bpm component has no process engine: set processEngine on the"
                        + " component or register exactly one ProcessEngine in the Camel registry");
        lonely.stop();
    }
}
