/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.twilio.internal.TwilioAction;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Which failures may become BPMN errors. Authentication failures, Twilio throttling and server errors never can, by
 * status and by code; a 429 that is a business result (Verify's 60202) and the 4xx answers can.
 */
class BpmnErrorEligibilityTest {

    private static TwilioApiException failure(int status, Integer code) {
        return new TwilioApiException("failed", status, code, null, Duration.ZERO);
    }

    @ParameterizedTest(name = "HTTP {0} / code {1} selected by {2} -> {3}")
    @CsvSource(nullValues = "null", textBlock = """
            401, 20003,  20003,       null
            401, 20003,  BAD_REQUEST, null
            401, 99999,  99999,       null
            401, null,   BAD_REQUEST, null
            429, 20429,  20429,       null
            429, null,   BAD_REQUEST, null
            429, 60202,  60202,       TWILIO_60202
            429, 60203,  60203,       TWILIO_60203
            500, 20500,  20500,       null
            503, 20503,  20503,       null
            503, 21610,  21610,       null
            503, null,   NOT_FOUND,   null
            400, 21610,  21610,       TWILIO_21610
            400, 21211,  BAD_REQUEST, TWILIO_BAD_REQUEST
            400, 21211,  bad-request, TWILIO_BAD_REQUEST
            400, 21211,  21610,       null
            403, 63016,  FORBIDDEN,   TWILIO_FORBIDDEN
            404, 20404,  NOT_FOUND,   TWILIO_NOT_FOUND
            404, 20404,  20404,       TWILIO_20404
            409, null,   CONFLICT,    TWILIO_CONFLICT
            """)
    void table(int status, Integer code, String selector, String expected) {
        assertThat(failure(status, code).bpmnErrorCodeFor(selector)).isEqualTo(expected);
    }

    @Test
    void neverCodesAreExactlyAuthenticationThrottlingAndServerErrors() {
        assertThat(TwilioApiException.neverBpmnErrorCode(20003)).isTrue();
        assertThat(TwilioApiException.neverBpmnErrorCode(20429)).isTrue();
        assertThat(TwilioApiException.neverBpmnErrorCode(20500)).isTrue();
        assertThat(TwilioApiException.neverBpmnErrorCode(20599)).isTrue();
        assertThat(TwilioApiException.neverBpmnErrorCode(20404)).isFalse();
        assertThat(TwilioApiException.neverBpmnErrorCode(60202)).isFalse();
        assertThat(TwilioApiException.neverBpmnErrorCode(21610)).isFalse();
    }

    @Nested
    class ThroughTheAction {

        private TwilioAccountRegistry registry;

        @BeforeEach
        void setUp() {
            TwilioStub.reset();
            registry = new TwilioAccountRegistry(Map.of("main", TwilioStub.main()), null, d -> {});
        }

        private void send(String selector) {
            TwilioAction.SEND_MESSAGE.execute(
                    registry,
                    Map.of("to", TwilioStub.TO, "body", "x", "bpmnErrorOn", selector),
                    Set.of(),
                    true,
                    name -> null);
        }

        private static void stubSend(int status, String body) {
            TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                    .willReturn(aResponse().withStatus(status).withBody(body)));
        }

        @ParameterizedTest
        @CsvSource({"20003", "20429", "20500", "20503", "20599"})
        void aSelectorForAnAuthenticationThrottlingOrServerErrorCodeIsRefusedBeforeAnyRequest(String selector) {
            assertThatThrownBy(() -> send(selector))
                    .isInstanceOf(TwilioException.class)
                    .hasMessageContaining("can never become a BPMN error");
            assertThat(TwilioStub.SERVER.getAllServeEvents()).isEmpty();
        }

        @Test
        void aCodeSelectorForAnOtherwiseNeutralCodeDoesNotTurnAnAuthFailureIntoABpmnError() {
            stubSend(401, TwilioStub.errorJson(99999, "Authenticate", 401));
            assertThatThrownBy(() -> send("99999")).isInstanceOf(TwilioApiException.class);
        }

        @Test
        void aServerErrorStaysAnExceptionWhateverIsSelected() {
            stubSend(503, TwilioStub.errorJson(21610, "weird", 503));
            assertThatThrownBy(() -> send("21610,BAD_REQUEST")).isInstanceOf(TwilioApiException.class);
        }

        @Test
        void aBusinessResult429IsSelectable() {
            stubSend(429, TwilioStub.errorJson(60203, "Max send attempts reached", 429));
            assertThatThrownBy(() -> send("60203"))
                    .isInstanceOfSatisfying(
                            BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("TWILIO_60203"));
        }
    }
}
