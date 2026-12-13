/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/** The connector and the delegate run from BPMN in an embedded engine against WireMock. */
class EngineTest extends AbstractEngineTest {

    private static final String DELEGATE_CLASS =
            "io.github.kthoms.operaton.connector.pagerduty.delegate.PagerDutyDelegate";

    @BeforeEach
    void deployProcesses() {
        deploy("pagerduty-test", "pagerduty-operations");
    }

    private static void stubSuccess() {
        WIREMOCK.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"message\":\"Event processed\",\"dedup_key\":\"k-1\"}")));
    }

    private static Map<String, Object> triggerVariables() {
        return Map.of("summary", "Deployment failed", "deploymentId", "deploy-1");
    }

    /** The first PagerDutyApiException of the cause chain; fails the test when the chain holds none. */
    private static PagerDutyApiException apiException(Throwable thrown) {
        Throwable current = thrown;
        for (int depth = 0; current != null && depth < 20; depth++, current = current.getCause()) {
            if (current instanceof PagerDutyApiException api) {
                return api;
            }
        }
        throw new AssertionError("no PagerDutyApiException in the cause chain of " + thrown, thrown);
    }

    /** A synchronous start that failed rolled back: neither a running nor a historic instance remains. */
    private static void assertStartRolledBack(String processKey) {
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey(processKey)
                        .count())
                .as("running instances of %s", processKey)
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey(processKey)
                        .count())
                .as("historic instances of %s", processKey)
                .isZero();
    }

    private static String xml(String text) {
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    /** Deploys a process whose single delegate task has exactly the given input parameters (values are expressions or literals). */
    private static void deployDelegateProcess(String key, Map<String, String> inputs) {
        StringBuilder parameters = new StringBuilder();
        inputs.forEach((name, value) -> parameters
                .append("<operaton:inputParameter name=\"")
                .append(xml(name))
                .append("\">")
                .append(xml(value))
                .append("</operaton:inputParameter>"));
        String bpmn = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<bpmn:definitions xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
                + " xmlns:operaton=\"http://operaton.org/schema/1.0/bpmn\" id=\"Definitions_" + key + "\""
                + " targetNamespace=\"http://operaton.org/extensions/pagerduty/test\">"
                + "<bpmn:process id=\"" + key + "\" isExecutable=\"true\" operaton:historyTimeToLive=\"P1D\">"
                + "<bpmn:startEvent id=\"s\"/>"
                + "<bpmn:serviceTask id=\"t\" operaton:class=\"" + DELEGATE_CLASS + "\">"
                + "<bpmn:extensionElements><operaton:inputOutput>" + parameters
                + "</operaton:inputOutput></bpmn:extensionElements></bpmn:serviceTask>"
                + "<bpmn:endEvent id=\"e\"/>"
                + "<bpmn:sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"t\"/>"
                + "<bpmn:sequenceFlow id=\"f2\" sourceRef=\"t\" targetRef=\"e\"/>"
                + "</bpmn:process></bpmn:definitions>";
        Deployment deployed = engine.getRepositoryService()
                .createDeployment()
                .name("pagerduty-generated-" + key)
                .addString(key + ".bpmn", bpmn)
                .deploy();
        engine.manageDeployment(deployed);
    }

    private static void assertNoRequestReachedPagerDuty() {
        assertThat(WIREMOCK.getAllServeEvents())
                .as("requests that reached PagerDuty")
                .isEmpty();
    }

    // ---- connector: every operation, bodies and result variables ----

    @Test
    void connectorTriggersWithTheProcessInstanceIdAsDedupKey() {
        stubSuccess();

        ProcessInstance instance = start("pagerduty-trigger", triggerVariables());

        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/enqueue"))
                .withRequestBody(matchingJsonPath("$.routing_key", equalTo(ROUTING_KEY)))
                .withRequestBody(matchingJsonPath("$.event_action", equalTo("trigger")))
                .withRequestBody(matchingJsonPath("$.dedup_key", equalTo(instance.getId())))
                .withRequestBody(matchingJsonPath("$.payload.summary", equalTo("Deployment failed")))
                .withRequestBody(matchingJsonPath("$.payload.source", equalTo("deployment")))
                .withRequestBody(matchingJsonPath("$.payload.severity", equalTo("critical")))
                .withRequestBody(matchingJsonPath("$.payload.custom_details.deploymentId", equalTo("deploy-1"))));
        assertThat(variable(instance, "pdStatus")).isEqualTo("success");
        assertThat(variable(instance, "pdDedupKey")).isEqualTo("k-1");
    }

    @Test
    void connectorAcknowledgesWithTheGivenDedupKey() {
        WIREMOCK.stubFor(
                post(urlEqualTo("/v2/enqueue"))
                        .willReturn(
                                aResponse()
                                        .withStatus(202)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"status\":\"success\",\"message\":\"Event processed\",\"dedup_key\":\"incident-3\"}")));

        ProcessInstance instance = start("pagerduty-connector-acknowledge", Map.of("dedupKey", "incident-3"));

        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo("/v2/enqueue"))
                        .withRequestBody(matchingJsonPath("$.routing_key", equalTo(ROUTING_KEY)))
                        .withRequestBody(matchingJsonPath("$.event_action", equalTo("acknowledge")))
                        .withRequestBody(matchingJsonPath("$.dedup_key", equalTo("incident-3"))));
        assertThat(variable(instance, "pdStatus")).isEqualTo("success");
        assertThat(variable(instance, "pdMessage")).isEqualTo("Event processed");
        assertThat(variable(instance, "pdDedupKey")).isEqualTo("incident-3");
    }

    @Test
    void connectorChangeGoesToTheChangeEndpointWithoutAnEventAction() {
        WIREMOCK.stubFor(post(urlEqualTo("/v2/change/enqueue"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"message\":\"Change event processed\"}")));

        ProcessInstance instance = start("pagerduty-connector-change", triggerVariables());

        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo("/v2/change/enqueue"))
                        .withRequestBody(matchingJsonPath("$.routing_key", equalTo(ROUTING_KEY)))
                        .withRequestBody(matchingJsonPath("$.payload.summary", equalTo("Deployment failed")))
                        .withRequestBody(matchingJsonPath("$.payload.source", equalTo("deployment")))
                        .withRequestBody(
                                matchingJsonPath("$.payload.custom_details.deploymentId", equalTo("deploy-1"))));
        assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
        assertThat(WIREMOCK.getAllServeEvents().get(0).getRequest().getBodyAsString())
                .doesNotContain("event_action")
                .doesNotContain("dedup_key");
        assertThat(variable(instance, "pdStatus")).isEqualTo("success");
        assertThat(variable(instance, "pdMessage")).isEqualTo("Change event processed");
    }

    // ---- delegate: every operation ----

    @Test
    void delegateResolvesAndWritesTheResultVariables() {
        stubSuccess();

        ProcessInstance instance = start("pagerduty-delegate", Map.of("dedupKey", "incident-7", "prefix", "pd"));

        WIREMOCK.verify(postRequestedFor(urlEqualTo("/v2/enqueue"))
                .withRequestBody(matchingJsonPath("$.routing_key", equalTo(ROUTING_KEY)))
                .withRequestBody(matchingJsonPath("$.event_action", equalTo("resolve")))
                .withRequestBody(matchingJsonPath("$.dedup_key", equalTo("incident-7"))));
        assertThat(variable(instance, "pdStatus")).isEqualTo("success");
        assertThat(variable(instance, "pdMessage")).isEqualTo("Event processed");
    }

    @Test
    void delegateTriggerDefaultsTheDedupKeyToTheProcessInstanceId() {
        stubSuccess();

        ProcessInstance instance = start("pagerduty-delegate-trigger", Map.of("summary", "Disk almost full"));

        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo("/v2/enqueue"))
                        .withRequestBody(matchingJsonPath("$.routing_key", equalTo(ROUTING_KEY)))
                        .withRequestBody(matchingJsonPath("$.event_action", equalTo("trigger")))
                        .withRequestBody(matchingJsonPath("$.dedup_key", equalTo(instance.getId())))
                        .withRequestBody(matchingJsonPath("$.payload.summary", equalTo("Disk almost full")))
                        .withRequestBody(matchingJsonPath("$.payload.source", equalTo("deployment")))
                        .withRequestBody(matchingJsonPath("$.payload.severity", equalTo("warning")))
                        .withRequestBody(matchingJsonPath("$.payload.component", equalTo("api"))));
        // no resultPrefix: the default prefix
        assertThat(variable(instance, "pagerDutyStatus")).isEqualTo("success");
        assertThat(variable(instance, "pagerDutyMessage")).isEqualTo("Event processed");
        assertThat(variable(instance, "pagerDutyDedupKey")).isEqualTo("k-1");
    }

    @Test
    void delegateAcknowledgesWithTheGivenDedupKey() {
        stubSuccess();

        ProcessInstance instance = start("pagerduty-delegate-acknowledge", Map.of("dedupKey", "incident-5"));

        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo("/v2/enqueue"))
                        .withRequestBody(matchingJsonPath("$.routing_key", equalTo(ROUTING_KEY)))
                        .withRequestBody(matchingJsonPath("$.event_action", equalTo("acknowledge")))
                        .withRequestBody(matchingJsonPath("$.dedup_key", equalTo("incident-5"))));
        assertThat(variable(instance, "pdStatus")).isEqualTo("success");
    }

    @Test
    void delegateChangeGoesToTheChangeEndpoint() {
        WIREMOCK.stubFor(post(urlEqualTo("/v2/change/enqueue"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"message\":\"Change event processed\"}")));

        ProcessInstance instance = start("pagerduty-delegate-change", triggerVariables());

        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo("/v2/change/enqueue"))
                        .withRequestBody(matchingJsonPath("$.routing_key", equalTo(ROUTING_KEY)))
                        .withRequestBody(matchingJsonPath("$.payload.summary", equalTo("Deployment failed")))
                        .withRequestBody(matchingJsonPath("$.payload.source", equalTo("deployment")))
                        .withRequestBody(
                                matchingJsonPath("$.payload.custom_details.deploymentId", equalTo("deploy-1"))));
        assertThat(WIREMOCK.getAllServeEvents().get(0).getRequest().getBodyAsString())
                .doesNotContain("event_action");
        assertThat(variable(instance, "pdStatus")).isEqualTo("success");
        assertThat(variable(instance, "pdMessage")).isEqualTo("Change event processed");
    }

    // ---- failures: the synchronous start fails and rolls back ----

    @Test
    void aSynchronousStartThatPagerDutyRejectsFailsAndRollsBackTheStart() {
        WIREMOCK.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"invalid event\",\"message\":\"Event object is invalid\","
                                + "\"errors\":[\"Length of 'payload.summary' is incorrect (should be 1 <= 1024)\"]}")));

        Throwable thrown = catchThrowable(() -> start("pagerduty-trigger", triggerVariables()));

        assertThat(thrown)
                .hasMessageContaining("HTTP 400")
                .hasMessageContaining("Event object is invalid")
                .hasMessageContaining("Length of 'payload.summary' is incorrect");
        PagerDutyApiException api = apiException(thrown);
        assertThat(api.getStatus()).isEqualTo(400);
        assertThat(api.getErrorKind()).isEqualTo(PagerDutyErrorKind.NON_RETRYABLE);
        assertThat(api.getMessage()).contains("not retryable");
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/enqueue")));
        assertStartRolledBack("pagerduty-trigger");
    }

    @Test
    void aRateLimitedCallIsRetriedAndThenSucceeds() {
        WIREMOCK.stubFor(post(urlEqualTo("/v2/enqueue"))
                .inScenario("retry")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "0"))
                .willSetStateTo("second"));
        WIREMOCK.stubFor(post(urlEqualTo("/v2/enqueue"))
                .inScenario("retry")
                .whenScenarioStateIs("second")
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"message\":\"Event processed\",\"dedup_key\":\"k-2\"}")));

        ProcessInstance instance = start("pagerduty-trigger", triggerVariables());

        WIREMOCK.verify(2, postRequestedFor(urlEqualTo("/v2/enqueue")));
        assertThat(variable(instance, "pdDedupKey")).isEqualTo("k-2");
    }

    @Test
    void aRateLimitAfterTheRetriesFailsWithOperationStatusAndRetryableAndRollsBack() {
        WIREMOCK.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "0")
                        .withBody("{\"status\":\"throttle\",\"message\":\"Too many events\"}")));

        Throwable thrown = catchThrowable(() -> start("pagerduty-trigger", triggerVariables()));

        assertThat(thrown)
                .hasStackTraceContaining("PagerDuty trigger failed with HTTP 429")
                .hasStackTraceContaining("(retryable)");
        PagerDutyApiException api = apiException(thrown);
        assertThat(api.getStatus()).isEqualTo(429);
        assertThat(api.getErrorKind()).isEqualTo(PagerDutyErrorKind.RETRYABLE);
        // max-retries is 1 in the test configuration: the call and one retry
        WIREMOCK.verify(2, postRequestedFor(urlEqualTo("/v2/enqueue")));
        assertStartRolledBack("pagerduty-trigger");
    }

    @Test
    void aServerErrorAfterTheRetriesFailsWithOperationStatusAndRetryableAndRollsBack() {
        WIREMOCK.stubFor(post(urlEqualTo("/v2/enqueue")).willReturn(aResponse().withStatus(503)));

        Throwable thrown =
                catchThrowable(() -> start("pagerduty-delegate", Map.of("dedupKey", "incident-7", "prefix", "pd")));

        assertThat(thrown)
                .hasStackTraceContaining("PagerDuty resolve failed with HTTP 503")
                .hasStackTraceContaining("(retryable)");
        PagerDutyApiException api = apiException(thrown);
        assertThat(api.getStatus()).isEqualTo(503);
        assertThat(api.getErrorKind()).isEqualTo(PagerDutyErrorKind.RETRYABLE);
        WIREMOCK.verify(2, postRequestedFor(urlEqualTo("/v2/enqueue")));
        assertStartRolledBack("pagerduty-delegate");
    }

    @Test
    void aRetryAfterBeyondMaxRetryWaitFailsAtOnceWithoutRetryingAndRollsBack() {
        WIREMOCK.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "3600")));

        Throwable thrown = catchThrowable(() -> start("pagerduty-trigger", triggerVariables()));

        assertThat(thrown)
                .hasStackTraceContaining("HTTP 429")
                .hasStackTraceContaining("(retryable")
                .hasStackTraceContaining("PT1H")
                .hasStackTraceContaining("max-retry-wait PT1M");
        PagerDutyApiException api = apiException(thrown);
        assertThat(api.getStatus()).isEqualTo(429);
        assertThat(api.getErrorKind()).isEqualTo(PagerDutyErrorKind.RETRYABLE);
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/enqueue")));
        assertStartRolledBack("pagerduty-trigger");
    }

    @Test
    void aRejectedEventInAnAsyncJobCreatesAFailedJobAndAnIncidentNamingTheOperationAndStatus() {
        WIREMOCK.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"invalid event\",\"message\":\"Event object is invalid\"}")));

        ProcessInstance instance = start("pagerduty-trigger-async", triggerVariables());
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(job).as("the asyncBefore job").isNotNull();
        // use the retries up: the one that remains is the last
        engine.getManagementService().setJobRetries(job.getId(), 1);

        Throwable thrown = catchThrowable(() -> engine.getManagementService().executeJob(job.getId()));

        assertThat(thrown).hasStackTraceContaining("HTTP 400");
        assertThat(apiException(thrown).getStatus()).isEqualTo(400);
        Job failed = engine.getManagementService()
                .createJobQuery()
                .jobId(job.getId())
                .singleResult();
        assertThat(failed.getRetries()).isZero();
        assertThat(failed.getExceptionMessage()).contains("HTTP 400");
        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident).as("the incident of the failed job").isNotNull();
        assertThat(incident.getIncidentMessage()).contains("trigger").contains("HTTP 400");
        // the process instance stays at the task, waiting for the incident to be resolved
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
    }

    // ---- delegate parameters ----

    @Test
    void theDelegateIgnoresALocalVariableThatIsNotADocumentedParameter() {
        stubSuccess();

        ProcessInstance instance = start("pagerduty-delegate-extra-local", Map.of());

        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/enqueue")));
        assertThat(variable(instance, "pagerDutyStatus")).isEqualTo("success");
    }

    @ParameterizedTest
    @ValueSource(strings = {"routingKey", "token", "url", "baseUrl", "authorization"})
    void aCredentialOrEndpointLocalVariableFailsTheTaskAndNothingIsSent(String name) {
        stubSuccess();
        String key = "pagerduty-credential-" + name;
        Map<String, String> inputs = new LinkedHashMap<>();
        inputs.put("operation", "resolve");
        inputs.put("dedupKey", "incident-7");
        inputs.put(name, "http://example.invalid/override");
        deployDelegateProcess(key, inputs);

        Throwable thrown = catchThrowable(() -> start(key, Map.of()));

        assertThat(thrown)
                .hasStackTraceContaining(name)
                .hasStackTraceContaining("is not accepted")
                .hasStackTraceContaining("the routing key and the endpoint are configuration");
        assertNoRequestReachedPagerDuty();
        assertStartRolledBack(key);
    }

    @Test
    void aBlankResultPrefixUsesTheDefaultVariableNames() {
        stubSuccess();
        deployDelegateProcess(
                "pagerduty-prefix-blank",
                Map.of("operation", "resolve", "dedupKey", "incident-7", "resultPrefix", "${prefix}"));

        ProcessInstance instance = start("pagerduty-prefix-blank", Map.of("prefix", ""));

        assertThat(variable(instance, "pagerDutyStatus")).isEqualTo("success");
        assertThat(variable(instance, "pagerDutyMessage")).isEqualTo("Event processed");
        assertThat(variable(instance, "pagerDutyDedupKey")).isEqualTo("k-1");
    }

    @Test
    void aResultPrefixWithWhitespaceIsTrimmed() {
        stubSuccess();
        deployDelegateProcess(
                "pagerduty-prefix-padded",
                Map.of("operation", "resolve", "dedupKey", "incident-7", "resultPrefix", "${prefix}"));

        ProcessInstance instance = start("pagerduty-prefix-padded", Map.of("prefix", "  pd  "));

        assertThat(variable(instance, "pdStatus")).isEqualTo("success");
        assertThat(variable(instance, "pagerDutyStatus")).isNull();
    }

    @Test
    void aMissingOperationFailsTheTaskAndNothingIsSent() {
        stubSuccess();
        deployDelegateProcess("pagerduty-no-operation", Map.of("dedupKey", "incident-7"));

        Throwable thrown = catchThrowable(() -> start("pagerduty-no-operation", Map.of()));

        assertThat(thrown).hasStackTraceContaining("'operation' is required");
        assertNoRequestReachedPagerDuty();
        assertStartRolledBack("pagerduty-no-operation");
    }

    @Test
    void aProcessScopeVariableNamedOperationIsNotRead() {
        stubSuccess();
        // the input mapping gives the task its own scope: "operation" of the process instance is not a local variable
        deployDelegateProcess("pagerduty-scope-operation", Map.of("dedupKey", "incident-7"));

        Throwable thrown = catchThrowable(() -> start("pagerduty-scope-operation", Map.of("operation", "resolve")));

        assertThat(thrown).hasStackTraceContaining("'operation' is required");
        assertNoRequestReachedPagerDuty();
        assertStartRolledBack("pagerduty-scope-operation");
    }

    // ---- string-variable-limit ----

    @Test
    void aResultLongerThanTheStringVariableLimitIsStoredAsAJsonObjectValue() {
        String longKey = "k".repeat(PagerDutyConfig.DEFAULT_STRING_VARIABLE_LIMIT + 500);
        WIREMOCK.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"message\":\"Event processed\",\"dedup_key\":\"" + longKey
                                + "\"}")));

        ProcessInstance instance = start("pagerduty-delegate-long", Map.of());

        ObjectValue value = engine.getRuntimeService().getVariableTyped(instance.getId(), "pdDedupKey");
        assertThat(value.getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(value.getValue()).isEqualTo(longKey);
        // a short result stays a plain string
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "pdStatus"))
                .isEqualTo("success");
    }

    @Test
    void aResultOfExactlyTheStringVariableLimitStaysAString() {
        String key = "k".repeat(PagerDutyConfig.DEFAULT_STRING_VARIABLE_LIMIT);
        WIREMOCK.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"message\":\"Event processed\",\"dedup_key\":\"" + key
                                + "\"}")));

        ProcessInstance instance = start("pagerduty-delegate-long", Map.of());

        // PagerDuty would reject a dedup key over 255 characters; WireMock echoes it, which is enough for the storage
        // boundary
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "pdDedupKey"))
                .isEqualTo(key);
        Object typed = engine.getRuntimeService().getVariableTyped(instance.getId(), "pdDedupKey");
        assertThat(typed).isNotInstanceOf(ObjectValue.class);
    }
}
