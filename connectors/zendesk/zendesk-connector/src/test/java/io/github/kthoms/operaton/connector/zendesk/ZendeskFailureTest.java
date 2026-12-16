/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.delegate.BpmnError;

/** The error model: what reaches the engine, what a message may contain, rate limits, redirects and size bounds. */
class ZendeskFailureTest extends WireMockSupport {

    private static final String TICKET = "/api/v2/tickets/7.json";

    private final ZendeskInstanceRegistry registry = new ZendeskInstanceRegistry(TestInstances.all(), "token");

    private Map<String, Object> fetch(Object... keysAndValues) {
        return ZendeskAction.GET_TICKET.execute(registry, ZendeskActionTest.params(keysAndValues), true);
    }

    @Test
    void aNotFoundTicketIsAnExceptionWithStatusAndErrorCodeButNoFreeText() {
        WIREMOCK.stubFor(
                get(urlEqualTo(TICKET))
                        .willReturn(
                                aResponse()
                                        .withStatus(404)
                                        .withBody(
                                                "{\"error\":\"RecordNotFound\",\"description\":\"Not found: secret@customer.example\"}")));

        assertThatThrownBy(() -> fetch("ticketId", "7")).isInstanceOfSatisfying(ZendeskApiException.class, e -> {
            assertThat(e.getHttpStatus()).isEqualTo(404);
            assertThat(e.getErrorCode()).isEqualTo("RecordNotFound");
            assertThat(e.errorKind()).isEqualTo("NOT_FOUND");
            assertThat(e.bpmnErrorCode()).isEqualTo("ZENDESK_NOT_FOUND");
            assertThat(e.getMessage())
                    .isEqualTo("Zendesk instance 'token': GET ticket 7 failed with HTTP 404 (error: RecordNotFound)")
                    .doesNotContain("secret@customer.example");
        });
    }

