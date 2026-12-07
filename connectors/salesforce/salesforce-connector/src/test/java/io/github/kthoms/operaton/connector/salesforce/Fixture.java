/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Orgs that point at WireMock, the answers of the Salesforce token endpoint and REST API in the
 * shapes the Salesforce documentation shows, a recording sleeper and a movable clock.
 */
final class Fixture {

    static final String CLIENT_ID = "3MVG9fakeConsumerKeyForTests";
    static final String CLIENT_SECRET = "fake-consumer-secret-0001";
    static final String USERNAME = "integration@acme.example";
    /** The access token the stubbed token endpoint hands out. */
    static final String ACCESS_TOKEN = "00D5g000000AbCd!AQ0AQFakeAccessToken0001";

    static final String DATA = "/services/data/v62.0";

    static final KeyPair KEY_PAIR = generate();

    private Fixture() {}

    private static KeyPair generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The PKCS#8 PEM text of the test private key. */
    static String privatePem() {
        String body = Base64.getMimeEncoder(64, "\n".getBytes())
                .encodeToString(KEY_PAIR.getPrivate().getEncoded());
        return "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n";
    }

    /** A client credentials org whose login and instance URL are the given WireMock base URL. */
    static SalesforceOrgConfig clientCredentials(String base) {
        SalesforceOrgConfig config = new SalesforceOrgConfig();
        config.setAuthFlow(SalesforceOrgConfig.FLOW_CLIENT_CREDENTIALS);
        config.setLoginUrl(base);
        config.setClientId(CLIENT_ID);
        config.setClientSecret(CLIENT_SECRET);
        fastRetries(config);
        return config;
    }

    /** A JWT bearer org whose login and instance URL are the given WireMock base URL. */
    static SalesforceOrgConfig jwtBearer(String base) {
        SalesforceOrgConfig config = new SalesforceOrgConfig();
        config.setAuthFlow(SalesforceOrgConfig.FLOW_JWT_BEARER);
        config.setLoginUrl(base);
        config.setClientId(CLIENT_ID);
        config.setUsername(USERNAME);
        config.setPrivateKey(privatePem());
        fastRetries(config);
        return config;
    }

    /** Three retries with short waits; the worst case (175 s) stays below the default max-call-duration. */
    private static void fastRetries(SalesforceOrgConfig config) {
        config.setMaxRetries(3);
        config.setRequestTimeout(Duration.ofSeconds(10));
        config.setRetryDelay(Duration.ofMillis(10));
        config.setMaxRetryWait(Duration.ofSeconds(5));
    }

    /**
     * The token answer of the client credentials and JWT bearer flows: {@code access_token},
     * {@code instance_url}, {@code id}, {@code token_type}, {@code issued_at}, {@code scope}; no
     * lifetime (https://help.salesforce.com/s/articleView?id=sf.remoteaccess_oauth_client_credentials_flow.htm).
     */
    static MappingBuilder tokenStub(String instanceUrl, String accessToken) {
        return post("/services/oauth2/token")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json;charset=UTF-8")
                        .withBody("{\"access_token\":\"" + accessToken + "\",\"signature\":\"c2lnbmF0dXJl\","
                                + "\"scope\":\"api\",\"instance_url\":\"" + instanceUrl + "\","
                                + "\"id\":\"https://login.salesforce.com/id/00D5g000000AbCdEAK/0055g00000AbCdEAAV\","
                                + "\"token_type\":\"Bearer\",\"issued_at\":\"1767268800000\"}"));
    }

    static void stubToken(WireMockServer server) {
        server.stubFor(tokenStub("http://localhost:" + server.port(), ACCESS_TOKEN));
    }

    static SalesforceClient client(SalesforceOrgConfig config, RecordingSleeper sleeper, Clock clock) {
        return new SalesforceRegistry(Map.of("crm", config), null, sleeper, clock).org("crm");
    }

    static SalesforceClient client(SalesforceOrgConfig config) {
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
