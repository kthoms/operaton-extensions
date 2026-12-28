/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import static io.github.kthoms.operaton.connector.bigquery.RestStubs.config;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.createJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.createdJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.error;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.insertAll;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.jobError;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.json;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.queryResults;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.queryStatistics;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.results;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.startServer;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.verifyNoUnmatchedAndReset;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.bigquery.internal.BigqueryAction;
import io.github.kthoms.operaton.connector.bigquery.internal.CallContext;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

/**
 * Log and message injection: text from a process variable or from BigQuery never carries a control character into an
 * exception message (the engine's job log and incident text) or a log line. One row per site that builds a message
 * from such text; the chokepoint is {@link BigqueryConnectorException#clean}.
 */
class ControlCharacterTest {

    static final WireMockServer wm = startServer();

    /** What a process variable can carry. */
    private static final String BAD = "a\r\nFAKE";

    /** The same text as it appears inside a JSON string of a BigQuery answer. */
    private static final String BAD_JSON = "a\\r\\nFAKE";

    @AfterEach
    void reset() {
        verifyNoUnmatchedAndReset(wm);
    }

    @AfterAll
    static void stop() {
        wm.stop();
    }

    private record Site(String name, Runnable stubs, BigqueryAction action, Map<String, Object> params) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static Map<String, Object> with(Map<String, Object> base, String key, Object value) {
        Map<String, Object> copy = new HashMap<>(base);
        copy.put(key, value);
        return copy;
    }

    private static Map<String, Object> load() {
        return Map.of("dataset", "sales", "table", "orders", "sourceUris", "gs://bucket/o.json", "idempotencyKey", "k");
    }

    private static Map<String, Object> insert() {
        return Map.of("dataset", "sales", "table", "orders", "rows", List.of(Map.of("id", 1)), "idempotencyKey", "k");
    }

    private static Map<String, Object> query() {
        return Map.of("query", "SELECT 1 AS n");
    }

    static List<Arguments> sites() {
        Runnable none = () -> {};
        Runnable jobAnswer =
                () -> wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        return List.of(
                site("dataset", none, BigqueryAction.INSERT, with(insert(), "dataset", BAD)),
                site("table", none, BigqueryAction.INSERT, with(insert(), "table", BAD)),
                site("source URI", none, BigqueryAction.LOAD, with(load(), "sourceUris", BAD)),
                site("load format", none, BigqueryAction.LOAD, with(load(), "format", BAD)),
                site("load write disposition", none, BigqueryAction.LOAD, with(load(), "writeDisposition", BAD)),
                site("typed parameter", none, BigqueryAction.QUERY, with(query(), "maxRows", BAD)),
                site("query parameter name", none, BigqueryAction.QUERY, with(query(), "parameters", Map.of(BAD, 1))),
                site(
                        "query parameter value",
                        none,
                        BigqueryAction.QUERY,
                        with(query(), "parameters", Map.of("p", Map.of("type", "INT64", "value", BAD)))),
                site("unknown query name", none, BigqueryAction.QUERY, Map.of("queryName", BAD)),
                site(
                        "insert rejected rows",
                        () -> wm.stubFor(insertAll("sales", "orders")
                                .willReturn(json(
                                        200,
                                        "{\"insertErrors\":[{\"index\":0,\"errors\":[{\"reason\":\"" + BAD_JSON
                                                + "\",\"location\":\"" + BAD_JSON + "\",\"message\":\"" + BAD_JSON
                                                + "\"}]}]}"))),
                        BigqueryAction.INSERT,
                        insert()),
                site(
                        "job error",
                        () -> wm.stubFor(createJob()
                                .willReturn(createdJob(
                                        "DONE", "query", queryStatistics(), jobError(BAD_JSON, BAD_JSON, BAD_JSON)))),
                        BigqueryAction.QUERY,
                        query()),
                site(
                        "HTTP error of a job call",
                        () -> wm.stubFor(createJob().willReturn(error(400, BAD_JSON, BAD_JSON))),
                        BigqueryAction.QUERY,
                        query()),
                site(
                        "HTTP error of the result read",
                        () -> {
                            jobAnswer.run();
                            wm.stubFor(queryResults().willReturn(error(400, BAD_JSON, BAD_JSON)));
                        },
                        BigqueryAction.QUERY,
                        query()),
                site(
                        "schema field without a type",
                        () -> {
                            jobAnswer.run();
                            wm.stubFor(queryResults()
                                    .willReturn(json(
                                            200,
                                            "{\"jobComplete\":true,\"schema\":{\"fields\":[{\"name\":\"" + BAD_JSON
                                                    + "\"}]}}")));
                        },
                        BigqueryAction.QUERY,
                        query()),
                site(
                        "value of a result row",
                        () -> {
                            jobAnswer.run();
                            wm.stubFor(queryResults()
                                    .willReturn(results(
                                            "1",
                                            "{\"name\":\"" + BAD_JSON + "\",\"type\":\"INTEGER\"}",
                                            "{\"f\":[{\"v\":\"" + BAD_JSON + "\"}]}")));
                        },
                        BigqueryAction.QUERY,
                        query()));
    }

