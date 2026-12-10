/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.notMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.ACCESS_TOKEN;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.INCIDENT;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.TABLE;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.error;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.incident;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.json;
import static io.github.kthoms.operaton.connector.servicenow.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Authentication, token handling, retries, deadlines and secret hygiene against WireMock. */
class TransportTest {

    private static WireMockServer server;
    private String base;
    private Fixture.RecordingSleeper sleeper;

    @BeforeAll
    static void start() {
        server = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        server.start();
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void reset() {
        server.resetAll();
        base = "http://localhost:" + server.port();
        sleeper = new Fixture.RecordingSleeper();
    }

    private ServiceNowClient client(ServiceNowInstanceConfig config) {
        return Fixture.client(config, sleeper, java.time.Clock.systemUTC());
    }

    private static Map<String, Object> getIncident(ServiceNowClient client) {
        return client.execute(params("operation", "get", "table", "incident", "sysId", INCIDENT), true);
    }

    private void stubIncident() {
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(200, "{\"result\":" + incident(INCIDENT, "INC1", "x") + "}")));
    }

    @Test
    void basicAuthenticationSendsTheEncodedUserAndPasswordAndNeverCallsTheTokenEndpoint() {
        stubIncident();

        getIncident(client(Fixture.basic(base)));

        String expected = "Basic "
                + Base64.getEncoder()
                        .encodeToString((Fixture.USERNAME + ":" + Fixture.PASSWORD).getBytes(StandardCharsets.UTF_8));
        server.verify(getRequestedFor(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .withHeader("Authorization", equalTo(expected))
                .withHeader("Accept", equalTo("application/json")));
        assertThat(server.findAll(postRequestedFor(urlPathEqualTo("/oauth_token.do"))))
                .isEmpty();
    }

    @Test
    void basicAuthenticationDoesNotRetryAnHttp401() {
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(401, error("User Not Authenticated", "Required to provide Auth information"))));

        assertThatThrownBy(() -> getIncident(client(Fixture.basic(base))))
                .isInstanceOfSatisfying(ServiceNowApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(401);
                    assertThat(e.getErrorCode()).isNull();
                    assertThat(e.getMessage()).doesNotContain(Fixture.PASSWORD);
                });
        assertThat(server.findAll(getRequestedFor(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))))
                .hasSize(1);
    }

    @Test
    void clientCredentialsRequestsATokenWithAFormAndUsesItAsBearer() {
        Fixture.stubToken(server);
        stubIncident();

        getIncident(client(Fixture.clientCredentials(base)));

        server.verify(postRequestedFor(urlPathEqualTo("/oauth_token.do"))
                .withHeader("Content-Type", equalTo("application/x-www-form-urlencoded"))
                .withRequestBody(containing("grant_type=client_credentials"))
                .withRequestBody(containing("client_id=" + Fixture.CLIENT_ID))
                .withRequestBody(containing("client_secret=" + Fixture.CLIENT_SECRET))
                .withRequestBody(notMatching(".*(username|password).*")));
        server.verify(getRequestedFor(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .withHeader("Authorization", equalTo("Bearer " + ACCESS_TOKEN)));
    }

    @Test
    void passwordGrantSendsTheUserAndPasswordFormEncoded() {
        Fixture.stubToken(server);
        stubIncident();
        ServiceNowInstanceConfig config = Fixture.oauthPassword(base);
        config.setPassword("p&ss=w rd+1");

        getIncident(client(config));

        server.verify(postRequestedFor(urlPathEqualTo("/oauth_token.do"))
                .withRequestBody(containing("grant_type=password"))
                .withRequestBody(containing("username=" + Fixture.USERNAME))
                .withRequestBody(containing("password=p%26ss%3Dw+rd%2B1"))
                .withRequestBody(containing("client_id=" + Fixture.CLIENT_ID)));
    }

    @Test
    void theTokenIsCachedUntilItExpiresThenRequestedAnew() {
        Fixture.stubToken(server);
        stubIncident();
        Fixture.MovableClock clock = new Fixture.MovableClock();
        ServiceNowClient client = Fixture.client(Fixture.clientCredentials(base), sleeper, clock);

        getIncident(client);
        getIncident(client);
        assertThat(server.findAll(postRequestedFor(urlPathEqualTo("/oauth_token.do"))))
                .hasSize(1);

        // expires_in is 1799 s: used for 90 %, so 26 minutes later; token-max-age is 25 minutes and shorter
        clock.advance(Duration.ofMinutes(26));
        getIncident(client);
        assertThat(server.findAll(postRequestedFor(urlPathEqualTo("/oauth_token.do"))))
                .hasSize(2);
    }

    @Test
    void aShortExpiresInShortensTheCachingBelowTokenMaxAge() {
        server.stubFor(post(urlPathEqualTo("/oauth_token.do"))
                .willReturn(json(
                        200,
                        "{\"access_token\":\"" + ACCESS_TOKEN + "\",\"token_type\":\"Bearer\",\"expires_in\":600}")));
        stubIncident();
        Fixture.MovableClock clock = new Fixture.MovableClock();
        ServiceNowClient client = Fixture.client(Fixture.clientCredentials(base), sleeper, clock);

        getIncident(client);
        clock.advance(Duration.ofMinutes(8)); // 90 % of 10 minutes are 9
        getIncident(client);
        assertThat(server.findAll(postRequestedFor(urlPathEqualTo("/oauth_token.do"))))
                .hasSize(1);
        clock.advance(Duration.ofMinutes(2));
        getIncident(client);
        assertThat(server.findAll(postRequestedFor(urlPathEqualTo("/oauth_token.do"))))
                .hasSize(2);
    }

    @Test
    void anHttp401RequestsOneNewTokenAndRepeatsTheCallOnce() {
        server.stubFor(post(urlPathEqualTo("/oauth_token.do"))
                .inScenario("token")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(200, "{\"access_token\":\"old-token\",\"token_type\":\"Bearer\",\"expires_in\":1799}"))
                .willSetStateTo("second"));
        server.stubFor(post(urlPathEqualTo("/oauth_token.do"))
                .inScenario("token")
                .whenScenarioStateIs("second")
                .willReturn(
                        json(200, "{\"access_token\":\"new-token\",\"token_type\":\"Bearer\",\"expires_in\":1799}")));
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .withHeader("Authorization", equalTo("Bearer old-token"))
                .willReturn(json(401, error("User Not Authenticated", "Required to provide Auth information"))));
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .withHeader("Authorization", equalTo("Bearer new-token"))
                .willReturn(json(200, "{\"result\":" + incident(INCIDENT, "INC1", "x") + "}")));

        assertThat(getIncident(client(Fixture.clientCredentials(base)))).containsEntry("status", 200);
        assertThat(server.findAll(postRequestedFor(urlPathEqualTo("/oauth_token.do"))))
                .hasSize(2);
    }

    @Test
    void aSecond401AfterTheNewTokenFailsInsteadOfLooping() {
        Fixture.stubToken(server);
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(json(401, error("User Not Authenticated", "x"))));

        assertThatThrownBy(() -> getIncident(client(Fixture.clientCredentials(base))))
                .isInstanceOfSatisfying(
                        ServiceNowApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(401));
        assertThat(server.findAll(getRequestedFor(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))))
                .hasSize(2);
    }

    @Test
    void aTokenErrorNamesTheCodeButNeverTheDescriptionOrASecret() {
        server.stubFor(post(urlPathEqualTo("/oauth_token.do"))
                .willReturn(json(
                        401,
                        "{\"error_description\":\"access_denied for client 4b7c1c1f0c5e4a2e8d1d6f7a9b2c3d4e\","
                                + "\"error\":\"server_error\"}")));

        assertThatThrownBy(() -> getIncident(client(Fixture.clientCredentials(base))))
                .isInstanceOf(ServiceNowException.class)
                .hasMessageContaining("HTTP 401 (server_error)")
                .hasMessageNotContaining("access_denied")
                .hasMessageNotContaining(Fixture.CLIENT_ID)
                .hasMessageNotContaining(Fixture.CLIENT_SECRET);
    }

    @Test
    void aTokenAnswerWithoutAccessTokenFails() {
        server.stubFor(post(urlPathEqualTo("/oauth_token.do")).willReturn(json(200, "{\"token_type\":\"Bearer\"}")));

        assertThatThrownBy(() -> getIncident(client(Fixture.clientCredentials(base))))
                .hasMessageContaining("answered without an access_token");
    }

    @Test
    void anHttp429IsRetriedAfterRetryAfterThenSucceeds() {
        Fixture.stubToken(server);
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .inScenario("rate")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "2")
                        .withHeader("Content-Type", "application/json")
                        .withBody(error("Too Many Requests", "Rate limit rule exceeded")))
                .willSetStateTo("ok"));
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .inScenario("rate")
                .whenScenarioStateIs("ok")
                .willReturn(json(200, "{\"result\":" + incident(INCIDENT, "INC1", "x") + "}")));

        assertThat(getIncident(client(Fixture.clientCredentials(base)))).containsEntry("status", 200);
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(2));
    }

    @Test
    void aRetryAfterLongerThanMaxRetryWaitFailsAtOnce() {
        Fixture.stubToken(server);
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "3600")));

        assertThatThrownBy(() -> getIncident(client(Fixture.clientCredentials(base))))
                .isInstanceOfSatisfying(ServiceNowApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(429);
                    assertThat(e.getMessage()).contains("more than max-retry-wait");
                });
        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void retriesAreBoundedByMaxRetries() {
        Fixture.stubToken(server);
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> getIncident(client(Fixture.clientCredentials(base))))
                .isInstanceOfSatisfying(ServiceNowApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(503);
                    assertThat(e.getMessage()).contains("still failing after 3 retries");
                });
        assertThat(server.findAll(getRequestedFor(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))))
                .hasSize(4);
        assertThat(sleeper.waits()).hasSize(3);
    }

    @Test
    void aCreateIsNotRetriedAfterAServerErrorUnlessConfigured() {
        Fixture.stubToken(server);
        server.stubFor(
                post(urlPathEqualTo(TABLE + "/incident")).willReturn(aResponse().withStatus(503)));
        Map<String, Object> create =
                params("operation", "create", "table", "incident", "record", Map.of("short_description", "x"));

        assertThatThrownBy(() -> client(Fixture.clientCredentials(base)).execute(create, true))
                .isInstanceOfSatisfying(
                        ServiceNowApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(503));
        assertThat(server.findAll(postRequestedFor(urlPathEqualTo(TABLE + "/incident"))))
                .hasSize(1);

        server.resetRequests();
        ServiceNowInstanceConfig retrying = Fixture.clientCredentials(base);
        retrying.setRetryUnsafeOperations(true);
        assertThatThrownBy(() -> client(retrying).execute(create, true)).isInstanceOf(ServiceNowApiException.class);
        assertThat(server.findAll(postRequestedFor(urlPathEqualTo(TABLE + "/incident"))))
                .hasSize(4);
    }

    @Test
    void anHttp429OfACreateIsRetriedBecauseNothingWasCreated() {
        Fixture.stubToken(server);
        server.stubFor(post(urlPathEqualTo(TABLE + "/incident"))
                .inScenario("create429")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429))
                .willSetStateTo("ok"));
        server.stubFor(post(urlPathEqualTo(TABLE + "/incident"))
                .inScenario("create429")
                .whenScenarioStateIs("ok")
                .willReturn(json(201, "{\"result\":" + incident(INCIDENT, "INC1", "x") + "}")));

        Map<String, Object> result = client(Fixture.clientCredentials(base))
                .execute(
                        params("operation", "create", "table", "incident", "record", Map.of("short_description", "x")),
                        true);

        assertThat(result).containsEntry("status", 201);
    }

    @Test
    void aRedirectIsNeverFollowedSoCredentialsStayOnTheConfiguredHost() {
        Fixture.stubToken(server);
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(aResponse().withStatus(302).withHeader("Location", "http://localhost:1/steal")));

        assertThatThrownBy(() -> getIncident(client(Fixture.clientCredentials(base))))
                .isInstanceOfSatisfying(
                        ServiceNowApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(302));
    }

    @Test
    void aStalledAnswerEndsAtTheRequestTimeout() {
        Fixture.stubToken(server);
        server.stubFor(get(urlPathEqualTo(TABLE + "/incident/" + INCIDENT))
                .willReturn(aResponse().withStatus(200).withFixedDelay(3000)));
        ServiceNowInstanceConfig config = Fixture.clientCredentials(base);
        config.setRequestTimeout(Duration.ofMillis(500));
        config.setMaxRetries(0);

        assertThatThrownBy(() -> getIncident(client(config)))
                .isInstanceOf(ServiceNowException.class)
                .hasMessageContaining("Cannot call");
    }

    @Test
    void anUnreachableHostFailsWithAnExplanationNotTheUrl() {
        ServiceNowInstanceConfig config = Fixture.basic("http://localhost:1");
        config.setMaxRetries(0);

        assertThatThrownBy(() -> getIncident(client(config)))
                .isInstanceOf(ServiceNowException.class)
                .hasMessageContaining("check the network, instance-url")
                .hasMessageNotContaining(Fixture.PASSWORD);
    }

    @Test
    void secretsDoNotAppearInTheConfigurationText() {
        assertThat(Fixture.oauthPassword(base).toString())
                .doesNotContain(Fixture.PASSWORD)
                .doesNotContain(Fixture.CLIENT_SECRET)
                .doesNotContain(Fixture.USERNAME);
    }
}
