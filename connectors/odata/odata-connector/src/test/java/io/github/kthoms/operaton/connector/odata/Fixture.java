/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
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

/**
 * Services that point at WireMock, OData v4 answers in the shapes the OData JSON format
 * specification shows, a recording sleeper and a movable clock.
 */
final class Fixture {

    static final String ROOT_PATH = "/odata/v4/sales";
    static final String ACCESS_TOKEN = "fake-access-token-0001";

    private Fixture() {}

    /** A service without authentication whose root is {@code <base>/odata/v4/sales}. */
    static ODataServiceConfig none(String base) {
        ODataServiceConfig config = new ODataServiceConfig();
        config.setServiceRoot(base + ROOT_PATH);
        config.setAuthentication(ODataServiceConfig.AUTH_NONE);
        fastRetries(config);
        return config;
    }

    static ODataServiceConfig basic(String base) {
        ODataServiceConfig config = none(base);
        config.setAuthentication(ODataServiceConfig.AUTH_BASIC);
        config.setUsername("integration");
        config.setPassword("s3cr3t-password");
        return config;
    }

    static ODataServiceConfig oauth(String base) {
        ODataServiceConfig config = none(base);
        config.setAuthentication(ODataServiceConfig.AUTH_OAUTH2);
        config.setTokenUrl(base + "/oauth/token");
        config.setClientId("client-1");
        config.setClientSecret("client-s3cr3t");
        config.setScope("sales.read sales.write");
        return config;
    }

    /** Three retries with short waits. */
    static void fastRetries(ODataServiceConfig config) {
        config.setMaxRetries(3);
        config.setRequestTimeout(Duration.ofSeconds(10));
        config.setRetryDelay(Duration.ofMillis(10));
        config.setMaxRetryWait(Duration.ofSeconds(5));
    }

    static MappingBuilder tokenStub(String accessToken, int expiresIn) {
        return post("/oauth/token")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"access_token\":\"" + accessToken + "\",\"token_type\":\"Bearer\",\"expires_in\":"
                                + expiresIn + "}"));
    }

    static void stubToken(WireMockServer server) {
        server.stubFor(tokenStub(ACCESS_TOKEN, 3600));
    }

    static ODataClient client(ODataServiceConfig config, RecordingSleeper sleeper, Clock clock) {
        return new ODataRegistry(Map.of("erp", config), null, sleeper, clock).service("erp");
    }

    static ODataClient client(ODataServiceConfig config) {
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
                .withHeader("Content-Type", "application/json;odata.metadata=minimal")
                .withBody(body);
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
