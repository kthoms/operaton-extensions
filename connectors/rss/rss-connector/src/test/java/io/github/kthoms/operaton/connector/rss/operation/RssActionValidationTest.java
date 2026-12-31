/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import io.github.kthoms.operaton.connector.rss.feed.FeedService;
import io.github.kthoms.operaton.connector.rss.feed.FetchResult;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The parameter validation of the connector and the delegate (RssAction, Values, FetchRequest) in one table. A valid
 * call reaches the service, whose default settings allow no download: that refusal is the sign validation passed.
 */
class RssActionValidationTest {

    private static final String PASSED =
            "Downloads are switched off: configure allowedHosts (allowed-hosts) with the hosts the connector may call";
    private static final String URL = "https://feeds.example.org/feed.xml";

    static Stream<Arguments> cases() {
        return Stream.of(
                Arguments.of(params(), "Parameter 'url' is required"),
                Arguments.of(params("url", null), "Parameter 'url' is required"),
                Arguments.of(params("url", " "), "Parameter 'url' must not be blank"),
                Arguments.of(params("url", 42), "Parameter 'url' must be a string, got java.lang.Integer"),
                Arguments.of(
                        params("url", URL, "since", "x"),
                        "Unknown parameter(s) [since]; allowed: [etag, lastModified, maxResults, sinceDate, sinceId, url]"),
                Arguments.of(
                        params("url", URL, "sinceId", "a", "sinceDate", "2026-03-01T00:00:00Z"),
                        "Parameters 'sinceId' and 'sinceDate' exclude each other: give at most one marker"),
                Arguments.of(params("url", URL, "sinceId", " "), "Parameter 'sinceId' must not be blank"),
                Arguments.of(
                        params("url", URL, "sinceId", "a".repeat(2049)),
                        "Parameter 'sinceId' is longer than 2048 characters, was 2049"),
                Arguments.of(params("url", URL, "sinceId", "a".repeat(2048)), PASSED),
                Arguments.of(
                        params("url", URL, "sinceId", "a\nb"),
                        "Parameter 'sinceId' must not contain control characters"),
                Arguments.of(params("url", URL, "sinceId", "Prüfung-1"), PASSED),
                Arguments.of(
                        params("url", URL, "etag", "\"ü\""),
                        "Parameter 'etag' must contain only visible ASCII characters and spaces (it is sent as an HTTP header)"),
                Arguments.of(params("url", URL, "lastModified", "Tue, 03 Mar 2026 09:00:00 GMT"), PASSED),
                Arguments.of(
                        params("url", URL, "sinceDate", "2026-03-01T00:00:00"),
                        "Parameter 'sinceDate' must be an ISO-8601 date-time with an offset or Z, such as 2026-03-02T09:00:00Z, was '2026-03-01T00:00:00'"),
                Arguments.of(
                        params("url", URL, "sinceDate", 5),
                        "Parameter 'sinceDate' must be a date-time, got java.lang.Integer"),
                Arguments.of(params("url", URL, "sinceDate", Instant.parse("2026-03-01T00:00:00Z")), PASSED),
                Arguments.of(params("url", URL, "maxResults", 0), "Parameter 'maxResults' must be at least 1, was 0"),
                Arguments.of(params("url", URL, "maxResults", -1), "Parameter 'maxResults' must be at least 1, was -1"),
                Arguments.of(params("url", URL, "maxResults", 1), PASSED),
                Arguments.of(params("url", URL, "maxResults", "1"), PASSED),
                Arguments.of(params("url", URL, "maxResults", "one"), "Parameter 'maxResults' must be an integer"),
                Arguments.of(
                        params("url", URL, "maxResults", 1.5),
                        "Parameter 'maxResults' must be an integer, got java.lang.Double"),
                Arguments.of(
                        params("url", URL, "maxResults", 1001),
                        "Parameter 'maxResults' must be at most 1000 (maxEntries), was 1001"));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("cases")
    void parameterIsValidated(Map<String, Object> parameters, String message) {
        assertThatThrownBy(() -> RssAction.execute(FeedService.withDefaults(), parameters))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage(message);
    }

    @Test
    void theOutputsMapHasEveryNameOfOutputsInOrder() {
        FetchResult result =
                new FetchResult(true, List.of(), false, null, "n-1", null, "\"v\"", null, null, null, null);

        Map<String, Object> outputs = RssAction.outputs(result);

        assertThat(outputs.keySet()).containsExactlyElementsOf(RssAction.OUTPUTS);
        assertThat(outputs)
                .containsEntry("nextSinceId", "n-1")
                .containsEntry("etag", "\"v\"")
                .containsEntry("entryCount", 0);
    }

    private static Map<String, Object> params(Object... keyValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }
}