    private static Arguments site(String name, Runnable stubs, BigqueryAction action, Map<String, Object> params) {
        return Arguments.of(new Site(name, stubs, action, params));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("sites")
    void noControlCharacterReachesAnExceptionMessage(Site site) {
        site.stubs().run();
        BigqueryConnectionConfig config = config(wm);
        try (BigqueryConnectionRegistry registry = new BigqueryConnectionRegistry(Map.of("test", config), "test")) {
            assertThatThrownBy(() -> site.action().execute(registry, site.params(), CallContext.none(), true))
                    .satisfies(e -> {
                        for (Throwable t = e; t != null; t = t.getCause()) {
                            assertThat(t.getMessage())
                                    .as("message of %s", t.getClass())
                                    .doesNotContain("\r", "\n");
                        }
                    })
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageNotContaining("\r")
                    .hasMessageNotContaining("\n");
        }
    }

    @Test
    void theChokepointTurnsControlCharactersIntoUnderscoresAndCutsLongText() {
        assertThat(BigqueryConnectorException.clean("a\r\nb\tc\u001b[31m")).isEqualTo("a__b_c_[31m");
        assertThat(BigqueryConnectorException.clean(null)).isNull();
        String atLimit = "x".repeat(2000);
        assertThat(BigqueryConnectorException.clean(atLimit)).isEqualTo(atLimit);
        assertThat(BigqueryConnectorException.clean(atLimit + "y")).isEqualTo(atLimit + "...");
        assertThat(new BigqueryConnectorException(BAD).getMessage()).isEqualTo("a__FAKE");
        assertThat(new BigqueryJobException("m", "job", BAD, BAD).getReason()).isEqualTo("a__FAKE");
        assertThat(BigqueryConnection.redact("Bearer ya29.TOKEN\r\nFAKE")).doesNotContain("\r", "\n", "TOKEN");
    }

    @Test
    void noControlCharacterReachesALogLine() {
        Logger connection = (Logger) LoggerFactory.getLogger(BigqueryConnection.class);
        Logger reader = (Logger) LoggerFactory.getLogger(ResultReader.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        connection.addAppender(appender);
        reader.addAppender(appender);
        try {
            wm.stubFor(createJob()
                    .inScenario("log")
                    .whenScenarioStateIs("Started")
                    .willReturn(error(503, BAD_JSON, BAD_JSON))
                    .willSetStateTo("second"));
            wm.stubFor(createJob()
                    .inScenario("log")
                    .whenScenarioStateIs("second")
                    .willReturn(createdJob("DONE", "query", queryStatistics(), null)));
            wm.stubFor(queryResults()
                    .inScenario("read")
                    .whenScenarioStateIs("Started")
                    .willReturn(error(503, BAD_JSON, BAD_JSON))
                    .willSetStateTo("second"));
            wm.stubFor(queryResults()
                    .inScenario("read")
                    .whenScenarioStateIs("second")
                    .willReturn(results("1", "{\"name\":\"n\",\"type\":\"INTEGER\"}", "{\"f\":[{\"v\":\"1\"}]}")));
            BigqueryConnectionConfig config = config(wm);
            config.setMaxRetries(1);
            config.setRetryDelay(Duration.ofMillis(1));
            try (BigqueryConnectionRegistry registry = new BigqueryConnectionRegistry(Map.of("test", config), "test")) {
                BigqueryAction.QUERY.execute(registry, query(), CallContext.none(), true);
            }
            assertThat(appender.list).hasSizeGreaterThanOrEqualTo(2);
            for (ILoggingEvent event : appender.list) {
                assertThat(event.getFormattedMessage()).doesNotContain("\r", "\n");
            }
            assertThat(appender.list).anyMatch(e -> e.getFormattedMessage().contains("FAKE"));
        } finally {
            connection.detachAppender(appender);
            reader.detachAppender(appender);
        }
    }

    // ------------------------------------------------------------------------------------------ result values

    @Test
    void aResultValueNeverAppearsInAnExceptionMessageOrItsCauses() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        wm.stubFor(queryResults()
                .willReturn(results(
                        "2",
                        "{\"name\":\"amount\",\"type\":\"INTEGER\"}",
                        "{\"f\":[{\"v\":\"7\"}]},{\"f\":[{\"v\":\"SECRET-PII-VALUE\"}]}")));
        try (BigqueryConnectionRegistry registry = new BigqueryConnectionRegistry(Map.of("test", config(wm)), "test")) {
            assertThatThrownBy(() -> BigqueryAction.QUERY.execute(registry, query(), CallContext.none(), true))
                    .satisfies(e -> {
                        for (Throwable t = e; t != null; t = t.getCause()) {
                            assertThat(t.getMessage()).doesNotContain("SECRET-PII-VALUE");
                        }
                    })
                    .hasMessageContaining("row 1")
                    .hasMessageContaining("Column 'amount' (INTEGER)");
        }
    }

    @Test
    void anAnswerThatIsNotJsonIsNotQuotedInTheMessageOrItsCauses() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        wm.stubFor(queryResults().willReturn(json(200, "{\"rows\": SECRET-BODY-TEXT")));
        try (BigqueryConnectionRegistry registry = new BigqueryConnectionRegistry(Map.of("test", config(wm)), "test")) {
            assertThatThrownBy(() -> BigqueryAction.QUERY.execute(registry, query(), CallContext.none(), true))
                    .satisfies(e -> {
                        for (Throwable t = e; t != null; t = t.getCause()) {
                            assertThat(t.getMessage()).doesNotContain("SECRET-BODY-TEXT");
                        }
                    })
                    .hasMessageContaining("is not valid JSON");
        }
    }

    @Test
    void aSchemaFieldIsNamedNotDumped() {
        Consumer<String> check = schema -> {
            com.google.gson.JsonObject object =
                    com.google.gson.JsonParser.parseString(schema).getAsJsonObject();
            assertThatThrownBy(() -> io.github.kthoms.operaton.connector.bigquery.internal.Rows.columns(object))
                    .hasMessageContaining("without a name or a type")
                    .hasMessageNotContaining("SECRET-FIELD-TEXT");
        };
        check.accept("{\"fields\":[{\"name\":\"a\",\"description\":\"SECRET-FIELD-TEXT\"}]}");
    }
}
