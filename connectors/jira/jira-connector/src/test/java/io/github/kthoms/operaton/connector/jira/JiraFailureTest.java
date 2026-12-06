/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.jira.internal.JiraAction;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/** What reaches the process when Jira says no: explicit exceptions, opt-in BPMN errors, bounded retries, no leaks. */
class JiraFailureTest extends WireMockSupport {

    private static final String ISSUE = "/rest/api/3/issue/OPS-7";
    private static final String ISSUE_QUERY = ISSUE + "?fields=summary,status,issuetype,priority,assignee,reporter,"
            + "project,labels,description,resolution,created,updated";

    private final JiraInstanceRegistry registry = new JiraInstanceRegistry(TestInstances.all(), "cloud");

    private Map<String, Object> getIssue(Object... keysAndValues) {
        Map<String, Object> parameters = new HashMap<>(JiraActionTest.params(keysAndValues));
        parameters.putIfAbsent("issueKey", "OPS-7");
        return JiraAction.GET_ISSUE.execute(registry, parameters, true);
    }

    @Test
    void aRejectedCreateNamesTheRejectedFieldsButNeverQuotesJiraOrTheIssueData() {
        WIREMOCK.stubFor(post("/rest/api/3/issue")
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"errorMessages\":[\"Customer Secret-Corp is not allowed\"],"
                                + "\"errors\":{\"summary\":\"Summary 'Payment for Secret-Corp' is invalid\","
                                + "\"customfield_10010\":\"x\",\"not a field id!\":\"y\"}}")));

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() -> JiraAction.CREATE_ISSUE.execute(
                registry,
                JiraActionTest.params("project", "OPS", "issueType", "Bug", "summary", "Payment for Secret-Corp"),
                true));

        assertThat(thrown)
                .isInstanceOf(JiraApiException.class)
                .hasMessage("Jira instance 'cloud': POST issue failed with HTTP 400"
                        + " (rejected fields: summary, customfield_10010)");
        JiraApiException api = (JiraApiException) thrown;
        assertThat(api.getHttpStatus()).isEqualTo(400);
        assertThat(api.getRejectedFields()).containsExactly("summary", "customfield_10010");
        assertThat(api.errorKind()).isEqualTo("BAD_REQUEST");
        assertThat(api.bpmnErrorCode()).isEqualTo("JIRA_BAD_REQUEST");
        assertThat(thrown.getMessage())
                .doesNotContain("Secret-Corp")
                .doesNotContain(TestInstances.API_TOKEN)
                .doesNotContain(TestInstances.EMAIL);
    }

    @Test
    void aMissingIssueIsAnExceptionByDefaultAndABpmnErrorWhenSelected() {
        WIREMOCK.stubFor(
                get(urlEqualTo(ISSUE_QUERY))
                        .willReturn(
                                aResponse()
                                        .withStatus(404)
                                        .withBody(
                                                "{\"errorMessages\":[\"Issue does not exist or you do not have permission\"],\"errors\":{}}")));

        assertThatThrownBy(() -> getIssue())
                .isInstanceOf(JiraApiException.class)
                .hasMessage("Jira instance 'cloud': GET issue OPS-7 failed with HTTP 404")
                .satisfies(e -> assertThat(((JiraApiException) e).errorKind()).isEqualTo("NOT_FOUND"));

        Throwable error =
                org.assertj.core.api.Assertions.catchThrowable(() -> getIssue("bpmnErrorOn", "not-found, conflict"));

        assertThat(error).isInstanceOf(BpmnError.class);
        assertThat(((BpmnError) error).getErrorCode()).isEqualTo("JIRA_NOT_FOUND");
        assertThat(error.getCause()).isInstanceOf(JiraApiException.class);
    }

    @Test
    void aFailureThatWasNotSelectedStaysAnException() {
        WIREMOCK.stubFor(get(urlEqualTo(ISSUE_QUERY)).willReturn(aResponse().withStatus(403)));

        assertThatThrownBy(() -> getIssue("bpmnErrorOn", List.of("NOT_FOUND")))
                .isInstanceOf(JiraApiException.class)
                .hasMessageContaining("HTTP 403");
    }

    @Test
    void authenticationAndServerErrorsCanNeverBecomeBpmnErrors() {
        WIREMOCK.stubFor(get(urlEqualTo(ISSUE_QUERY))
                .inScenario("flaky")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(401))
                .willSetStateTo("down"));
        WIREMOCK.stubFor(get(urlEqualTo(ISSUE_QUERY))
                .inScenario("flaky")
                .whenScenarioStateIs("down")
                .willReturn(aResponse().withStatus(503).withBody("<html>Service Unavailable</html>")));

        String all = "BAD_REQUEST,FORBIDDEN,NOT_FOUND,CONFLICT";
        assertThatThrownBy(() -> getIssue("bpmnErrorOn", all))
                .isInstanceOf(JiraApiException.class)
                .hasMessageContaining("HTTP 401")
                .satisfies(
                        e -> assertThat(((JiraApiException) e).bpmnErrorCode()).isNull());
        assertThatThrownBy(() -> getIssue("bpmnErrorOn", all))
                .isInstanceOf(JiraApiException.class)
                .hasMessage("Jira instance 'cloud': GET issue OPS-7 failed with HTTP 503")
                .satisfies(e ->
                        assertThat(((JiraApiException) e).getRejectedFields()).isEmpty());
    }

    @Test
    void anUnknownBpmnErrorKindFailsBeforeAnyRequest() {
        assertThatThrownBy(() -> getIssue("bpmnErrorOn", "TEAPOT"))
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("unknown value; allowed: [BAD_REQUEST, CONFLICT, FORBIDDEN, NOT_FOUND]");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aRateLimitedCallIsRetriedAfterTheWaitJiraAskedFor() {
        WIREMOCK.stubFor(get(urlEqualTo(ISSUE_QUERY))
                .inScenario("limit")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "0"))
                .willSetStateTo("ok"));
        WIREMOCK.stubFor(get(urlEqualTo(ISSUE_QUERY))
                .inScenario("limit")
                .whenScenarioStateIs("ok")
                .willReturn(okJson("{\"id\":\"1\",\"key\":\"OPS-7\",\"fields\":{\"summary\":\"S\"}}")));

        assertThat(getIssue()).containsEntry("summary", "S");

        WIREMOCK.verify(2, getRequestedFor(urlEqualTo(ISSUE_QUERY)));
    }

    @Test
    void aCallThatStaysRateLimitedFailsAfterTheRetriesWithTheWaitInTheException() {
        WIREMOCK.stubFor(get(urlEqualTo(ISSUE_QUERY))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "0")));

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() -> JiraAction.GET_ISSUE.execute(
                registry, JiraActionTest.params("issueKey", "OPS-7", "instance", "limited"), true));

        assertThat(thrown)
                .isInstanceOf(JiraRateLimitedException.class)
                .hasMessage("Jira instance 'limited': GET issue OPS-7 is still rate limited (HTTP 429) after 1 retry");
        assertThat(((JiraRateLimitedException) thrown).getRetryAfter()).isEqualTo(Duration.ZERO);
        assertThat(((JiraRateLimitedException) thrown).getHttpStatus()).isEqualTo(429);
        WIREMOCK.verify(2, getRequestedFor(urlEqualTo(ISSUE_QUERY)));
    }

    @Test
    void aWaitLongerThanMaxRetryWaitFailsAtOnceWithoutSleeping() {
        WIREMOCK.stubFor(get(urlEqualTo(ISSUE_QUERY))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "600")));

        assertThatThrownBy(() -> JiraAction.GET_ISSUE.execute(
                        registry, JiraActionTest.params("issueKey", "OPS-7", "instance", "limited"), true))
                .isInstanceOf(JiraRateLimitedException.class)
                .hasMessageContaining("asks to wait PT10M, more than max-retry-wait PT2S");
        WIREMOCK.verify(1, getRequestedFor(urlEqualTo(ISSUE_QUERY)));
    }

    @Test
    void nonStandardRetryAfterValuesNeverMakeTheClientSleepNegativeOrForever() {
        for (String value : new String[] {"-5", "soon", "NaN"}) {
            WIREMOCK.resetAll();
            WIREMOCK.stubFor(get(urlEqualTo(ISSUE_QUERY))
                    .willReturn(aResponse().withStatus(429).withHeader("Retry-After", value)));

            assertThatThrownBy(() -> JiraAction.GET_ISSUE.execute(
                            registry, JiraActionTest.params("issueKey", "OPS-7", "instance", "limited"), true))
                    .as(value)
                    .isInstanceOf(JiraRateLimitedException.class);
        }
    }

    @Test
    void aRedirectIsNotFollowedSoCredentialsNeverLeaveTheConfiguredHost() {
        WIREMOCK.stubFor(get(urlEqualTo(ISSUE_QUERY))
                .willReturn(aResponse().withStatus(302).withHeader("Location", TestInstances.base() + "/elsewhere")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/elsewhere")).willReturn(okJson("{}")));

        assertThatThrownBy(() -> getIssue())
                .isInstanceOf(JiraApiException.class)
                .hasMessageContaining("HTTP 302");

        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/elsewhere")));
    }

    @Test
    void anAnswerWithoutTheBodyTheOperationNeedsFailsLoudly() {
        WIREMOCK.stubFor(get(urlEqualTo(ISSUE_QUERY)).willReturn(aResponse().withStatus(200)));
        assertThatThrownBy(() -> getIssue())
                .isInstanceOf(JiraException.class)
                .hasMessage("Jira instance 'cloud': the answer for issue OPS-7 (HTTP 200) has no body,"
                        + " but a JSON object was expected");

        WIREMOCK.stubFor(get(urlEqualTo(ISSUE_QUERY))
                .willReturn(aResponse().withStatus(200).withBody("<html>login</html>")));
        assertThatThrownBy(() -> getIssue())
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("is not a JSON object");

        WIREMOCK.stubFor(get(urlEqualTo(ISSUE_QUERY)).willReturn(okJson("{\"id\":\"1\",\"fields\":{}}")));
        assertThatThrownBy(() -> getIssue()).hasMessage("Jira answered the issue without 'key'");
    }

    @Test
    void anUnreachableJiraIsATransportExceptionWithoutTheUrl() {
        JiraInstanceConfig config = TestInstances.cloud();
        config.setBaseUrl("http://localhost:1");
        config.setConnectTimeout(Duration.ofSeconds(1));
        JiraInstanceRegistry unreachable = new JiraInstanceRegistry(Map.of("down", config), null);

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(
                () -> JiraAction.GET_ISSUE.execute(unreachable, JiraActionTest.params("issueKey", "OPS-7"), true));

        assertThat(thrown)
                .isInstanceOf(JiraException.class)
                .isNotInstanceOf(JiraApiException.class)
                .hasMessageStartingWith("Cannot call Jira instance 'down': GET issue OPS-7: ")
                .hasMessageNotContaining("localhost");
        assertThat(thrown.getCause()).isNotNull();
    }

    @Test
    void aClosedRegistryRefusesFurtherCalls() {
        JiraInstanceRegistry closed = new JiraInstanceRegistry(TestInstances.all(), "cloud");
        closed.close();

        assertThatThrownBy(() -> closed.instance(null)).hasMessage("The Jira instance registry is closed");
    }

    @Test
    void anAnswerLargerThanTheLimitIsRefusedNotTruncated() {
        WIREMOCK.stubFor(
                get(urlEqualTo(ISSUE_QUERY)).willReturn(okJson("{\"pad\":\"" + "x".repeat(9 * 1024 * 1024) + "\"}")));

        assertThatThrownBy(() -> getIssue())
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("answered with more than 8388608 bytes");
    }
}
