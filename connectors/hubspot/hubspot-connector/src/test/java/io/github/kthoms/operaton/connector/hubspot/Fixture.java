/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** Accounts that point at WireMock, a recording sleeper and a movable clock. */
final class Fixture {

    /** The private-app access token of the test accounts. */
    static final String TOKEN = "pat-na1-0a1b2c3d-fake-test-token-0001";

    private Fixture() {}

    /** An account whose base URL is the given WireMock base URL, with fast retries. */
    static HubSpotAccountConfig account(String base) {
        HubSpotAccountConfig config = new HubSpotAccountConfig();
        config.setBaseUrl(base);
        config.setAccessToken(TOKEN);
        fastRetries(config);
        return config;
    }

    /** Three retries with short waits; the worst case (4 x 10 s + 3 x 5 s) stays below the default max-call-duration. */
    static void fastRetries(HubSpotAccountConfig config) {
        config.setMaxRetries(3);
        config.setRequestTimeout(Duration.ofSeconds(10));
        config.setRetryDelay(Duration.ofMillis(10));
        config.setMaxRetryWait(Duration.ofSeconds(5));
    }

    static HubSpotClient client(HubSpotAccountConfig config, RecordingSleeper sleeper, Clock clock) {
        return new HubSpotRegistry(Map.of("crm", config), null, sleeper, clock).account("crm");
    }

    static HubSpotClient client(HubSpotAccountConfig config) {
        return client(config, new RecordingSleeper(), Clock.systemUTC());
    }

    static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> params = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            params.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return params;
    }

    /** A JSON answer. */
    static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json;charset=utf-8")
                .withBody(body);
    }

    /** A contact in the shape of the CRM objects API. */
    static String contact(String id, String email) {
        return "{\"id\":\"" + id + "\",\"properties\":{\"createdate\":\"2026-01-15T10:00:00.000Z\",\"email\":\""
                + email + "\",\"hs_object_id\":\"" + id + "\",\"lastmodifieddate\":\"2026-01-15T10:00:00.000Z\"},"
                + "\"createdAt\":\"2026-01-15T10:00:00.000Z\",\"updatedAt\":\"2026-01-15T10:00:00.000Z\","
                + "\"archived\":false}";
    }

    /** The error body of the CRM API (https://developers.hubspot.com/docs/api-reference/error-handling). */
    static String error(String category, String message, String code) {
        return "{\"status\":\"error\",\"message\":\"" + message + "\",\"correlationId\":\"8a3f6c3a-8296-4002-b0a6"
                + "-2a06fecf7c0c\",\"category\":\"" + category + "\""
                + (code == null ? "" : ",\"errors\":[{\"message\":\"detail\",\"code\":\"" + code + "\"}]") + "}";
    }

    /** Records the waits instead of sleeping. */
    static class RecordingSleeper implements Sleeper {
        final List<Duration> waits = new CopyOnWriteArrayList<>();

        @Override
        public void sleep(Duration duration) {
            waits.add(duration);
        }

        List<Duration> waits() {
            return new ArrayList<>(waits);
        }
    }

    /** A clock that only moves when told to. */
    static final class MovableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-01-15T10:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
