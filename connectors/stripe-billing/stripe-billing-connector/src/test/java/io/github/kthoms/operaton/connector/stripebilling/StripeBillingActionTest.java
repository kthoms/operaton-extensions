/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.stripebilling.internal.CallContext;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Parameter handling and idempotency key derivation of the billing actions: everything that must fail before a request is
 * sent, checked against a WireMock server that must stay unvisited.
 */
class StripeBillingActionTest {

    private static WireMockServer server;
    private static StripeAccountRegistry registry;
    private static final CallContext CONTEXT = new CallContext("pi-1", "job-1", "task");

    @BeforeAll
    static void start() {
        server = TestSupport.startServer();
        server.start();
        registry =
                new StripeAccountRegistry(Map.of("wm", TestAccounts.config("http://127.0.0.1:" + server.port())), null);
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void reset() {
        server.resetAll();
        server.stubFor(
                post(urlEqualTo("/v1/subscriptions")).willReturn(aResponse().withBody("{\"id\":\"sub_1\"}")));
        server.stubFor(post(urlEqualTo("/v1/subscriptions/sub_1"))
                .willReturn(aResponse().withBody("{\"id\":\"sub_1\"}")));
        server.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_1"))
                .willReturn(aResponse().withBody("{\"id\":\"sub_1\",\"status\":\"canceled\"}")));
        server.stubFor(get(urlEqualTo("/v1/subscriptions/sub_1"))
                .willReturn(aResponse().withBody("{\"id\":\"sub_1\"}")));
        server.stubFor(post(urlEqualTo("/v1/payouts")).willReturn(aResponse().withBody("{\"id\":\"po_1\"}")));
    }

    private static Map<String, Object> run(StripeAction action, CallContext context, Object... namesAndValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            parameters.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return action.execute(registry, parameters, true, Set.of(), context);
    }

    private static Map<String, Object> createSubscription(CallContext context, Object... more) {
        Object[] all = new Object[more.length + 4];
        all[0] = "customer";
        all[1] = "cus_1";
        all[2] = "items";
        all[3] = List.of(Map.of("price", "price_1", "quantity", 2));
        System.arraycopy(more, 0, all, 4, more.length);
        return run(StripeAction.SUBSCRIPTION_CREATE, context, all);
    }

    private static void assertRefused(Runnable call, String messagePart) {
        assertThatThrownBy(call::run).isInstanceOf(StripeException.class).hasMessageContaining(messagePart);
        assertThat(server.getAllServeEvents()).as("no request is sent").isEmpty();
    }

