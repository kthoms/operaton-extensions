/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5), adapted
// for stripe-billing
package io.github.kthoms.operaton.connector.stripebilling;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.notMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The HTTP behaviour of {@link StripeClient} against a WireMock server: headers, encoding, errors, retries. */
class StripeClientTest {

    private static final String KEY = "sk_test_clienttest1";
    private static final String CARD_DECLINED = """
            {"error":{"type":"card_error","code":"card_declined","decline_code":"insufficient_funds",
             "param":"payment_method","message":"Your card was declined. Contact Jane Doe <jane@example.com>."}}""";

    private static WireMockServer server;
    private final List<Duration> sleeps = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void start() {
        server = TestSupport.startServer();
        server.start();
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void reset() {
        server.resetAll();
        sleeps.clear();
    }

    private StripeClient client(java.util.function.Consumer<StripeAccountConfig> change) {
        StripeAccountConfig config = new StripeAccountConfig();
        config.setApiKey(KEY);
        config.setBaseUrl("http://127.0.0.1:" + server.port());
        config.setRetryDelay(Duration.ofMillis(10));
        config.setMaxRetryWait(Duration.ofSeconds(2));
        config.setRequestTimeout(Duration.ofSeconds(5));
        change.accept(config);
        config.validate("shop");
        return new StripeClient("shop", config, sleeps::add);
    }

    private StripeClient client() {
        return client(c -> {});
    }

    private static List<Map.Entry<String, String>> form(String... namesAndValues) {
        List<Map.Entry<String, String>> form = new ArrayList<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            form.add(Map.entry(namesAndValues[i], namesAndValues[i + 1]));
        }
        return form;
    }

    @Test
    void aPostSendsTheFormTheKeyAndTheConfiguredHeaders() {
        server.stubFor(post("/v1/customers")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Request-Id", "req_abc123")
                        .withBody("{\"id\":\"cus_1\",\"object\":\"customer\"}")));

        StripeReply reply = client(c -> {
                    c.setApiVersion("2025-06-30.basil");
                    c.setStripeAccount("acct_1Abc23");
                })
                .call(
                        "stripe-customer-create",
                        "POST",
                        "/v1/customers",
                        form("email", "a+b@example.com", "metadata[order]", "4 2 ü"),
                        "idem-1");

