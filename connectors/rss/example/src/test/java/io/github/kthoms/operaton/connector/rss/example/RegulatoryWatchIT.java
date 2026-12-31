/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the regulatory watch end to end: PostgreSQL for the engine, the regulator's web server played by WireMock with
 * the same mappings as the example's compose.yaml, and the timer of the polling process fired by hand (the job
 * executor is off, so every poll happens exactly when the test says).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"operaton.bpm.job-execution.enabled=false"})
@Testcontainers
@DirtiesContext
class RegulatoryWatchIT {

    private static final String FEED = "/notices/feed.xml";

    // The same mappings the example's compose.yaml serves (wiremock/mappings, wiremock/__files)
    private static final WireMockServer FEEDS =
            new WireMockServer(WireMockConfiguration.options().dynamicPort().usingFilesUnderDirectory("wiremock"));

    static {
        FEEDS.start();
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @DynamicPropertySource
    static void feed(DynamicPropertyRegistry registry) {
        // the WireMock server is plain HTTP on loopback with a dynamic port: the only place that switches HTTP on
        registry.add("operaton.extensions.connector.rss.allowed-hosts", () -> "127.0.0.1:" + FEEDS.port());
        registry.add("operaton.extensions.connector.rss.allow-insecure-http", () -> "true");
        registry.add("regwatch.feed-url", () -> "http://127.0.0.1:" + FEEDS.port() + FEED);
    }

    @AfterAll
    static void stopFeeds() {
        FEEDS.stop();
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    ManagementService managementService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void startFromScratch() {
        FEEDS.resetToDefaultMappings();
        FEEDS.resetRequests();
        runtimeService
                .createProcessInstanceQuery()
                .list()
                .forEach(i -> runtimeService.deleteProcessInstance(i.getId(), "test cleanup"));
        historyService
                .createHistoricProcessInstanceQuery()
                .list()
                .forEach(i -> historyService.deleteHistoricProcessInstance(i.getId()));
        managementService
                .createJobQuery()
                .withException()
                .list()
                .forEach(job -> managementService.setJobRetries(job.getId(), 3));
    }

    /** The timer of the polling process; firing it runs one poll and schedules the next. */
    private Job pollTimer() {
        return managementService
                .createJobQuery()
                .processDefinitionKey(RegulatoryWatch.POLLING_PROCESS)
                .timers()
                .singleResult();
    }

    private void poll() {
        managementService.executeJob(pollTimer().getId());
    }

    private List<String> reviewedNotices() {
        return taskService
                .createTaskQuery()
                .taskName("Review the regulatory notice")
                .orderByTaskCreateTime()
                .asc()
                .list()
                .stream()
                .map(task -> (String) taskService.getVariable(task.getId(), "noticeId"))
                .sorted()
                .toList();
    }

    private HistoricProcessInstance lastPoll() {
        return historyService
                .createHistoricProcessInstanceQuery()
                .processDefinitionKey(RegulatoryWatch.POLLING_PROCESS)
                .completed()
                .orderByProcessInstanceEndTime()
                .desc()
                .listPage(0, 1)
                .get(0);
    }

    private Object lastPollVariable(String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(lastPoll().getId())
                .variableName(name)
                .singleResult()
                .getValue();
    }

    @Test
    void everyNewNoticeIsReviewedOnceAcrossPolls() {
        // first poll: no marker yet, every notice of the feed is new
        poll();
        assertThat(reviewedNotices()).containsExactly("notice-2026-029", "notice-2026-030", "notice-2026-031");
        assertThat(lastPollVariable("noticeCount")).isEqualTo(3);
        assertThat(lastPollVariable("sinceId")).isEqualTo("notice-2026-031");
        assertThat(lastPollVariable("etag")).isEqualTo("\"notices-v1\"");
        FEEDS.verify(1, getRequestedFor(urlEqualTo(FEED)).withHeader("If-None-Match", absent()));
        Task review = taskService
                .createTaskQuery()
                .processInstanceBusinessKey("notice-2026-031")
                .singleResult();
        assertThat(taskService.getVariable(review.getId(), "noticeTitle"))
                .isEqualTo("Guidance on outsourcing to cloud providers");
        assertThat(taskService.getVariable(review.getId(), "noticeLink"))
                .isEqualTo("http://localhost:8089/notices/notice-2026-031.html");
        assertThat(taskService.getVariable(review.getId(), "noticePublished")).isEqualTo("2026-03-03T09:00:00Z");

        // second poll: the feed is unchanged, the server answers 304 and no review starts
        poll();
        FEEDS.verify(1, getRequestedFor(urlEqualTo(FEED)).withHeader("If-None-Match", equalTo("\"notices-v1\"")));
        assertThat(lastPollVariable("feedUnchanged")).isEqualTo(true);
        assertThat(lastPollVariable("noticeCount")).isEqualTo(0);
        assertThat(lastPollVariable("sinceId")).isEqualTo("notice-2026-031");
        assertThat(reviewedNotices()).hasSize(3);

        // the regulator publishes a notice: the third poll reviews only that one
        publishSecondEdition();
        poll();
        assertThat(lastPollVariable("noticeCount")).isEqualTo(1);
        assertThat(lastPollVariable("sinceId")).isEqualTo("notice-2026-032");
        assertThat(lastPollVariable("etag")).isEqualTo("\"notices-v2\"");
        assertThat(reviewedNotices())
                .containsExactly("notice-2026-029", "notice-2026-030", "notice-2026-031", "notice-2026-032");
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey(RegulatoryWatch.POLLING_PROCESS)
                        .completed()
                        .count())
                .isEqualTo(3);
    }

    @Test
    void aFeedServerThatIsDownFailsThePollAndStartsNoReview() {
        FEEDS.stubFor(get(urlEqualTo(FEED)).atPriority(1).willReturn(aResponse().withStatus(503)));
        String timerId = pollTimer().getId();

        assertThatThrownBy(() -> managementService.executeJob(timerId))
                .hasMessage(
                        "Connector 'rss-fetch' failed: The server 127.0.0.1 answered the feed download with the HTTP status 503");
        assertThat(managementService
                        .createJobQuery()
                        .jobId(timerId)
                        .singleResult()
                        .getRetries())
                .isEqualTo(2);
        assertThat(reviewedNotices()).isEmpty();
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey(RegulatoryWatch.POLLING_PROCESS)
                        .count())
                .isZero();

        // the server is back: the retry reads every notice, as the first poll would have
        FEEDS.resetToDefaultMappings();
        managementService.executeJob(timerId);
        assertThat(reviewedNotices()).hasSize(3);
    }

