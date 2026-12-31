/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.rss.feed.Feeds.atom;
import static io.github.kthoms.operaton.connector.rss.feed.Feeds.entry;
import static io.github.kthoms.operaton.connector.rss.feed.Feeds.item;
import static io.github.kthoms.operaton.connector.rss.feed.Feeds.rss;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.connect.ConnectorRequestException;

/** The connector and the delegate on a real embedded engine (H2), reading feeds from a local HTTP server (WireMock). */
class ProcessTest {

    static final RssPlugin PLUGIN = new RssPlugin();
    static final WireMockServer SERVER =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        // the server is started first: the allow-list names its dynamic port
        SERVER.start();
        PLUGIN.setAllowedHosts("127.0.0.1:" + SERVER.port());
        PLUGIN.setAllowInsecureHttp(true);
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void stopServer() {
        SERVER.stop();
    }

    @BeforeEach
    void resetServer() {
        SERVER.resetAll();
        SERVER.stubFor(get(urlEqualTo("/notices.xml"))
                .atPriority(5)
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/rss+xml; charset=utf-8")
                        .withHeader("ETag", "\"v3\"")
                        .withHeader("Last-Modified", "Tue, 03 Mar 2026 09:00:00 GMT")
                        .withBody(rss(
                                item("n-3", "Tue, 03 Mar 2026 09:00:00 GMT", "Third notice"),
                                item("n-2", "Mon, 02 Mar 2026 09:00:00 GMT", "Second notice"),
                                item("n-1", "Sun, 01 Mar 2026 09:00:00 GMT", "First notice")))));
        SERVER.stubFor(get(urlEqualTo("/notices.xml"))
                .atPriority(1)
                .withHeader("If-None-Match", equalTo("\"v3\""))
                .willReturn(aResponse().withStatus(304)));
    }

    static String url(String path) {
        return "http://127.0.0.1:" + SERVER.port() + path;
    }

    private static Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    private static ProcessInstance startConnector(String url, String sinceId, String etag, Object maxResults) {
        return engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "fetch-connector",
                        Variables.putValue("feedUrl", url)
                                .putValue("sinceId", sinceId)
                                .putValue("etag", etag)
                                .putValue("maxResults", maxResults));
    }

    @Test
    @Deployment(resources = "bpmn/fetch-connector.bpmn")
    void theConnectorReturnsTheNewEntriesOldestFirstWithTheMarkers() {
        ProcessInstance instance = startConnector(url("/notices.xml"), "n-1", null, null);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entries = (List<Map<String, Object>>) variable(instance, "entries");
        assertThat(entries).extracting(e -> e.get("id")).containsExactly("n-2", "n-3");
        assertThat(entries.get(1))
                .containsEntry("title", "Third notice")
                .containsEntry("link", "https://regulator.example.org/notices/n-3")
                .containsEntry("published", "2026-03-03T09:00:00Z")
                .containsEntry("summary", "Summary of Third notice")
                .containsEntry("categories", List.of());
        assertThat(variable(instance, "entryCount")).isEqualTo(2);
        assertThat(variable(instance, "notModified")).isEqualTo(false);
        assertThat(variable(instance, "hasMore")).isEqualTo(false);
        assertThat(variable(instance, "markerFound")).isEqualTo(true);
        assertThat(variable(instance, "sinceId")).isEqualTo("n-3");
        assertThat(variable(instance, "nextSinceDate")).isEqualTo("2026-03-03T09:00:00Z");
        assertThat(variable(instance, "etag")).isEqualTo("\"v3\"");
        assertThat(variable(instance, "lastModified")).isEqualTo("Tue, 03 Mar 2026 09:00:00 GMT");
        assertThat(variable(instance, "feedTitle")).isEqualTo("Regulator notices");
        assertThat(variable(instance, "feedLink")).isEqualTo("https://regulator.example.org/notices");
        assertThat(variable(instance, "feedType")).isEqualTo("rss_2.0");
    }

    @Test
    @Deployment(resources = "bpmn/fetch-connector.bpmn")
    void theConnectorAnswersAnUnchangedFeedWithNotModifiedAndNoEntries() {
        ProcessInstance instance = startConnector(url("/notices.xml"), "n-3", "\"v3\"", null);

        assertThat(variable(instance, "notModified")).isEqualTo(true);
        assertThat(variable(instance, "entries")).isEqualTo(List.of());
        assertThat(variable(instance, "entryCount")).isEqualTo(0);
        assertThat(variable(instance, "markerFound")).isNull();
        assertThat(variable(instance, "sinceId")).isEqualTo("n-3");
        assertThat(variable(instance, "etag")).isEqualTo("\"v3\"");
        assertThat(variable(instance, "feedTitle")).isNull();
        SERVER.verify(getRequestedFor(urlEqualTo("/notices.xml")).withHeader("If-None-Match", equalTo("\"v3\"")));
    }

    @Test
    @Deployment(resources = "bpmn/fetch-connector.bpmn")
    void maxResultsAsALiteralStringLimitsTheEntries() {
        ProcessInstance instance = startConnector(url("/notices.xml"), null, null, "2");

        assertThat(variable(instance, "entryCount")).isEqualTo(2);
        assertThat(variable(instance, "hasMore")).isEqualTo(true);
        assertThat(variable(instance, "sinceId")).isEqualTo("n-2");
        assertThat(variable(instance, "markerFound")).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/fetch-connector.bpmn")
    void aHostThatIsNotAllowedFailsTheStartWithoutARequest() {
        assertThatThrownBy(() -> startConnector("http://localhost:" + SERVER.port() + "/notices.xml", null, null, null))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessage("Connector 'rss-fetch' failed: The host 'localhost' is not in allowedHosts");
        assertThat(SERVER.getAllServeEvents()).isEmpty();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/bad-parameter-connector.bpmn")
    void anUnknownParameterFailsTheTask() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("bad-parameter-connector", Map.of("feedUrl", url("/notices.xml"))))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessage(
                        "Connector 'rss-fetch' failed: Unknown parameter(s) [since]; allowed: [etag, lastModified, maxResults, sinceDate, sinceId, url]");
        assertThat(SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/fetch-async.bpmn")
    void aFailingReadFailsTheJobAndEndsAsAnIncident() {
        SERVER.stubFor(get(urlEqualTo("/down.xml")).willReturn(aResponse().withStatus(503)));
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("fetch-async", Map.of("feedUrl", url("/down.xml")));
        Job job = engine.getManagementService().createJobQuery().singleResult();

        for (int retry = 3; retry > 0; retry--) {
            String jobId = job.getId();
            assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                    .hasMessage(
                            "Connector 'rss-fetch' failed: The server 127.0.0.1 answered the feed download with the HTTP status 503");
            job = engine.getManagementService().createJobQuery().singleResult();
            assertThat(job.getRetries()).isEqualTo(retry - 1);
        }
        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentMessage())
                .isEqualTo(
                        "Connector 'rss-fetch' failed: The server 127.0.0.1 answered the feed download with the HTTP status 503");
    }

    @Test
    @Deployment(resources = "bpmn/fetch-delegate.bpmn")
    void theDelegateReadsAnAtomFeedSinceADate() {
        SERVER.stubFor(get(urlEqualTo("/standards.atom"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/atom+xml")
                        .withBody(atom(
                                entry("urn:entry:3", "2026-03-03T10:00:00Z", null, "Third"),
                                entry("urn:entry:2", "2026-03-02T10:00:00Z", null, "Second"),
                                entry("urn:entry:1", "2026-03-01T10:00:00Z", null, "First")))));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "fetch-delegate",
                        Variables.putValue("feedUrl", url("/standards.atom"))
                                // a java.util.Date is accepted as well as an ISO-8601 text
                                .putValue("sinceDate", Date.from(java.time.Instant.parse("2026-03-01T10:00:00Z"))));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> news = (List<Map<String, Object>>) variable(instance, "news");
        assertThat(news).extracting(e -> e.get("title")).containsExactly("Second", "Third");
        assertThat(variable(instance, "newsCount")).isEqualTo(2);
        assertThat(variable(instance, "sinceDate")).isEqualTo("2026-03-03T10:00:00Z");
        assertThat(variable(instance, "lastEntryId")).isEqualTo("urn:entry:3");
        assertThat(variable(instance, "title")).isEqualTo("Standards updates");
        assertThat(variable(instance, "type")).isEqualTo("atom_1.0");
    }

    @Test
    @Deployment(resources = "bpmn/fetch-delegate.bpmn")
    void theDelegateRefusesASinceDateWithoutOffset() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "fetch-delegate",
                                Variables.putValue("feedUrl", url("/notices.xml"))
                                        .putValue("sinceDate", "2026-03-01T10:00:00")))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage(
                        "Parameter 'sinceDate' must be an ISO-8601 date-time with an offset or Z, such as 2026-03-02T09:00:00Z, was '2026-03-01T10:00:00'");
        assertThat(SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/delegate-credential.bpmn")
    void theDelegateRefusesACredentialNamedInputWithoutQuotingItsValue() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("delegate-credential", Map.of("feedUrl", url("/notices.xml"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage(
                        "Unknown parameter 'Token' for the rss delegate: the connector takes no credentials, and such a value is never call input")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("s3cr3t-token-value"));
        assertThat(SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/delegate-typo.bpmn")
    void theDelegateFailsOnADeclaredInputThatIsNoParameter() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("delegate-typo", Map.of("feedUrl", url("/notices.xml"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessageStartingWith("Unknown parameter(s) [sinceID] for the rss delegate; allowed: ");
        assertThat(SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/fetch-params.bpmn")
    void everyInvalidParameterFailsTheStartNamingIt() {
        String feed = url("/notices.xml");
        Object[][] cases = {
            {null, null, null, null, "Parameter 'url' is required"},
            {42, null, null, null, "Parameter 'url' must be a string, got java.lang.Integer"},
            {
                feed,
                "n-1",
                "2026-03-01T00:00:00Z",
                null,
                "Parameters 'sinceId' and 'sinceDate' exclude each other: give at most one marker"
            },
            {feed, null, null, 0, "Parameter 'maxResults' must be at least 1, was 0"},
            {feed, null, null, -1, "Parameter 'maxResults' must be at least 1, was -1"},
            {feed, null, null, "many", "Parameter 'maxResults' must be an integer"},
            {feed, null, null, 2.5, "Parameter 'maxResults' must be an integer, got java.lang.Double"},
            {feed, null, 20260301, null, "Parameter 'sinceDate' must be a date-time, got java.lang.Integer"},
            {feed, 7, null, null, "Parameter 'sinceId' must be a string, got java.lang.Integer"},
        };
        for (Object[] row : cases) {
            Map<String, Object> variables = new java.util.HashMap<>();
            variables.put("url", row[0]);
            variables.put("sinceId", row[1]);
            variables.put("sinceDate", row[2]);
            variables.put("maxResults", row[3]);
            assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("fetch-params", variables))
                    .as("url=%s sinceId=%s sinceDate=%s maxResults=%s", row[0], row[1], row[2], row[3])
                    .isInstanceOf(ConnectorRequestException.class)
                    .hasMessage("Connector 'rss-fetch' failed: " + row[4]);
        }
        assertThat(SERVER.getAllServeEvents()).isEmpty();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/fetch-params.bpmn")
    void maxResultsOneIsTheSmallestThatPasses() {
        Map<String, Object> variables = new java.util.HashMap<>();
        variables.put("url", url("/notices.xml"));
        variables.put("sinceId", null);
        variables.put("sinceDate", null);
        variables.put("maxResults", 1);

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("fetch-params", variables);

        assertThat(variable(instance, "entryCount")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/delegate-undeclared.bpmn")
    void theDelegateIgnoresLocalsTheTaskDoesNotDeclareEvenNamedLikeAParameterOrACredential() {
        // 'sinceId' and 'password' are locals of the scope (set by listeners) that the task does not declare
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("delegate-undeclared", Map.of("feedUrl", url("/notices.xml")));

        // sinceId 'n-2' was not used: all three entries are new
        assertThat(variable(instance, "count")).isEqualTo(3);
        assertThat(engine.getRuntimeService()
                        .getActivityInstance(instance.getId())
                        .getChildActivityInstances())
                .extracting(a -> a.getActivityId())
                .containsExactly("wait");
    }

    @Test
    @Deployment(resources = "bpmn/delegate-no-inputoutput.bpmn")
    void aDelegateTaskWithoutInputOutputReadsTheParameterNamedLocalsOfItsScope() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "delegate-no-inputoutput", Map.of("url", url("/notices.xml"), "sinceId", "n-2"));

        // the task read "url" and "sinceId" from the scope (a failure would have thrown) and the process reached the
        // user task
        assertThat(engine.getRuntimeService()
                        .getActivityInstance(instance.getId())
                        .getChildActivityInstances())
                .extracting(a -> a.getActivityId())
                .containsExactly("wait");
    }

    @Test
    @Deployment(resources = "bpmn/delegate-no-inputoutput.bpmn")
    void aDelegateTaskWithoutInputOutputRefusesACredentialNamedLocalWithoutQuotingItsValue() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "delegate-no-inputoutput",
                                Map.of("url", url("/notices.xml"), "password", "s3cr3t-token-value")))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage(
                        "Unknown parameter 'password' for the rss delegate: the connector takes no credentials, and such a value is never call input")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("s3cr3t-token-value"));
        assertThat(SERVER.getAllServeEvents()).isEmpty();
    }
}