        server.verify(postRequestedFor(urlEqualTo("/v1/customers"))
                .withHeader("Authorization", equalTo("Bearer " + KEY))
                .withHeader("Idempotency-Key", equalTo("idem-1"))
                .withHeader("Stripe-Version", equalTo("2025-06-30.basil"))
                .withHeader("Stripe-Account", equalTo("acct_1Abc23"))
                .withHeader("Content-Type", equalTo("application/x-www-form-urlencoded"))
                .withRequestBody(equalTo("email=a%2Bb%40example.com&metadata%5Border%5D=4+2+%C3%BC")));
        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body()).containsEntry("id", "cus_1");
        assertThat(reply.json()).isEqualTo("{\"id\":\"cus_1\",\"object\":\"customer\"}");
        assertThat(reply.requestId()).isEqualTo("req_abc123");
        assertThat(reply.idempotentReplayed()).isFalse();
    }

    @Test
    void changingTheCallersConfigAfterConstructionDoesNotRedirectTheKeyOrBypassValidation() {
        server.stubFor(post("/v1/customers").willReturn(aResponse().withBody("{}")));
        StripeAccountConfig config = new StripeAccountConfig();
        config.setApiKey(KEY);
        config.setBaseUrl("http://127.0.0.1:" + server.port());
        StripeAccountRegistry registry = new StripeAccountRegistry(Map.of("shop", config), null, 2000, sleeps::add);

        // a property refresh or setter call on the validated bean: an unchecked URL and another key
        config.setBaseUrl("http://attacker.example.test");
        config.setApiKey("sk_test_other12345");
        config.setMaxRetries(0);

        registry.account("shop").call("op", "POST", "/v1/customers", form(), "k");

        server.verify(
                postRequestedFor(urlEqualTo("/v1/customers")).withHeader("Authorization", equalTo("Bearer " + KEY)));
        assertThat(registry.account("shop").config().getMaxRetries()).isEqualTo(2);
        assertThat(registry.account("shop").config()).isNotSameAs(config);
    }

    @Test
    void theOptionalHeadersAreOmittedWhenNotConfigured() {
        server.stubFor(post("/v1/customers").willReturn(aResponse().withBody("{}")));

        client().call("op", "POST", "/v1/customers", form(), "k");

        server.verify(postRequestedFor(urlEqualTo("/v1/customers"))
                .withHeader("Stripe-Version", notMatching(".*"))
                .withHeader("Stripe-Account", notMatching(".*")));
    }

    @Test
    void aGetPutsTheFormInTheQueryAndSendsNoIdempotencyKey() {
        server.stubFor(get(urlPathEqualTo("/v1/customers/cus_1"))
                .willReturn(aResponse().withBody("{\"id\":\"cus_1\"}")));

        client().call("op", "GET", "/v1/customers/cus_1", form("expand[0]", "subscriptions"), null);

        server.verify(getRequestedFor(urlEqualTo("/v1/customers/cus_1?expand%5B0%5D=subscriptions"))
                .withHeader("Idempotency-Key", notMatching(".*")));
    }

    @Test
    void anAnswerNestedSixtyFourLevelsParsesAndSixtyFiveIsRefusedNamingTheDepth() {
        server.stubFor(post("/v1/customers")
                .inScenario("depth")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withBody(nested(64))));
        assertThat(client().call("op", "POST", "/v1/customers", form(), "k").body())
                .containsKey("a");

        server.stubFor(post("/v1/customers")
                .inScenario("depth")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withBody(nested(65))));
        assertThatThrownBy(() -> client().call("op", "POST", "/v1/customers", form(), "k2"))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    /** An object whose innermost container sits at nesting depth {@code depth} (the top object is depth 0). */
    private static String nested(int depth) {
        return "{\"a\":".repeat(depth) + "{}" + "}".repeat(depth);
    }

    @Test
    void aPostWithoutAnIdempotencyKeyIsRefusedBeforeAnyRequest() {
        assertThatThrownBy(() -> client().call("op", "POST", "/v1/customers", form(), " "))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("needs an idempotency key");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void reportsAnIdempotentReplay() {
        server.stubFor(post("/v1/customers")
                .willReturn(
                        aResponse().withHeader("Idempotent-Replayed", "true").withBody("{\"id\":\"cus_1\"}")));

        assertThat(client().call("op", "POST", "/v1/customers", form(), "k").idempotentReplayed())
                .isTrue();
    }

    @Test
    void aDeleteCarriesItsParametersInTheQueryAndNoKey() {
        server.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_1"))
                .willReturn(aResponse().withBody("{\"id\":\"sub_1\",\"status\":\"canceled\"}")));

        StripeReply reply = client().call(
                        "stripe-billing-subscription-cancel",
                        "DELETE",
                        "/v1/subscriptions/sub_1",
                        form("invoice_now", "true", "prorate", "false"),
                        null);

        assertThat(reply.body()).containsEntry("status", "canceled");
        server.verify(deleteRequestedFor(urlEqualTo("/v1/subscriptions/sub_1?invoice_now=true&prorate=false"))
                .withoutHeader("Idempotency-Key")
                .withHeader("Authorization", equalTo("Bearer " + KEY)));
    }

    @Test
    void aDeleteIsRetriedOnAServerErrorAndFailsWithTheStatusWhenTheyRunOut() {
        server.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_2"))
                .willReturn(aResponse().withStatus(500).withBody("{\"error\":{\"type\":\"api_error\"}}")));

        assertThatThrownBy(() -> client().call("op", "DELETE", "/v1/subscriptions/sub_2", form(), null))
                .isInstanceOfSatisfying(
                        StripeApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(500));
        assertThat(server.findAll(deleteRequestedFor(urlPathEqualTo("/v1/subscriptions/sub_2"))))
                .hasSize(3);
    }

    @Test
    void anUnsupportedMethodIsRefused() {
        assertThatThrownBy(() -> client().call("op", "PUT", "/v1/x", form(), "k"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsupported HTTP method PUT");
    }

    @Test
    void aFailureCarriesOnlyIdentifiersNeverStripesFreeText() {
        server.stubFor(post("/v1/payment_intents")
                .willReturn(aResponse()
                        .withStatus(402)
                        .withHeader("Request-Id", "req_402")
                        .withBody(CARD_DECLINED)));

        assertThatThrownBy(() ->
                        client().call("stripe-payment-intent-create", "POST", "/v1/payment_intents", form(), "key-7"))
                .isInstanceOfSatisfying(StripeApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(402);
                    assertThat(e.getType()).isEqualTo("card_error");
                    assertThat(e.getCode()).isEqualTo("card_declined");
                    assertThat(e.getDeclineCode()).isEqualTo("insufficient_funds");
                    assertThat(e.getParam()).isEqualTo("payment_method");
                    assertThat(e.getRequestId()).isEqualTo("req_402");
                    assertThat(e.errorKind()).isEqualTo("CARD_ERROR");
                    assertThat(e.bpmnErrorCode()).isEqualTo("STRIPE_CARD_ERROR");
                    assertThat(e.getMessage())
                            .isEqualTo(
                                    "Stripe rejected stripe-payment-intent-create on Stripe account 'shop': HTTP 402,"
                                            + " type card_error, code card_declined, decline_code insufficient_funds,"
                                            + " param payment_method, request req_402, idempotency key key-7")
                            .doesNotContain("Jane")
                            .doesNotContain("jane@example.com")
                            .doesNotContain(KEY);
                });
        server.verify(1, postRequestedFor(urlEqualTo("/v1/payment_intents")));
    }

    @Test
    void anErrorBodyThatIsNoStripeErrorStillFailsWithTheStatus() {
        server.stubFor(
                get("/v1/charges/ch_1").willReturn(aResponse().withStatus(404).withBody("<html>nope</html>")));

        assertThatThrownBy(() -> client().call("op", "GET", "/v1/charges/ch_1", form(), null))
                .isInstanceOfSatisfying(StripeApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(404);
                    assertThat(e.getType()).isNull();
                    assertThat(e.getCode()).isNull();
                    assertThat(e.errorKind()).isEqualTo("NOT_FOUND");
                    assertThat(e.getMessage()).endsWith("HTTP 404");
                });
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "null",
            value = {
                "402,card_error,CARD_ERROR",
                "400,invalid_request_error,INVALID_REQUEST",
                "404,invalid_request_error,NOT_FOUND",
                "409,invalid_request_error,null",
                "400,idempotency_error,null",
                "400,null,null",
                "401,authentication_error,null",
                "403,invalid_request_error,null",
                "429,rate_limit_error,null",
                "500,api_error,null"
            })
    void mapsTheFailureToABpmnErrorKind(int status, String type, String kind) {
        StripeApiException e = new StripeApiException("m", status, type, null, null, null, null, null);
        assertThat(e.errorKind()).isEqualTo(kind);
        assertThat(e.bpmnErrorCode()).isEqualTo(kind == null ? null : "STRIPE_" + kind);
    }

    @Test
    void retriesAServerErrorWithTheSameIdempotencyKeyAndBacksOffExponentially() {
        server.stubFor(post("/v1/refunds")
                .inScenario("flaky")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(500).withBody("{\"error\":{\"type\":\"api_error\"}}"))
                .willSetStateTo("second"));
        server.stubFor(post("/v1/refunds")
                .inScenario("flaky")
                .whenScenarioStateIs("second")
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("third"));
        server.stubFor(post("/v1/refunds")
                .inScenario("flaky")
                .whenScenarioStateIs("third")
                .willReturn(aResponse().withBody("{\"id\":\"re_1\"}")));

        StripeReply reply = client().call("op", "POST", "/v1/refunds", form("charge", "ch_1"), "refund-key");

        assertThat(reply.body()).containsEntry("id", "re_1");
        List<LoggedRequest> requests = server.findAll(postRequestedFor(urlEqualTo("/v1/refunds")));
        assertThat(requests).hasSize(3);
        assertThat(requests)
                .allSatisfy(r -> assertThat(r.getHeader("Idempotency-Key")).isEqualTo("refund-key"));
        assertThat(sleeps).containsExactly(Duration.ofMillis(10), Duration.ofMillis(20));
    }

    @ParameterizedTest
    @CsvSource({
        "429,true",
        "409,true",
        "500,true",
        "502,true",
        "503,true",
        "504,true",
        "400,false",
        "401,false",
        "402,false",
        "403,false",
        "404,false",
        "408,false",
        "501,false",
        "505,false"
    })
    void retriesExactlyTheTransientStatuses(int status, boolean retried) {
        server.stubFor(
                post("/v1/refunds").willReturn(aResponse().withStatus(status).withBody("{\"error\":{}}")));

        assertThatThrownBy(() -> client(c -> c.setMaxRetries(2)).call("op", "POST", "/v1/refunds", form(), "k"))
                .isInstanceOfSatisfying(
                        StripeApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(status));
        assertThat(server.findAll(postRequestedFor(urlEqualTo("/v1/refunds")))).hasSize(retried ? 3 : 1);
    }

    @Test
    void givesUpAfterMaxRetriesAndReportsTheLastFailure() {
        server.stubFor(post("/v1/refunds").willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> client(c -> c.setMaxRetries(2)).call("op", "POST", "/v1/refunds", form(), "k"))
                .isInstanceOfSatisfying(
                        StripeApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(503));
        server.verify(3, postRequestedFor(urlEqualTo("/v1/refunds")));
    }

    @Test
    void maxRetriesZeroSendsExactlyOneRequest() {
        server.stubFor(post("/v1/refunds").willReturn(aResponse().withStatus(429)));

        assertThatThrownBy(() -> client(c -> c.setMaxRetries(0)).call("op", "POST", "/v1/refunds", form(), "k"))
                .isInstanceOf(StripeApiException.class);
        server.verify(1, postRequestedFor(urlEqualTo("/v1/refunds")));
        assertThat(sleeps).isEmpty();
    }

    @Test
    void waitsAsLongAsRetryAfterAsksAndStopsWhenItAsksForMoreThanMaxRetryWait() {
        server.stubFor(post("/v1/refunds")
                .inScenario("throttle")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1"))
                .willSetStateTo("ok"));
        server.stubFor(post("/v1/refunds")
                .inScenario("throttle")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse().withBody("{\"id\":\"re_1\"}")));

        assertThat(client().call("op", "POST", "/v1/refunds", form(), "k").body())
                .containsEntry("id", "re_1");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(1));

        server.resetAll();
        sleeps.clear();
        server.stubFor(
                post("/v1/refunds").willReturn(aResponse().withStatus(429).withHeader("Retry-After", "60")));
        assertThatThrownBy(() -> client().call("op", "POST", "/v1/refunds", form(), "k"))
                .isInstanceOfSatisfying(StripeApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(429);
                    assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(60));
                });
        server.verify(1, postRequestedFor(urlEqualTo("/v1/refunds")));
        assertThat(sleeps).isEmpty();
    }

    @ParameterizedTest(name = "Retry-After {0}s with max-retry-wait 5s: waited out {1}")
    @CsvSource({"4, true", "5, true", "6, false", "60, false"})
    void aWaitAtMaxRetryWaitIsServedAndOneSecondAboveFailsAtOnce(int retryAfter, boolean waitedOut) {
        server.stubFor(post("/v1/refunds")
                .inScenario("boundary")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", Integer.toString(retryAfter)))
                .willSetStateTo("ok"));
        server.stubFor(post("/v1/refunds")
                .inScenario("boundary")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse().withBody("{\"id\":\"re_1\"}")));
        java.util.function.Consumer<StripeAccountConfig> change = c -> c.setMaxRetryWait(Duration.ofSeconds(5));

        if (waitedOut) {
            assertThat(client(change)
                            .call("op", "POST", "/v1/refunds", form(), "k")
                            .body())
                    .containsEntry("id", "re_1");
            assertThat(sleeps).containsExactly(Duration.ofSeconds(retryAfter));
        } else {
            assertThatThrownBy(() -> client(change).call("op", "POST", "/v1/refunds", form(), "k"))
                    .isInstanceOfSatisfying(
                            StripeApiException.class,
                            e -> assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(retryAfter)));
            assertThat(sleeps).isEmpty();
            server.verify(1, postRequestedFor(urlEqualTo("/v1/refunds")));
        }
    }

    @ParameterizedTest(name = "max-call-duration {0}s, request-timeout 5s, Retry-After 6s: {1} wait(s)")
    @CsvSource({"5, 0", "10, 0", "13, 1", "16, 1", "19, 2"})
    void aRetryStartsOnlyWhenItCanFinishInsideMaxCallDuration(int maxCallSeconds, int expectedWaits) {
        server.stubFor(
                post("/v1/refunds").willReturn(aResponse().withStatus(429).withHeader("Retry-After", "6")));
        java.util.function.Consumer<StripeAccountConfig> change = c -> {
            c.setMaxRetryWait(Duration.ofSeconds(30));
            c.setMaxRetries(10);
            c.setMaxCallDuration(Duration.ofSeconds(maxCallSeconds));
        };

        assertThatThrownBy(() -> client(change).call("op", "POST", "/v1/refunds", form(), "k"))
                .isInstanceOf(StripeApiException.class);

        // each retry adds 6s of waiting and needs one more request-timeout (5s) to be able to finish; the real time of
        // the attempts (a few ms) is why the limits sit two seconds above the sums 11, 17
        assertThat(sleeps).hasSize(expectedWaits).allMatch(wait -> wait.equals(Duration.ofSeconds(6)));
        server.verify(expectedWaits + 1, postRequestedFor(urlEqualTo("/v1/refunds")));
    }

    @Test
    void stripeShouldRetryOverridesTheStatusBasedDecision() {
        server.stubFor(
                post("/v1/a").willReturn(aResponse().withStatus(500).withHeader("Stripe-Should-Retry", "false")));
        assertThatThrownBy(() -> client().call("op", "POST", "/v1/a", form(), "k"))
                .isInstanceOf(StripeApiException.class);
        server.verify(1, postRequestedFor(urlEqualTo("/v1/a")));

        server.stubFor(post("/v1/b").willReturn(aResponse().withStatus(400).withHeader("Stripe-Should-Retry", "true")));
        assertThatThrownBy(() -> client().call("op", "POST", "/v1/b", form(), "k"))
                .isInstanceOf(StripeApiException.class);
        server.verify(3, postRequestedFor(urlEqualTo("/v1/b")));
    }

    @Test
    void aClientErrorIsNeverRetried() {
        server.stubFor(post("/v1/c").willReturn(aResponse().withStatus(400).withBody(CARD_DECLINED)));

        assertThatThrownBy(() -> client().call("op", "POST", "/v1/c", form(), "k"))
                .isInstanceOf(StripeApiException.class);
        server.verify(1, postRequestedFor(urlEqualTo("/v1/c")));
    }

    @Test
    void retriesAnInterruptedConnectionWithTheSameKey() {
        server.stubFor(post("/v1/d")
                .inScenario("reset")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER))
                .willSetStateTo("ok"));
        server.stubFor(post("/v1/d")
                .inScenario("reset")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse().withBody("{\"id\":\"x_1\"}")));

        assertThat(client().call("op", "POST", "/v1/d", form(), "same-key").body())
                .containsEntry("id", "x_1");
        assertThat(server.findAll(postRequestedFor(urlEqualTo("/v1/d"))))
                .hasSize(2)
                .allSatisfy(r -> assertThat(r.getHeader("Idempotency-Key")).isEqualTo("same-key"));
    }

    @Test
    void anUnreachableServerFailsWithTheCauseAfterTheRetries() {
        StripeClient client = client(c -> c.setBaseUrl("http://localhost:1"));

        assertThatThrownBy(() -> client.call("op", "GET", "/v1/customers/cus_1", form(), null))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("Cannot call Stripe for op on Stripe account 'shop'")
                .hasMessageNotContaining(KEY)
                .hasCauseInstanceOf(java.io.IOException.class);
        assertThat(sleeps).hasSize(2);
    }

    @Test
    void aBodyAboveTheCapFailsTheCall() {
        server.stubFor(
                get("/v1/charges/ch_big").willReturn(aResponse().withBody("{\"x\":\"" + "a".repeat(200) + "\"}")));

        assertThatThrownBy(() ->
                        client(c -> c.setMaxResponseBytes(100)).call("op", "GET", "/v1/charges/ch_big", form(), null))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("larger than the allowed 100 bytes");
    }

    @Test
    void aSuccessThatIsNoJsonObjectFailsLoudly() {
        server.stubFor(get("/v1/charges/ch_1").willReturn(aResponse().withBody("[1,2]")));
        server.stubFor(get("/v1/charges/ch_2").willReturn(aResponse().withBody("OK")));

        assertThatThrownBy(() -> client().call("op", "GET", "/v1/charges/ch_1", form(), null))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("no JSON object");
        assertThatThrownBy(() -> client().call("op", "GET", "/v1/charges/ch_2", form(), null))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("no JSON object");
    }

    @Test
    void aServerThatStallsTheBodyEndsTheCallAtTheRequestTimeout() {
        server.stubFor(get("/v1/charges/ch_slow")
                .willReturn(aResponse()
                        .withBody("{\"id\":\"ch_slow\",\"padding\":\"" + "a".repeat(400) + "\"}")
                        .withChunkedDribbleDelay(4, 20_000)));

        long start = System.nanoTime();
        assertThatThrownBy(() -> client(c -> {
                            c.setMaxRetries(0);
                            c.setRequestTimeout(Duration.ofMillis(700));
                        })
                        .call("op", "GET", "/v1/charges/ch_slow", form(), null))
                .isInstanceOf(StripeException.class)
                .hasRootCauseInstanceOf(java.net.http.HttpTimeoutException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    }
}
