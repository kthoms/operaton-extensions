/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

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

    /** The personal access token of the test accounts: a throwaway value. */
    static final String TOKEN = "patFAKE0000000001.fake-test-token-0001";

    /** The base of the test accounts. */
    static final String BASE = "appA1b2C3d4E5f6G7";

    /** The path of the table {@code Attendees} in {@link #BASE}. */
    static final String ATTENDEES = "/v0/" + BASE + "/Attendees";

    private Fixture() {}

    /** An account whose base URL is the given WireMock base URL, with fast retries. */
    static AirtableAccountConfig account(String base) {
        AirtableAccountConfig config = new AirtableAccountConfig();
        config.setBaseUrl(base);
        config.setAccessToken(TOKEN);
        config.setBaseId(BASE);
        fastRetries(config);
        return config;
    }

    /** Three retries with short waits; the worst case (4 x 10 s + 3 x 30 s) stays below the default max-call-duration. */
    static void fastRetries(AirtableAccountConfig config) {
        config.setMaxRetries(3);
        config.setRequestTimeout(Duration.ofSeconds(10));
        config.setRetryDelay(Duration.ofMillis(10));
        config.setMaxRetryWait(Duration.ofSeconds(30));
    }

    static AirtableClient client(AirtableAccountConfig config, RecordingSleeper sleeper, Clock clock) {
        return new AirtableRegistry(Map.of("events", config), null, sleeper, clock).account("events");
    }

    static AirtableClient client(AirtableAccountConfig config) {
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

    /** A record in the shape of the Web API: {@code {"id","createdTime","fields"}}. */
    static String record(String id, String fieldsJson) {
        return "{\"id\":\"" + id + "\",\"createdTime\":\"2026-01-15T10:00:00.000Z\",\"fields\":" + fieldsJson + "}";
    }

    /** The error body with an object: {@code {"error":{"type":...,"message":...}}} (https://airtable.com/developers/web/api/errors). */
    static String error(String type, String message) {
        return "{\"error\":{\"type\":\"" + type + "\",\"message\":\"" + message + "\"}}";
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