    @Test
    void aValidationFailureNamesTheRejectedFieldsButNeverTheirMessages() {
        WIREMOCK.stubFor(post("/api/v2/tickets.json")
                .willReturn(aResponse()
                        .withStatus(422)
                        .withBody("{\"error\":\"RecordInvalid\",\"description\":\"Record validation errors\","
                                + "\"details\":{\"requester\":[{\"description\":\"Requester: customer@example.test is"
                                + " blocked\",\"error\":\"InvalidValue\"}],\"not an id!\":[]}}")));

        assertThatThrownBy(() -> ZendeskAction.CREATE_TICKET.execute(
                        registry, ZendeskActionTest.params("subject", "S", "comment", "C"), true))
                .isInstanceOfSatisfying(ZendeskApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(422);
                    assertThat(e.getRejectedFields()).containsExactly("requester");
                    assertThat(e.errorKind()).isEqualTo("UNPROCESSABLE");
                    assertThat(e.getMessage())
                            .isEqualTo("Zendesk instance 'token': POST ticket failed with HTTP 422"
                                    + " (error: RecordInvalid) (rejected fields: requester)");
                });
    }

    @ParameterizedTest
    @CsvSource({"400, BAD_REQUEST", "403, FORBIDDEN", "404, NOT_FOUND", "409, CONFLICT", "422, UNPROCESSABLE"})
    void aSelectedFailureBecomesABpmnErrorWithTheDocumentedCode(int status, String kind) {
        WIREMOCK.stubFor(get(urlEqualTo(TICKET)).willReturn(aResponse().withStatus(status)));

        assertThatThrownBy(() -> fetch("ticketId", "7", "bpmnErrorOn", "not_found, " + kind.toLowerCase()))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("ZENDESK_" + kind);
                    assertThat(e.getMessage())
                            .isEqualTo("Zendesk instance 'token': GET ticket 7 failed with HTTP " + status);
                })
                .hasCauseInstanceOf(ZendeskApiException.class);
    }

    @Test
    void aFailureThatIsNotSelectedStaysAnException() {
        WIREMOCK.stubFor(get(urlEqualTo(TICKET)).willReturn(aResponse().withStatus(403)));

        assertThatThrownBy(() -> fetch("ticketId", "7", "bpmnErrorOn", List.of("NOT_FOUND")))
                .isInstanceOf(ZendeskApiException.class)
                .hasMessage("Zendesk instance 'token': GET ticket 7 failed with HTTP 403");
    }

    @ParameterizedTest
    @CsvSource({"401", "500", "502", "503"})
    void authenticationAndServerFailuresNeverBecomeBpmnErrorsAndAreNotRetriedInsideTheCall(int status) {
        WIREMOCK.stubFor(get(urlEqualTo(TICKET)).willReturn(aResponse().withStatus(status)));

        assertThatThrownBy(() ->
                        fetch("ticketId", "7", "bpmnErrorOn", "BAD_REQUEST,FORBIDDEN,NOT_FOUND,CONFLICT,UNPROCESSABLE"))
                .isInstanceOfSatisfying(ZendeskApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(status);
                    assertThat(e.errorKind()).isNull();
                    assertThat(e.bpmnErrorCode()).isNull();
                });
        WIREMOCK.verify(1, getRequestedFor(urlEqualTo(TICKET)));
    }

    @Test
    void anUnknownBpmnErrorOnValueFailsBeforeTheCall() {
        assertThatThrownBy(() -> fetch("ticketId", "7", "bpmnErrorOn", "UNAUTHORIZED"))
                .isInstanceOf(ZendeskException.class)
                .hasMessage("zendesk-get-ticket: parameter 'bpmnErrorOn' has an unknown value; allowed: [BAD_REQUEST,"
                        + " CONFLICT, FORBIDDEN, NOT_FOUND, UNPROCESSABLE]");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void messagesNeverContainTheCredentials() {
        WIREMOCK.stubFor(get(urlEqualTo(TICKET))
                .willReturn(aResponse().withStatus(401).withBody("{\"error\":\"Couldn't authenticate you\"}")));

        assertThatThrownBy(() -> fetch("ticketId", "7"))
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain(TestInstances.API_TOKEN)
                        .doesNotContain(TestInstances.EMAIL)
                        .doesNotContain(TestInstances.BASIC)
                        .doesNotContain("authenticate")); // the free text of the answer is not taken over
    }

    // --- rate limits -----------------------------------------------------------------------------

    @Test
    void anHttp429IsRetriedAfterTheRetryAfterWaitAndThenSucceeds() {
        WIREMOCK.stubFor(get(urlEqualTo(TICKET))
                .inScenario("limit")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "0"))
                .willSetStateTo("ok"));
        WIREMOCK.stubFor(get(urlEqualTo(TICKET))
                .inScenario("limit")
                .whenScenarioStateIs("ok")
                .willReturn(okJson("{\"ticket\":{\"id\":7,\"status\":\"open\"}}")));

        Map<String, Object> result = fetch("ticketId", "7", "instance", "limited");

        assertThat(result).containsEntry("status", "open");
        WIREMOCK.verify(2, getRequestedFor(urlEqualTo(TICKET)));
    }

    @Test
    void aPersistentRateLimitEndsInARateLimitedExceptionAfterMaxRetries() {
        WIREMOCK.stubFor(
                get(urlEqualTo(TICKET)).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "0")));

        assertThatThrownBy(() -> fetch("ticketId", "7", "instance", "limited", "bpmnErrorOn", "BAD_REQUEST,FORBIDDEN"))
                .isInstanceOfSatisfying(ZendeskRateLimitedException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(429);
                    assertThat(e.errorKind()).isNull();
                })
                .hasMessage("Zendesk instance 'limited': GET ticket 7 is still rate limited (HTTP 429) after 1 retry");
        WIREMOCK.verify(2, getRequestedFor(urlEqualTo(TICKET)));
    }

    @Test
    void aRetryAfterAboveMaxRetryWaitFailsAtOnceWithoutWaiting() {
        WIREMOCK.stubFor(
                get(urlEqualTo(TICKET)).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "120")));

        assertThatThrownBy(() -> fetch("ticketId", "7", "instance", "limited"))
                .isInstanceOfSatisfying(
                        ZendeskRateLimitedException.class,
                        e -> assertThat(e.getRetryAfter()).isEqualTo(java.time.Duration.ofSeconds(120)))
                .hasMessageContaining("asks to wait PT2M, more than max-retry-wait PT2S");
        WIREMOCK.verify(1, getRequestedFor(urlEqualTo(TICKET)));
    }

    @Test
    void aWriteThatWasRateLimitedIsRetriedBecauseZendeskDidNotProcessIt() {
        WIREMOCK.stubFor(post("/api/v2/tickets.json")
                .inScenario("limit-post")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "0"))
                .willSetStateTo("ok"));
        WIREMOCK.stubFor(post("/api/v2/tickets.json")
                .inScenario("limit-post")
                .whenScenarioStateIs("ok")
                .willReturn(okJson("{\"ticket\":{\"id\":9}}").withStatus(201)));

        Map<String, Object> result = ZendeskAction.CREATE_TICKET.execute(
                registry, ZendeskActionTest.params("instance", "limited", "subject", "S", "comment", "C"), true);

        assertThat(result).containsEntry("ticketId", 9L);
        WIREMOCK.verify(2, postRequestedFor(urlEqualTo("/api/v2/tickets.json")));
    }

    // --- transport -------------------------------------------------------------------------------

    @Test
    void aRedirectIsAFailureAndIsNeverFollowed() {
        WIREMOCK.stubFor(get(urlEqualTo(TICKET))
                .willReturn(aResponse().withStatus(302).withHeader("Location", TestInstances.base() + "/elsewhere")));
        WIREMOCK.stubFor(get(urlEqualTo("/elsewhere")).willReturn(okJson("{\"ticket\":{\"id\":7}}")));

        assertThatThrownBy(() -> fetch("ticketId", "7"))
                .isInstanceOfSatisfying(
                        ZendeskApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(302));
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/elsewhere")));
    }

    @Test
    void anAnswerThatIsNotJsonFailsLoudly() {
        WIREMOCK.stubFor(
                get(urlEqualTo(TICKET)).willReturn(aResponse().withStatus(200).withBody("<html>proxy</html>")));

        assertThatThrownBy(() -> fetch("ticketId", "7"))
                .isInstanceOf(ZendeskException.class)
                .hasMessageContaining("the answer for ticket 7 (HTTP 200) is not a JSON object");
    }

    @Test
    void anAnswerWithoutABodyFailsLoudlyWhereAnObjectIsExpected() {
        WIREMOCK.stubFor(get(urlEqualTo(TICKET)).willReturn(aResponse().withStatus(204)));

        assertThatThrownBy(() -> fetch("ticketId", "7"))
                .isInstanceOf(ZendeskException.class)
                .hasMessageContaining("has no body, but a JSON object was expected");
    }

    @Test
    void aNonJsonErrorAnswerStillReportsTheStatus() {
        WIREMOCK.stubFor(
                get(urlEqualTo(TICKET)).willReturn(aResponse().withStatus(502).withBody("<html>bad gateway</html>")));

        assertThatThrownBy(() -> fetch("ticketId", "7"))
                .isInstanceOf(ZendeskApiException.class)
                .hasMessage("Zendesk instance 'token': GET ticket 7 failed with HTTP 502");
    }

    @Test
    void anAnswerLargerThanTheBodyCapFailsTheCallInsteadOfBeingReadWhole() {
        String padding = "x".repeat(8 * 1024 * 1024 + 1024);
        WIREMOCK.stubFor(get(urlEqualTo(TICKET))
                .willReturn(okJson("{\"ticket\":{\"id\":7,\"description\":\"" + padding + "\"}}")));

        assertThatThrownBy(() -> fetch("ticketId", "7"))
                .isInstanceOf(ZendeskException.class)
                .hasMessage("Zendesk instance 'token': GET ticket 7 answered with more than 8388608 bytes;"
                        + " narrow the request (fewer fields or results)");
    }

    @Test
    void anAnswerNestedBeyondTheJsonDepthLimitFailsWithAnExceptionNotAStackOverflow() {
        String deep = "[".repeat(200) + "]".repeat(200);
        WIREMOCK.stubFor(get(urlEqualTo(TICKET)).willReturn(okJson("{\"ticket\":" + deep + "}")));

        assertThatThrownBy(() -> fetch("ticketId", "7"))
                .isInstanceOf(ZendeskException.class)
                .hasMessageContaining("is not a JSON object")
                .hasRootCauseInstanceOf(ZendeskException.class);
    }

    @Test
    void aServerThatIsNotThereFailsWithAnExplanationAndNoCredentials() {
        ZendeskInstanceConfig config = TestInstances.token();
        config.setBaseUrl("http://localhost:1");
        ZendeskClient client = new ZendeskClient("gone", config);

        assertThatThrownBy(() -> client.get("ticket 7", "/tickets/7.json", Map.of()))
                .isInstanceOf(ZendeskException.class)
                .hasMessageStartingWith("Cannot call Zendesk instance 'gone': GET ticket 7: ")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(TestInstances.API_TOKEN));
    }
}
