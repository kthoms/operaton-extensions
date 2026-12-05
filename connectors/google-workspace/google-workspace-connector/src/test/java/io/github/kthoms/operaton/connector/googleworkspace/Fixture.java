/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** Test keys, accounts that point at WireMock, a recording sleeper and a movable clock. */
final class Fixture {

    static final String CLIENT_EMAIL = "operaton-test@demo-project.iam.gserviceaccount.com";
    /** The access token that the stubbed token endpoint hands out. */
    static final String ACCESS_TOKEN = "ya29.test-access-token-0001";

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

    /** The PKCS#8 PEM text of the test private key, as in a service account key file. */
    static String privatePem() {
        String body = Base64.getMimeEncoder(64, "\n".getBytes())
                .encodeToString(KEY_PAIR.getPrivate().getEncoded());
        return "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n";
    }

    /** A key file's JSON in the shape documented at https://cloud.google.com/iam/docs/keys-create-delete. */
    static String keyJson(String tokenUri) {
        Map<String, Object> key = new LinkedHashMap<>();
        key.put("type", "service_account");
        key.put("project_id", "demo-project");
        key.put("private_key_id", "0123456789abcdef");
        key.put("private_key", privatePem());
        key.put("client_email", CLIENT_EMAIL);
        key.put("client_id", "123456789012345678901");
        key.put("token_uri", tokenUri);
        return Json.write(key);
    }

    /** An account whose three APIs and token endpoint are the given WireMock base URL. */
    static GoogleAccountConfig account(String base) {
        GoogleAccountConfig config = new GoogleAccountConfig();
        config.setServiceAccountKeyJson(keyJson(base + "/token"));
        config.setSheetsBaseUrl(base);
        config.setDriveBaseUrl(base);
        config.setGmailBaseUrl(base);
        config.setRetryDelay(Duration.ofMillis(10));
        config.setMaxRetryWait(Duration.ofSeconds(5));
        return config;
    }

    /** Token endpoint answer as documented at https://developers.google.com/identity/protocols/oauth2/service-account#httprest */
    static void stubToken(WireMockServer server) {
        server.stubFor(tokenStub());
    }

    static void stubToken(com.github.tomakehurst.wiremock.junit5.WireMockExtension extension) {
        extension.stubFor(tokenStub());
    }

    private static com.github.tomakehurst.wiremock.client.MappingBuilder tokenStub() {
        return post("/token")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"access_token\":\"" + ACCESS_TOKEN
                                + "\",\"expires_in\":3599,\"token_type\":\"Bearer\"}"));
    }

    static GoogleWorkspaceClient client(GoogleAccountConfig config, RecordingSleeper sleeper, Clock clock) {
        return new GoogleWorkspaceRegistry(Map.of("main", config), null, sleeper, clock).account("main");
    }

    static GoogleWorkspaceClient client(String base) {
        return client(account(base), new RecordingSleeper(), Clock.systemUTC());
    }

    static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> params = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            params.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return params;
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
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