    @Test
    void aNoticeThatAlreadyHasAReviewIsNotReviewedTwice() {
        poll();
        // the feed server lost its validators and the marker is gone (say the history was cleaned up)
        historyService
                .createHistoricProcessInstanceQuery()
                .processDefinitionKey(RegulatoryWatch.POLLING_PROCESS)
                .list()
                .forEach(i -> historyService.deleteHistoricProcessInstance(i.getId()));

        poll();
        assertThat(lastPollVariable("noticeCount")).isEqualTo(3);
        assertThat(reviewedNotices()).containsExactly("notice-2026-029", "notice-2026-030", "notice-2026-031");
    }

    private static void publishSecondEdition() {
        // both stubs share the top priority with the 304 of the mappings: among equals the newest stub wins
        FEEDS.stubFor(get(urlEqualTo(FEED))
                .atPriority(1)
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/rss+xml; charset=utf-8")
                        .withHeader("ETag", "\"notices-v2\"")
                        .withBodyFile("notices-v2.xml")));
        FEEDS.stubFor(get(urlEqualTo(FEED))
                .atPriority(1)
                .withHeader("If-None-Match", equalTo("\"notices-v2\""))
                .willReturn(aResponse().withStatus(304).withHeader("ETag", "\"notices-v2\"")));
    }
}
