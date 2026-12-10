/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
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

/**
 * Instances that point at WireMock, the answers of the ServiceNow token endpoint and Table API in the
 * shapes the ServiceNow documentation shows, a recording sleeper and a movable clock.
 */
final class Fixture {

    static final String CLIENT_ID = "4b7c1c1f0c5e4a2e8d1d6f7a9b2c3d4e";
    static final String CLIENT_SECRET = "fake-client-secret-0001";
    static final String USERNAME = "svc.operaton";
    static final String PASSWORD = "fake-password-0001";
    /** The access token the stubbed token endpoint hands out. */
    static final String ACCESS_TOKEN = "fake-access-token-0001-AbCdEfGhIjKlMnOp";

    /** A sys_id as ServiceNow makes them: 32 hexadecimal digits. */
    static final String INCIDENT = "9de5069c5afe602b2ea0a04b66beb2c0";

    static final String TABLE = "/api/now/table";

    private Fixture() {}

    static ServiceNowInstanceConfig clientCredentials(String base) {
        ServiceNowInstanceConfig config = new ServiceNowInstanceConfig();
        config.setAuth(ServiceNowInstanceConfig.AUTH_OAUTH_CLIENT_CREDENTIALS);
        config.setInstanceUrl(base);
        config.setClientId(CLIENT_ID);
        config.setClientSecret(CLIENT_SECRET);
        fastRetries(config);
        return config;
    }

    static ServiceNowInstanceConfig oauthPassword(String base) {
        ServiceNowInstanceConfig config = clientCredentials(base);
        config.setAuth(ServiceNowInstanceConfig.AUTH_OAUTH_PASSWORD);
        config.setUsername(USERNAME);
        config.setPassword(PASSWORD);
        return config;
    }

    static ServiceNowInstanceConfig basic(String base) {
        ServiceNowInstanceConfig config = new ServiceNowInstanceConfig();
        config.setAuth(ServiceNowInstanceConfig.AUTH_BASIC);
        config.setInstanceUrl(base);
        config.setUsername(USERNAME);
        config.setPassword(PASSWORD);
        fastRetries(config);
        return config;
    }

    /** Three retries with short waits; the worst case stays below the default max-call-duration. */
    private static void fastRetries(ServiceNowInstanceConfig config) {
        config.setMaxRetries(3);
        config.setRequestTimeout(Duration.ofSeconds(10));
        config.setRetryDelay(Duration.ofMillis(10));
        config.setMaxRetryWait(Duration.ofSeconds(5));
    }

    /**
     * The token answer of {@code /oauth_token.do}: {@code access_token}, {@code refresh_token}, {@code
     * scope}, {@code token_type}, {@code expires_in} (seconds).
     */
    static MappingBuilder tokenStub(String accessToken) {
        return post("/oauth_token.do")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json;charset=UTF-8")
                        .withBody("{\"access_token\":\"" + accessToken + "\","
                                + "\"refresh_token\":\"fake-refresh-token\",\"scope\":\"useraccount\","
                                + "\"token_type\":\"Bearer\",\"expires_in\":1799}"));
    }

    static void stubToken(WireMockServer server) {
        server.stubFor(tokenStub(ACCESS_TOKEN));
    }

    static ServiceNowClient client(ServiceNowInstanceConfig config, RecordingSleeper sleeper, Clock clock) {
        return new ServiceNowRegistry(Map.of("itsm", config), null, sleeper, clock).instance("itsm");
    }

    static ServiceNowClient client(ServiceNowInstanceConfig config) {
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
    static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(int status, String body) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json;charset=UTF-8")
                .withBody(body);
    }

    /** The error answer of the Table API, for example {@code error("No Record found", "Record doesn't exist...")}. */
    static String error(String message, String detail) {
        return "{\"error\":{\"message\":\"" + message + "\",\"detail\":\"" + detail + "\"},\"status\":\"failure\"}";
    }

    /** An incident as the Table API answers with {@code sysparm_exclude_reference_link=true}. */
    static String incident(String sysId, String number, String shortDescription) {
        return "{\"sys_id\":\"" + sysId + "\",\"number\":\"" + number + "\",\"short_description\":\""
                + shortDescription + "\",\"state\":\"1\",\"priority\":\"3\",\"caller_id\":\"\","
                + "\"sys_created_on\":\"2026-01-15 10:00:00\"}";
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
