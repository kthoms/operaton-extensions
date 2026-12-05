/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.cloudevents.core.builder.CloudEventBuilder;
import java.net.URI;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Redirects are not followed: they would carry the bearer token to another host. */
class CloudEventSenderRedirectTest {

    static final WireMockServer RECEIVER =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());
    static final WireMockServer OTHER_HOST =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());

    @BeforeAll
    static void start() {
        RECEIVER.start();
        OTHER_HOST.start();
    }

    @AfterAll
    static void stop() {
        RECEIVER.stop();
        OTHER_HOST.stop();
    }

    @BeforeEach
    void reset() {
        RECEIVER.resetAll();
        OTHER_HOST.resetAll();
    }

    @Test
    void aRedirectIsAFailureAndTheTokenNeverReachesTheOtherHost() {
        for (int status : new int[] {301, 302, 303, 307, 308}) {
            RECEIVER.resetAll();
            OTHER_HOST.resetAll();
            RECEIVER.stubFor(post(urlEqualTo("/events"))
                    .willReturn(aResponse()
                            .withStatus(status)
                            .withHeader("Location", "http://localhost:" + OTHER_HOST.port() + "/stolen")));
            OTHER_HOST.stubFor(
                    post(urlEqualTo("/stolen")).willReturn(aResponse().withStatus(202)));
            CloudEventSender sender = new CloudEventSender(CloudEventTarget.builder("redirecting")
                    .url("http://localhost:" + RECEIVER.port() + "/events")
                    .bearerToken("s3cret-token")
                    .build());

            assertThatThrownBy(() -> sender.send(
                            CloudEventBuilder.v1()
                                    .withId("r-1")
                                    .withType("com.acme.redirect")
                                    .withSource(URI.create("/s"))
                                    .build(),
                            EncodingMode.BINARY))
                    .as("HTTP %d", status)
                    .isInstanceOfSatisfying(CloudEventDeliveryException.class, e -> {
                        assertThat(e.status()).isEqualTo(status);
                        assertThat(e.attempts()).isEqualTo(1);
                    });

            assertThat(RECEIVER.findAll(postRequestedFor(urlEqualTo("/events"))))
                    .as("HTTP %d: no retry, redirects are not retryable", status)
                    .hasSize(1);
            assertThat(OTHER_HOST.findAll(anyRequestedFor(urlEqualTo("/stolen"))))
                    .as("HTTP %d: nothing was followed", status)
                    .isEmpty();
        }
    }
}