    @Test
    void theKeyIsDerivedFromProcessInstanceJobActivityAndPassAndSentOnEveryPost() {
        Map<String, Object> result = createSubscription(CONTEXT);

        assertThat(result).containsEntry("idempotencyKey", "operaton-pi-1-job-1-task-1");
        assertThat(server.findAll(postRequestedFor(urlEqualTo("/v1/subscriptions"))))
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.getHeader("Idempotency-Key")).isEqualTo("operaton-pi-1-job-1-task-1");
                    assertThat(r.getBodyAsString().split("&"))
                            .containsExactlyInAnyOrder(
                                    "customer=cus_1",
                                    "items%5B0%5D%5Bprice%5D=price_1",
                                    "items%5B0%5D%5Bquantity%5D=2");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"отправить", "sändä"})
    void aKeyWithACharacterOutsidePrintableAsciiIsHashedAndSent(String activity) {
        Map<String, Object> result = createSubscription(new CallContext("pi-1", "job-1", activity));

        assertThat(result).extractingByKey("idempotencyKey", as(STRING)).matches("operaton-sha256-[0-9a-f]{64}");
        assertThat(server.findAll(postRequestedFor(urlEqualTo("/v1/subscriptions"))))
                .singleElement()
                .satisfies(r -> assertThat(r.getHeader("Idempotency-Key")).isEqualTo(result.get("idempotencyKey")));
    }

    @Test
    void everyPostActionSendsAKeyAndNoOtherActionDoes() {
        // the class: every POST action carries a derived key; GET and DELETE carry none (Stripe ignores it there)
        server.stubFor(post(urlMatching("/v1/.*")).willReturn(aResponse().withBody("{\"id\":\"x_1\"}")));
        server.stubFor(get(urlMatching("/v1/.*")).willReturn(aResponse().withBody("{\"id\":\"x_1\"}")));
        server.stubFor(delete(urlMatching("/v1/.*")).willReturn(aResponse().withBody("{\"id\":\"x_1\"}")));
        Map<StripeAction, Object[]> minimal = Map.of(
                StripeAction.SUBSCRIPTION_CREATE,
                new Object[] {"customer", "cus_1", "items", List.of(Map.of("price", "price_1"))},
                StripeAction.SUBSCRIPTION_UPDATE,
                new Object[] {"subscriptionId", "sub_1", "cancelAtPeriodEnd", false},
                StripeAction.SUBSCRIPTION_CANCEL,
                new Object[] {"subscriptionId", "sub_1"},
                StripeAction.SUBSCRIPTION_CANCEL_AT_PERIOD_END,
                new Object[] {"subscriptionId", "sub_1"},
                StripeAction.SUBSCRIPTION_RETRIEVE,
                new Object[] {"subscriptionId", "sub_1"},
                StripeAction.PAYMENT_INTENT_CAPTURE,
                new Object[] {"paymentIntentId", "pi_1"},
                StripeAction.PAYMENT_INTENT_CANCEL,
                new Object[] {"paymentIntentId", "pi_1"},
                StripeAction.PAYOUT_CREATE,
                new Object[] {"amount", 100, "currency", "eur"},
                StripeAction.PAYOUT_RETRIEVE,
                new Object[] {"payoutId", "po_1"});
        assertThat(minimal.keySet()).containsExactlyInAnyOrder(StripeAction.values());

        minimal.forEach((action, parameters) -> {
            server.resetRequests();
            Map<String, Object> result = run(action, CONTEXT, parameters);
            boolean post = action.changesStripe() && !action.equals(StripeAction.SUBSCRIPTION_CANCEL);
            assertThat(server.getAllServeEvents()).as(action.id()).hasSize(1);
            assertThat(server.getAllServeEvents().get(0).getRequest().containsHeader("Idempotency-Key"))
                    .as(action.id())
                    .isEqualTo(post);
            assertThat(result.containsKey("idempotencyKey")).as(action.id()).isEqualTo(post);
        });
    }

    @Test
    void cancelNowIsADeleteWithItsParametersInTheQueryAndNoKey() {
        Map<String, Object> result = run(
                StripeAction.SUBSCRIPTION_CANCEL,
                CONTEXT,
                "subscriptionId",
                "sub_1",
                "invoiceNow",
                true,
                "prorate",
                false);
        assertThat(result).containsEntry("status", "canceled").doesNotContainKey("idempotencyKey");
        server.verify(deleteRequestedFor(urlEqualTo("/v1/subscriptions/sub_1?invoice_now=true&prorate=false"))
                .withoutHeader("Idempotency-Key"));
    }

    @Test
    void cancelAtPeriodEndSetsTheFlagItself() {
        run(StripeAction.SUBSCRIPTION_CANCEL_AT_PERIOD_END, CONTEXT, "subscriptionId", "sub_1");
        assertThat(server.findAll(postRequestedFor(urlEqualTo("/v1/subscriptions/sub_1"))))
                .singleElement()
                .satisfies(r -> assertThat(r.getBodyAsString()).isEqualTo("cancel_at_period_end=true"));
    }

    @Test
    void theSameContextAlwaysGivesTheSameKeyAndAnotherContextAnotherOne() {
        assertThat(new CallContext("p", "e", "a").idempotencyKey())
                .isEqualTo(new CallContext("p", "e", "a").idempotencyKey());
        assertThat(new CallContext("p", "e", "a").idempotencyKey())
                .isNotEqualTo(new CallContext("p", "e", "b").idempotencyKey())
                .isNotEqualTo(new CallContext("p", "f", "a").idempotencyKey())
                .isNotEqualTo(new CallContext("q", "e", "a").idempotencyKey())
                .isNotEqualTo(new CallContext("p", "e", "a", 2).idempotencyKey());
        assertThat(new CallContext(null, "e", "a").idempotencyKey()).isEqualTo("operaton-e-a-1");
    }

    @Test
    void aKeyLongerThanStripeAllowsBecomesASha256OfTheSameInput() {
        String key = new CallContext("p".repeat(100), "e".repeat(100), "a".repeat(100)).idempotencyKey();

        assertThat(key).matches("operaton-sha256-[0-9a-f]{64}").hasSizeLessThanOrEqualTo(255);
        assertThat(new CallContext("p".repeat(100), "e".repeat(100), "a".repeat(100)).idempotencyKey())
                .isEqualTo(key);
    }

    @Test
    void anExplicitKeyReplacesTheDerivedOne() {
        Map<String, Object> result = run(
                StripeAction.PAYOUT_CREATE,
                CONTEXT,
                "amount",
                100,
                "currency",
                "eur",
                "idempotencyKey",
                "payout-2026-12");

        assertThat(result).containsEntry("idempotencyKey", "payout-2026-12");
        assertThat(server.findAll(postRequestedFor(urlEqualTo("/v1/payouts"))))
                .singleElement()
                .satisfies(r -> assertThat(r.getHeader("Idempotency-Key")).isEqualTo("payout-2026-12"));
    }

    @Test
    void aPostWithoutProcessContextAndWithoutKeyIsRefused() {
        assertRefused(
                () -> run(StripeAction.PAYOUT_CREATE, CallContext.none(), "amount", 1, "currency", "eur"),
                "no process context to derive an idempotency key from");
        assertRefused(
                () -> run(
                        StripeAction.PAYOUT_CREATE, new CallContext("p", null, "task"), "amount", 1, "currency", "eur"),
                "stripe-billing-payout-create: the call does not run in a job");
        assertThat(run(
                        StripeAction.PAYOUT_CREATE,
                        CallContext.none(),
                        "amount",
                        1,
                        "currency",
                        "eur",
                        "idempotencyKey",
                        "k-1"))
                .containsEntry("id", "po_1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"has space", "tab\there", "ü", "a\u0001b"})
    void aMalformedExplicitKeyIsRefused(String key) {
        assertRefused(
                () -> createSubscription(CONTEXT, "idempotencyKey", key),
                "parameter 'idempotencyKey' must be 1 to 255 printable ASCII characters");
    }

    @Test
    void anExplicitKeyOfMoreThan255CharactersIsRefusedAndOneOf255Passes() {
        assertRefused(
                () -> createSubscription(CONTEXT, "idempotencyKey", "x".repeat(256)),
                "parameter 'idempotencyKey' must be 1 to 255 printable ASCII characters");
        assertThat(createSubscription(CONTEXT, "idempotencyKey", "x".repeat(255)))
                .containsEntry("idempotencyKey", "x".repeat(255));
    }

    @Test
    void aReadAndACancelNowSendNoKeyAndRefuseOneThatIsGiven() {
        assertRefused(
                () -> run(
                        StripeAction.SUBSCRIPTION_RETRIEVE, CONTEXT, "subscriptionId", "sub_1", "idempotencyKey", "k"),
                "stripe-billing-subscription-retrieve: parameter 'idempotencyKey' is only for POST calls");
        assertRefused(
                () -> run(StripeAction.SUBSCRIPTION_CANCEL, CONTEXT, "subscriptionId", "sub_1", "idempotencyKey", "k"),
                "stripe-billing-subscription-cancel: parameter 'idempotencyKey' is only for POST calls");
    }

    @Test
    void anUnknownParameterIsRefusedInStrictModeAndNamedWithTheKnownOnes() {
        assertRefused(
                () -> run(StripeAction.PAYOUT_CREATE, CONTEXT, "amount", 1, "currency", "eur", "ammount", 100),
                "stripe-billing-payout-create: unknown parameter 'ammount'; known parameters: [account, amount,"
                        + " bpmnErrorOn, currency, description, expand, idempotencyKey, metadata, method, parameters,"
                        + " sourceType, statementDescriptor]");
    }

    @Test
    void requiredParametersAreEnforcedBeforeTheCall() {
        assertRefused(
                () -> run(StripeAction.SUBSCRIPTION_CREATE, CONTEXT, "items", List.of(Map.of("price", "p"))),
                "parameter 'customer' is required");
        assertRefused(
                () -> run(StripeAction.SUBSCRIPTION_CREATE, CONTEXT, "customer", "cus_1"),
                "parameter 'items' is required");
        assertRefused(
                () -> run(StripeAction.PAYOUT_CREATE, CONTEXT, "currency", "eur"), "parameter 'amount' is required");
        assertRefused(() -> run(StripeAction.PAYOUT_CREATE, CONTEXT, "amount", 1), "parameter 'currency' is required");
        assertRefused(() -> run(StripeAction.PAYOUT_RETRIEVE, CONTEXT), "parameter 'payoutId' is required");
        assertRefused(
                () -> run(StripeAction.PAYMENT_INTENT_CAPTURE, CONTEXT), "parameter 'paymentIntentId' is required");
        assertRefused(() -> run(StripeAction.SUBSCRIPTION_CANCEL, CONTEXT), "parameter 'subscriptionId' is required");
    }

    @Test
    void anUpdateThatChangesNothingIsRefused() {
        assertRefused(
                () -> run(StripeAction.SUBSCRIPTION_UPDATE, CONTEXT, "subscriptionId", "sub_1"),
                "stripe-billing-subscription-update: nothing to change");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[]", " "})
    void anEmptyParametersMapCountsAsNothingToChange(String text) {
        assertRefused(
                () -> run(StripeAction.SUBSCRIPTION_UPDATE, CONTEXT, "subscriptionId", "sub_1", "parameters", Map.of()),
                "stripe-billing-subscription-update: nothing to change");
        assertRefused(
                () -> run(StripeAction.SUBSCRIPTION_UPDATE, CONTEXT, "subscriptionId", "sub_1", "parameters", text),
                "stripe-billing-subscription-update: nothing to change");
        // the class: every map or list parameter of the update, empty, is nothing to change
        for (String name : List.of("items", "metadata")) {
            assertRefused(
                    () -> run(StripeAction.SUBSCRIPTION_UPDATE, CONTEXT, "subscriptionId", "sub_1", name, List.of()),
                    "nothing to change");
            assertRefused(
                    () -> run(StripeAction.SUBSCRIPTION_UPDATE, CONTEXT, "subscriptionId", "sub_1", name, Map.of()),
                    "nothing to change");
        }
    }

    @Test
    void aNonEmptyParametersMapIsSomethingToChange() {
        run(
                StripeAction.SUBSCRIPTION_UPDATE,
                CONTEXT,
                "subscriptionId",
                "sub_1",
                "parameters",
                Map.of("description", "x"));
        server.verify(postRequestedFor(urlEqualTo("/v1/subscriptions/sub_1")));
    }

    private static final String CANCELED = "{\"id\":\"sub_1\",\"status\":\"canceled\"}";
    private static final String ACTIVE = "{\"id\":\"sub_1\",\"status\":\"active\"}";
    private static final String MISSING =
            "{\"error\":{\"type\":\"invalid_request_error\",\"code\":\"resource_missing\"}}";
    private static final String ALREADY_CANCELED =
            "{\"error\":{\"type\":\"invalid_request_error\",\"message\":\"already canceled\"}}";

    private static void stubCancel(int status, String body) {
        server.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_1"))
                .willReturn(aResponse().withStatus(status).withBody(body)));
    }

    private static void stubRead(int status, String body) {
        server.stubFor(get(urlEqualTo("/v1/subscriptions/sub_1"))
                .willReturn(aResponse().withStatus(status).withBody(body)));
    }

    @Test
    void aCancelNowWhoseAnswerWasLostAndIsRepeatedSucceedsWithTheCancelledSubscription() {
        // first DELETE: Stripe cancelled but answered 500 (here: before the retry); the repeat is answered 404
        server.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_1"))
                .inScenario("lost")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(500).withBody("{\"error\":{\"type\":\"api_error\"}}"))
                .willSetStateTo("cancelled"));
        server.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_1"))
                .inScenario("lost")
                .whenScenarioStateIs("cancelled")
                .willReturn(aResponse().withStatus(404).withBody(MISSING)));
        stubRead(200, CANCELED);

        Map<String, Object> result = run(StripeAction.SUBSCRIPTION_CANCEL, CONTEXT, "subscriptionId", "sub_1");

        assertThat(result).containsEntry("id", "sub_1").containsEntry("status", "canceled");
        assertThat(result).containsEntry("httpStatus", 200).doesNotContainKey("idempotencyKey");
        assertThat(server.findAll(deleteRequestedFor(urlPathEqualTo("/v1/subscriptions/sub_1"))))
                .hasSize(2);
        assertThat(server.findAll(getRequestedFor(urlEqualTo("/v1/subscriptions/sub_1"))))
                .hasSize(1);
    }

    @Test
    void theConfirmingReadOfACancelNowSharesTheMaxCallDurationOfTheDelete() {
        // budget 5.5 s, request timeout 2 s, every 503 asks for a 1 s wait and takes 0.6 s: two retries fit (2.2 s
        // used + 1 s + 2 s <= 5.5 s), then the DELETE is answered 404 after 3.8 s. 1.7 s are left, less than one
        // request: the read is not sent and the 404 stands. The sleeper returns at once, the waits still count.
        StripeAccountConfig config = TestAccounts.config("http://127.0.0.1:" + server.port());
        config.setRequestTimeout(Duration.ofSeconds(2));
        config.setMaxCallDuration(Duration.ofMillis(5500));
        config.setMaxRetries(5);
        config.setMaxRetryWait(Duration.ofSeconds(2));
        StripeAccountRegistry budgeted = new StripeAccountRegistry(Map.of("wm", config), null, 2000, d -> {});
        server.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_1"))
                .inScenario("budget")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse()
                        .withFixedDelay(600)
                        .withStatus(503)
                        .withHeader("Retry-After", "1")
                        .withBody("{\"error\":{\"type\":\"api_error\"}}"))
                .willSetStateTo("second"));
        server.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_1"))
                .inScenario("budget")
                .whenScenarioStateIs("second")
                .willReturn(aResponse()
                        .withFixedDelay(600)
                        .withStatus(503)
                        .withHeader("Retry-After", "1")
                        .withBody("{\"error\":{\"type\":\"api_error\"}}"))
                .willSetStateTo("third"));
        server.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_1"))
                .inScenario("budget")
                .whenScenarioStateIs("third")
                .willReturn(aResponse().withFixedDelay(600).withStatus(404).withBody(MISSING)));
        stubRead(200, CANCELED);

        assertThatThrownBy(() -> StripeAction.SUBSCRIPTION_CANCEL.execute(
                        budgeted, Map.of("subscriptionId", "sub_1"), true, Set.of(), CONTEXT))
                .isInstanceOf(StripeApiException.class)
                .hasMessageContaining("HTTP 404")
                .satisfies(e -> assertThat(e.getSuppressed())
                        .singleElement()
                        .satisfies(note -> assertThat(note.getMessage()).contains("max-call-duration 5500 ms")));
        assertThat(server.findAll(deleteRequestedFor(urlPathEqualTo("/v1/subscriptions/sub_1"))))
                .hasSize(3);
        assertThat(server.findAll(getRequestedFor(urlEqualTo("/v1/subscriptions/sub_1"))))
                .as("no time left: the confirming read is not sent")
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 404})
    void aRepeatedCancelNowAnsweredWithAnErrorForACancelledSubscriptionSucceeds(int status) {
        stubCancel(status, status == 404 ? MISSING : ALREADY_CANCELED);
        stubRead(200, CANCELED);

        Map<String, Object> result = run(
                StripeAction.SUBSCRIPTION_CANCEL,
                CONTEXT,
                "subscriptionId",
                "sub_1",
                "bpmnErrorOn",
                List.of("NOT_FOUND", "INVALID_REQUEST"));

        assertThat(result).containsEntry("status", "canceled");
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 404})
    void aCancelNowRefusedForASubscriptionThatIsNotCancelledKeepsTheOriginalError(int status) {
        stubCancel(status, status == 404 ? MISSING : ALREADY_CANCELED);
        stubRead(200, ACTIVE);

        assertThatThrownBy(() -> run(StripeAction.SUBSCRIPTION_CANCEL, CONTEXT, "subscriptionId", "sub_1"))
                .isInstanceOf(StripeApiException.class)
                .hasMessageContaining("HTTP " + status);
        String kind = status == 404 ? "NOT_FOUND" : "INVALID_REQUEST";
        assertThatThrownBy(() -> run(
                        StripeAction.SUBSCRIPTION_CANCEL,
                        CONTEXT,
                        "subscriptionId",
                        "sub_1",
                        "bpmnErrorOn",
                        List.of(kind)))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("STRIPE_" + kind));
    }

    @Test
    void aFailingReadAfterARefusedCancelNowKeepsTheDeletesErrorAndSuppressesTheReadsFailure() {
        stubCancel(404, MISSING);
        stubRead(403, "{\"error\":{\"type\":\"invalid_request_error\",\"code\":\"forbidden\"}}");

        assertThatThrownBy(() -> run(StripeAction.SUBSCRIPTION_CANCEL, CONTEXT, "subscriptionId", "sub_1"))
                .isInstanceOf(StripeApiException.class)
                .hasMessageContaining("HTTP 404")
                .satisfies(e -> assertThat(e.getSuppressed())
                        .singleElement()
                        .satisfies(s -> assertThat(s).hasMessageContaining("HTTP 403")));
        assertThatThrownBy(() -> run(
                        StripeAction.SUBSCRIPTION_CANCEL,
                        CONTEXT,
                        "subscriptionId",
                        "sub_1",
                        "bpmnErrorOn",
                        List.of("NOT_FOUND")))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("STRIPE_NOT_FOUND"));
    }

    @Test
    void aReadThatFailsWithAServerErrorAfterARefusedCancelNowKeepsTheDeletesErrorMapped() {
        stubCancel(404, MISSING);
        stubRead(500, "{\"error\":{\"type\":\"api_error\"}}");

        assertThatThrownBy(() -> run(
                        StripeAction.SUBSCRIPTION_CANCEL,
                        CONTEXT,
                        "subscriptionId",
                        "sub_1",
                        "bpmnErrorOn",
                        List.of("NOT_FOUND")))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("STRIPE_NOT_FOUND");
                    assertThat(e.getCause().getSuppressed())
                            .singleElement()
                            .satisfies(s -> assertThat(s).hasMessageContaining("HTTP 500"));
                });
    }

    @Test
    void aReadAndACancelNowRunWithoutAContextThatCanDeriveAKeyButAWriteIsRefused() {
        assertThat(run(StripeAction.SUBSCRIPTION_RETRIEVE, CallContext.none(), "subscriptionId", "sub_1"))
                .containsEntry("id", "sub_1");
        assertThat(run(StripeAction.SUBSCRIPTION_CANCEL, CallContext.none(), "subscriptionId", "sub_1"))
                .containsEntry("status", "canceled");
        assertThatThrownBy(() -> createSubscription(CallContext.none()))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("no process context to derive an idempotency key from");
    }

    @Test
    void aReadThatIsNotFoundAfterARefusedCancelNowLetsTheDeletesErrorStand() {
        stubCancel(404, MISSING);
        stubRead(404, MISSING);

        assertThatThrownBy(() -> run(StripeAction.SUBSCRIPTION_CANCEL, CONTEXT, "subscriptionId", "sub_1"))
                .isInstanceOf(StripeApiException.class)
                .hasMessageContaining("HTTP 404")
                .satisfies(e -> assertThat(e.getSuppressed()).isEmpty());
    }

    @Test
    void onlyACancelNowReadsTheObjectAfterAFailure() {
        // the class: no other action turns a 404 into a read or a success
        server.stubFor(post(urlEqualTo("/v1/payouts"))
                .willReturn(aResponse().withStatus(404).withBody(MISSING)));
        server.stubFor(post(urlEqualTo("/v1/subscriptions/sub_1"))
                .willReturn(aResponse().withStatus(404).withBody(MISSING)));
        stubRead(200, CANCELED);

        assertThatThrownBy(() -> run(StripeAction.PAYOUT_CREATE, CONTEXT, "amount", 1, "currency", "eur"))
                .isInstanceOf(StripeApiException.class);
        assertThatThrownBy(
                        () -> run(StripeAction.SUBSCRIPTION_CANCEL_AT_PERIOD_END, CONTEXT, "subscriptionId", "sub_1"))
                .isInstanceOf(StripeApiException.class);
        server.verify(0, getRequestedFor(urlEqualTo("/v1/subscriptions/sub_1")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5"})
    void anAmountMustBeGreaterThanZero(String amount) {
        assertRefused(
                () -> run(StripeAction.PAYOUT_CREATE, CONTEXT, "amount", amount, "currency", "eur"),
                "parameter 'amount' is an amount in the smallest currency unit and must be greater than zero");
        assertRefused(
                () -> run(
                        StripeAction.PAYMENT_INTENT_CAPTURE,
                        CONTEXT,
                        "paymentIntentId",
                        "pi_1",
                        "amountToCapture",
                        amount),
                "parameter 'amountToCapture' is an amount in the smallest currency unit and must be greater than zero");
    }

    @Test
    void amountsAreWholeMinorUnitsNeverRounded() {
        assertRefused(
                () -> run(StripeAction.PAYOUT_CREATE, CONTEXT, "amount", 19.99, "currency", "eur"),
                "parameter 'amount' must be a whole number, was a Double");
        assertRefused(
                () -> run(StripeAction.PAYOUT_CREATE, CONTEXT, "amount", "12abc", "currency", "eur"),
                "parameter 'amount' must be a whole number");
        assertThat(run(StripeAction.PAYOUT_CREATE, CONTEXT, "amount", 2000.0, "currency", "eur"))
                .containsEntry("id", "po_1");
        assertThat(server.findAll(postRequestedFor(urlEqualTo("/v1/payouts"))))
                .singleElement()
                .satisfies(r -> assertThat(r.getBodyAsString()).isEqualTo("amount=2000&currency=eur"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"EU", "euro", "e1r", "€"})
    void aCurrencyThatIsNoIsoCodeIsRefused(String currency) {
        assertRefused(
                () -> run(StripeAction.PAYOUT_CREATE, CONTEXT, "amount", 1, "currency", currency),
                "parameter 'currency' must be a three letter ISO 4217 currency code");
    }

    @Test
    void aCurrencyIsSentInLowerCase() {
        run(StripeAction.PAYOUT_CREATE, CONTEXT, "amount", 1, "currency", " EUR ");
        assertThat(server.findAll(postRequestedFor(urlEqualTo("/v1/payouts"))))
                .singleElement()
                .satisfies(r -> assertThat(r.getBodyAsString()).isEqualTo("amount=1&currency=eur"));
    }

    @Test
    void enumValuesAreCheckedBeforeTheCall() {
        assertRefused(
                () -> run(
                        StripeAction.SUBSCRIPTION_UPDATE,
                        CONTEXT,
                        "subscriptionId",
                        "sub_1",
                        "prorationBehavior",
                        "sometimes"),
                "parameter 'prorationBehavior' must be one of [always_invoice, create_prorations, none]");
        assertRefused(
                () -> run(
                        StripeAction.PAYMENT_INTENT_CANCEL,
                        CONTEXT,
                        "paymentIntentId",
                        "pi_1",
                        "cancellationReason",
                        "boredom"),
                "parameter 'cancellationReason' must be one of [abandoned, duplicate, fraudulent,"
                        + " requested_by_customer]");
        assertRefused(
                () -> run(StripeAction.PAYOUT_CREATE, CONTEXT, "amount", 1, "currency", "eur", "method", "teleport"),
                "parameter 'method' must be one of [instant, standard]");
    }

    @Test
    void typesAreCheckedNotCoerced() {
        assertRefused(
                () -> createSubscription(CONTEXT, "trialPeriodDays", "7 days"),
                "parameter 'trialPeriodDays' must be a whole number");
        assertRefused(
                () -> createSubscription(CONTEXT, "cancelAtPeriodEnd", "yes"),
                "parameter 'cancelAtPeriodEnd' must be a boolean");
        assertRefused(
                () -> run(StripeAction.SUBSCRIPTION_CREATE, CONTEXT, "customer", "cus_1", "items", "not json"),
                "parameter 'items' must be a map, a list or JSON text");
        assertRefused(
                () -> createSubscription(CONTEXT, "metadata", 5),
                "parameter 'metadata' must be a map, a list or JSON text of one, was a Integer");
    }

    @ParameterizedTest
    @ValueSource(strings = {"../v1/accounts", "sub_1/../../x", "sub 1", "sub_1?expand[]=x", "sub_1/resume", "%2e%2e"})
    void anObjectIdThatIsNotAnIdIsRefusedSoItCannotChangeThePath(String id) {
        assertRefused(
                () -> run(StripeAction.SUBSCRIPTION_RETRIEVE, CONTEXT, "subscriptionId", id),
                "parameter 'subscriptionId' is not a Stripe object id");
        assertRefused(
                () -> run(StripeAction.PAYMENT_INTENT_CAPTURE, CONTEXT, "paymentIntentId", id),
                "parameter 'paymentIntentId' is not a Stripe object id");
    }

    @Test
    void parametersMustNotRepeatWhatANamedParameterSets() {
        assertRefused(
                () -> createSubscription(CONTEXT, "description", "a", "parameters", Map.of("description", "b")),
                "'parameters' sets 'description', which overlaps 'description' set by a named parameter");
        assertRefused(
                () -> createSubscription(
                        CONTEXT, "metadata", Map.of("k", "v"), "parameters", Map.of("metadata", Map.of("other", "w"))),
                "'parameters' sets 'metadata[other]', which overlaps 'metadata[k]'");
    }

    @Test
    void anUnknownBpmnErrorKindIsRefused() {
        assertRefused(
                () -> createSubscription(CONTEXT, "bpmnErrorOn", "DECLINED"),
                "parameter 'bpmnErrorOn' has an unknown value; allowed: [CARD_ERROR, INVALID_REQUEST, NOT_FOUND]");
    }

    @Test
    void anUnknownAccountIsRefused() {
        assertRefused(
                () -> createSubscription(CONTEXT, "account", "other"),
                "Unknown Stripe account in parameter 'account'; configured accounts: [wm]");
    }

    @Test
    void connectorIdsAreUniqueAndPrefixedSoTheyNeverCollideWithTheStripeConnector() {
        assertThat(Arrays.stream(StripeAction.values()).map(StripeAction::id))
                .doesNotHaveDuplicates()
                .allMatch(id -> id.startsWith("stripe-billing-"))
                .hasSize(9);
    }

    @ParameterizedTest
    @EnumSource(StripeAction.class)
    void everyActionDocumentsTheCommonParameters(StripeAction action) {
        assertThat(action.parameterNames()).containsAll(StripeAction.COMMON);
    }

    /** The bound of a write covers the ids and generated texts, the client secret (only when it is a result) and every text parameter. */
    @Test
    void theBoundOfAWriteCoversEverySourceOfAResultText() {
        Map<String, Object> none = Map.of();

        assertThat(StripeAction.SUBSCRIPTION_CREATE.longestResultText(none, false))
                .isEqualTo(255);
        assertThat(StripeAction.PAYOUT_CREATE.longestResultText(none, true)).isEqualTo(255);
        assertThat(StripeAction.PAYMENT_INTENT_CAPTURE.longestResultText(none, false))
                .isEqualTo(255);
        assertThat(StripeAction.PAYMENT_INTENT_CAPTURE.longestResultText(none, true))
                .isEqualTo(512);
        assertThat(StripeAction.PAYMENT_INTENT_CANCEL.longestResultText(none, true))
                .isEqualTo(512);
        assertThat(StripeAction.PAYOUT_CREATE.longestResultText(Map.of("description", "d".repeat(300)), false))
                .isEqualTo(300);
        assertThat(StripeAction.SUBSCRIPTION_UPDATE.longestResultText(
                        Map.of("parameters", Map.of("description", "s".repeat(400))), false))
                .isEqualTo(400);
        assertThat(StripeAction.SUBSCRIPTION_UPDATE.longestResultText(
                        Map.of("parameters", "{\"description\":\"" + "j".repeat(600) + "\"}"), false))
                .isEqualTo(600);
    }
}
