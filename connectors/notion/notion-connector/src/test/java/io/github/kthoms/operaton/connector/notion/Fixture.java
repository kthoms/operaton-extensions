/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Workspaces that point at WireMock, the answers of the Notion API in the shapes the Notion reference
 * shows (page objects, query lists, error objects) and a recording sleeper.
 */
final class Fixture {

    static final String TOKEN = "secret_fake0001TokenValueForTestsOnly";

    /** The ids of the examples in the Notion reference. */
    static final String DATABASE = "d9824bdc-8445-4327-be8b-5b47500af6ce";

    static final String PAGE = "59833787-2cf9-4fdf-8782-e53db20768a5";
    static final String BLOCK = "b55c9c91-384d-452b-81db-d1ef79372b75";

    private Fixture() {}

    static NotionWorkspaceConfig workspace(String base) {
        NotionWorkspaceConfig config = new NotionWorkspaceConfig();
        config.setToken(TOKEN);
        config.setBaseUrl(base);
        // three retries with short waits; the worst case stays below the default max-call-duration
        config.setMaxRetries(3);
        config.setRequestTimeout(Duration.ofSeconds(10));
        config.setRetryDelay(Duration.ofMillis(10));
        config.setMaxRetryWait(Duration.ofSeconds(5));
        return config;
    }

    static NotionClient client(NotionWorkspaceConfig config, RecordingSleeper sleeper) {
        return new NotionRegistry(Map.of("team", config), null, sleeper, Clock.systemUTC()).workspace("team");
    }

    static NotionClient client(NotionWorkspaceConfig config) {
        return client(config, new RecordingSleeper());
    }

    static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> params = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            params.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return params;
    }

    static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json; charset=utf-8")
                .withBody(body);
    }

    /** The error object of the Notion API. */
    static String error(int status, String code, String message) {
        return "{\"object\":\"error\",\"status\":" + status + ",\"code\":\"" + code + "\",\"message\":\"" + message
                + "\",\"request_id\":\"2c8fb5d1-6f6c-4a53-a0c5-2b1a4a1d3a57\"}";
    }

    /** A rich text object as the API answers it. */
    private static String richText(String text) {
        return "[{\"type\":\"text\",\"text\":{\"content\":\"" + text
                + "\",\"link\":null},\"annotations\":{\"bold\":false}," + "\"plain_text\":\"" + text
                + "\",\"href\":null}]";
    }

    /** A page of a task database with the properties Name (title), Status (status) and Estimate (number). */
    static String page(String id, String name, String status, int estimate) {
        return "{\"object\":\"page\",\"id\":\"" + id + "\",\"created_time\":\"2026-01-15T10:00:00.000Z\","
                + "\"last_edited_time\":\"2026-01-15T10:00:00.000Z\",\"archived\":false,"
                + "\"parent\":{\"type\":\"database_id\",\"database_id\":\"" + DATABASE + "\"},"
                + "\"url\":\"https://www.notion.so/" + id.replace("-", "") + "\",\"properties\":{"
                + "\"Name\":{\"id\":\"title\",\"type\":\"title\",\"title\":" + richText(name) + "},"
                + "\"Status\":{\"id\":\"s%3Ak\",\"type\":\"status\",\"status\":{\"id\":\"1\",\"name\":\"" + status
                + "\",\"color\":\"blue\"}},"
                + "\"Estimate\":{\"id\":\"n\",\"type\":\"number\",\"number\":" + estimate + "}}}";
    }

    static String list(boolean hasMore, String nextCursor, String... pages) {
        return "{\"object\":\"list\",\"results\":[" + String.join(",", pages) + "],\"next_cursor\":"
                + (nextCursor == null ? "null" : "\"" + nextCursor + "\"") + ",\"has_more\":" + hasMore
                + ",\"type\":\"page_or_database\",\"page_or_database\":{}}";
    }

    /** The answer to appending blocks: the list of the new blocks. */
    static String blocks(String... ids) {
        List<String> results = new ArrayList<>();
        for (String id : ids) {
            results.add("{\"object\":\"block\",\"id\":\"" + id + "\",\"type\":\"paragraph\",\"archived\":false,"
                    + "\"paragraph\":{\"rich_text\":[],\"color\":\"default\"}}");
        }
        return "{\"object\":\"list\",\"results\":[" + String.join(",", results)
                + "],\"next_cursor\":null,\"has_more\":false,\"type\":\"block\",\"block\":{}}";
    }

    /** Records the waits instead of sleeping. */
    static final class RecordingSleeper implements Sleeper {
        final List<Duration> waits = new CopyOnWriteArrayList<>();

        @Override
        public void sleep(Duration duration) {
            waits.add(duration);
        }

        List<Duration> waits() {
            return new ArrayList<>(waits);
        }
    }
}
