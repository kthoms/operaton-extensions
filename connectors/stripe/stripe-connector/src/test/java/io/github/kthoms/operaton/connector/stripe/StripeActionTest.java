/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.stripe.internal.CallContext;
import io.github.kthoms.operaton.connector.stripe.internal.CallPasses;
import io.github.kthoms.operaton.connector.stripe.internal.StripeAction;
import java.lang.reflect.Proxy;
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
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * Parameter handling and idempotency key derivation of the actions: everything that must fail before a request is
 * sent, checked against a WireMock server that must stay unvisited.
 */
class StripeActionTest {

    private static WireMockServer server;
    private static StripeAccountRegistry registry;
    private static final CallContext CONTEXT = new CallContext("pi-1", "job-1", "task");

    @BeforeAll
    static void start() {
        server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        registry =
                new StripeAccountRegistry(Map.of("wm", TestAccounts.config("http://localhost:" + server.port())), null);
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void reset() {
        server.resetAll();
        server.stubFor(post(urlEqualTo("/v1/customers")).willReturn(aResponse().withBody("{\"id\":\"cus_1\"}")));
        server.stubFor(post(urlEqualTo("/v1/refunds")).willReturn(aResponse().withBody("{\"id\":\"re_1\"}")));
        server.stubFor(
                post(urlEqualTo("/v1/payment_intents")).willReturn(aResponse().withBody("{\"id\":\"pi_1\"}")));
        server.stubFor(
                get(urlEqualTo("/v1/customers/cus_1")).willReturn(aResponse().withBody("{\"id\":\"cus_1\"}")));
    }

    private static Map<String, Object> run(StripeAction action, CallContext context, Object... namesAndValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            parameters.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return action.execute(registry, parameters, true, Set.of(), context);
    }

    private static void assertRefused(Runnable call, String messagePart) {
        assertThatThrownBy(call::run).isInstanceOf(StripeException.class).hasMessageContaining(messagePart);
        assertThat(server.getAllServeEvents()).as("no request is sent").isEmpty();
    }

    @Test
    void theKeyIsDerivedFromProcessInstanceJobActivityAndPass() {
        Map<String, Object> result = run(StripeAction.CUSTOMER_CREATE, CONTEXT, "email", "a@b.c");

        assertThat(result).containsEntry("idempotencyKey", "operaton-pi-1-job-1-task-1");
        assertThat(server.findAll(postRequestedFor(urlEqualTo("/v1/customers"))))
                .singleElement()
                .satisfies(r -> assertThat(r.getHeader("Idempotency-Key")).isEqualTo("operaton-pi-1-job-1-task-1"));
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
        assertThat(new CallContext("p".repeat(100), "e".repeat(100), "b".repeat(100)).idempotencyKey())
                .isNotEqualTo(key);
        assertThat(new CallContext("p", "e", "a".repeat(240)).idempotencyKey())
                .hasSize(255)
                .startsWith("operaton-p-e-aaa")
                .endsWith("a-1");
    }

    @Test
    void anExplicitKeyReplacesTheDerivedOne() {
        Map<String, Object> result =
                run(StripeAction.CUSTOMER_CREATE, CONTEXT, "idempotencyKey", "order-4711-customer");

        assertThat(result).containsEntry("idempotencyKey", "order-4711-customer");
        assertThat(server.findAll(postRequestedFor(urlEqualTo("/v1/customers"))))
                .singleElement()
                .satisfies(r -> assertThat(r.getHeader("Idempotency-Key")).isEqualTo("order-4711-customer"));
    }

    @Test
    void aWriteWithoutProcessContextAndWithoutKeyIsRefused() {
        assertRefused(
                () -> run(StripeAction.CUSTOMER_CREATE, CallContext.none(), "email", "a@b.c"),
                "no process context to derive an idempotency key from");
        assertRefused(
                () -> run(StripeAction.CUSTOMER_CREATE, new CallContext("p", "e", null), "email", "a@b.c"),
                "no process context");
        assertRefused(
                () -> run(StripeAction.CUSTOMER_CREATE, new CallContext("p", null, "task"), "email", "a@b.c"),
                "stripe-customer-create: the call does not run in a job");
        assertThat(run(StripeAction.CUSTOMER_CREATE, CallContext.none(), "idempotencyKey", "k-1"))
                .containsEntry("id", "cus_1");
    }

    /**
     * An execution that is no engine {@code ExecutionEntity} (no engine passes one; a hand-made one from your own
     * code): a write without an explicit key is refused with a message naming the execution's type, and a write with
     * one still runs.
     */
    @Test
    void aWriteFromAnExecutionOfAnotherTypeNamesThatType() {
        DelegateExecution foreign = (DelegateExecution) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {DelegateExecution.class}, (proxy, method, args) -> {
                    throw new UnsupportedOperationException("not implemented: " + method.getName());
                });
        CallContext context = CallContext.of(foreign, new CallPasses());
        assertRefused(
                () -> run(StripeAction.CUSTOMER_CREATE, context, "email", "a@b.c"),
                "cannot derive an idempotency key from an execution of type "
                        + foreign.getClass().getName() + "; set idempotencyKey");
        assertThat(run(StripeAction.CUSTOMER_CREATE, context, "idempotencyKey", "k-2"))
                .containsEntry("id", "cus_1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"has space", "tab\there", "ü"})
    void aMalformedExplicitKeyIsRefused(String key) {
        assertRefused(
                () -> run(StripeAction.CUSTOMER_CREATE, CONTEXT, "idempotencyKey", key),
                "parameter 'idempotencyKey' must be 1 to 255 printable ASCII characters");
    }

    @Test
    void anExplicitKeyOfMoreThan255CharactersIsRefused() {
        assertRefused(
                () -> run(StripeAction.CUSTOMER_CREATE, CONTEXT, "idempotencyKey", "x".repeat(256)),
                "parameter 'idempotencyKey' must be 1 to 255 printable ASCII characters");
        assertThat(run(StripeAction.CUSTOMER_CREATE, CONTEXT, "idempotencyKey", "x".repeat(255)))
                .containsEntry("idempotencyKey", "x".repeat(255));
    }

    @Test
    void aReadSendsNoKeyAndRefusesOneThatIsGiven() {
        assertRefused(
                () -> run(StripeAction.CUSTOMER_RETRIEVE, CONTEXT, "customerId", "cus_1", "idempotencyKey", "k-1"),
                "stripe-customer-retrieve: parameter 'idempotencyKey' is only for writes");
        Map<String, Object> result = run(StripeAction.CUSTOMER_RETRIEVE, CONTEXT, "customerId", "cus_1");

        assertThat(result).doesNotContainKey("idempotencyKey");
        assertThat(server.findAll(getRequestedFor(urlEqualTo("/v1/customers/cus_1"))))
                .singleElement()
                .satisfies(r -> assertThat(r.containsHeader("Idempotency-Key")).isFalse());
    }

    @Test
    void anUnknownParameterIsRefusedInStrictModeAndNamedWithTheKnownOnes() {
        assertRefused(
                () -> run(StripeAction.REFUND_CREATE, CONTEXT, "charge", "ch_1", "ammount", 100),
                "stripe-refund-create: unknown parameter 'ammount'; known parameters: [account, amount, bpmnErrorOn,"
                        + " charge, expand, idempotencyKey, metadata, parameters, paymentIntent, reason]");
    }

    @Test
    void aRefundNeedsExactlyOneOfPaymentIntentAndCharge() {
        assertRefused(
                () -> run(StripeAction.REFUND_CREATE, CONTEXT, "amount", 100),
                "exactly one of the parameters 'paymentIntent' and 'charge' is required");
        assertRefused(
                () -> run(StripeAction.REFUND_CREATE, CONTEXT, "paymentIntent", "pi_1", "charge", "ch_1"),
                "exactly one of the parameters 'paymentIntent' and 'charge' is required");
    }

    @Test
    void requiredParametersAreEnforcedBeforeTheCall() {
        assertRefused(
                () -> run(StripeAction.PAYMENT_INTENT_CREATE, CONTEXT, "currency", "eur"),
                "parameter 'amount' is required");
        assertRefused(
                () -> run(StripeAction.PAYMENT_INTENT_CREATE, CONTEXT, "amount", 1),
                "parameter 'currency' is required");
        assertRefused(
                () -> run(StripeAction.PAYMENT_INTENT_CREATE, CONTEXT, "amount", " ", "currency", "eur"),
                "parameter 'amount' is required");
        assertRefused(
                () -> run(StripeAction.CHECKOUT_SESSION_CREATE, CONTEXT, "successUrl", "https://x.example"),
                "parameter 'mode' is required");
        assertRefused(() -> run(StripeAction.CUSTOMER_RETRIEVE, CONTEXT), "parameter 'customerId' is required");
    }

    @Test
    void typesAreCheckedNotCoerced() {
        assertRefused(
                () -> run(StripeAction.PAYMENT_INTENT_CREATE, CONTEXT, "amount", 19.99, "currency", "eur"),
                "parameter 'amount' must be a whole number, was a Double");
        assertRefused(
                () -> run(StripeAction.PAYMENT_INTENT_CREATE, CONTEXT, "amount", "12abc", "currency", "eur"),
                "parameter 'amount' must be a whole number");
        assertRefused(
                () -> run(
                        StripeAction.PAYMENT_INTENT_CREATE, CONTEXT, "amount", 1, "currency", "eur", "confirm", "yes"),
                "parameter 'confirm' must be a boolean");
        assertRefused(
                () -> run(StripeAction.CUSTOMER_CREATE, CONTEXT, "metadata", "not json"),
                "parameter 'metadata' must be a map, a list or JSON text");
        assertRefused(
                () -> run(StripeAction.CUSTOMER_CREATE, CONTEXT, "metadata", 5),
                "parameter 'metadata' must be a map, a list or JSON text of one, was a Integer");
        assertRefused(
                () -> run(StripeAction.CUSTOMER_CREATE, CONTEXT, "parameters", "[1]"),
                "parameter 'parameters' must be a map or a JSON object");
    }

    @ParameterizedTest
    @ValueSource(strings = {"../v1/accounts", "cus_1/../../x", "cus 1", "cus_1?expand[]=x", "cus_1/sources", "%2e%2e"})
    void anObjectIdThatIsNotAnIdIsRefusedSoItCannotChangeThePath(String id) {
        assertRefused(
                () -> run(StripeAction.CUSTOMER_RETRIEVE, CONTEXT, "customerId", id),
                "parameter 'customerId' is not a Stripe object id");
    }

    @Test
    void parametersMustNotRepeatWhatANamedParameterSets() {
        assertRefused(
                () -> run(
                        StripeAction.CUSTOMER_CREATE,
                        CONTEXT,
                        "email",
                        "a@b.c",
                        "parameters",
                        Map.of("email", "x@y.z")),
                "'parameters' sets 'email', which overlaps 'email' set by a named parameter");
        assertRefused(
                () -> run(
                        StripeAction.CUSTOMER_CREATE,
                        CONTEXT,
                        "metadata",
                        Map.of("k", "v"),
                        "parameters",
                        Map.of("metadata", Map.of("k", "w"))),
                "'parameters' sets 'metadata[k]'");
        // a different key inside a named object would silently merge into it; a scalar against an object would clash
        assertRefused(
                () -> run(
                        StripeAction.CUSTOMER_CREATE,
                        CONTEXT,
                        "metadata",
                        Map.of("k", "v"),
                        "parameters",
                        Map.of("metadata", Map.of("other", "w"))),
                "'parameters' sets 'metadata[other]', which overlaps 'metadata[k]'");
        assertRefused(
                () -> run(
                        StripeAction.CUSTOMER_CREATE,
                        CONTEXT,
                        "metadata",
                        Map.of("k", "v"),
                        "parameters",
                        Map.of("metadata", "")),
                "'parameters' sets 'metadata', which overlaps 'metadata[k]'");
        assertRefused(
                () -> run(
                        StripeAction.CUSTOMER_RETRIEVE,
                        CONTEXT,
                        "customerId",
                        "cus_1",
                        "expand",
                        "sources",
                        "parameters",
                        Map.of("expand", List.of("tax"))),
                "'parameters' sets 'expand[0]', which overlaps 'expand[0]'");
        assertRefused(
                () -> run(StripeAction.CUSTOMER_CREATE, CONTEXT, "parameters", Map.of("a[b]", "x")),
                "a key of 'parameters' is not a plain, non-blank text without brackets");
    }

    @Test
    void anUnknownBpmnErrorKindIsRefused() {
        assertRefused(
                () -> run(StripeAction.CUSTOMER_CREATE, CONTEXT, "bpmnErrorOn", "DECLINED"),
                "parameter 'bpmnErrorOn' has an unknown value; allowed: [CARD_ERROR, INVALID_REQUEST, NOT_FOUND]");
    }

    @Test
    void anUnknownAccountIsRefused() {
        assertRefused(
                () -> run(StripeAction.CUSTOMER_CREATE, CONTEXT, "account", "other"),
                "Unknown Stripe account in parameter 'account'; configured accounts: [wm]");
    }

    @Test
    void connectorIdsAreUniqueAndPrefixed() {
        assertThat(Arrays.stream(StripeAction.values()).map(StripeAction::id))
                .doesNotHaveDuplicates()
                .allMatch(id -> id.startsWith("stripe-"))
                .hasSize(8);
    }

    @ParameterizedTest
    @EnumSource(StripeAction.class)
    void everyActionDocumentsTheCommonParameters(StripeAction action) {
        assertThat(action.parameterNames()).containsAll(StripeAction.COMMON);
    }

    /**
     * The class "the result copies every top-level text of Stripe's answer": the bound of a write covers the ids and
     * generated texts, the Checkout URL, the client secret (only when it is a result), every text parameter and every
     * text inside the free-form {@code parameters} map.
     */
    @Test
    void theBoundOfAWriteCoversEverySourceOfAResultText() {
        Map<String, Object> none = Map.of();

        assertThat(StripeAction.CUSTOMER_CREATE.longestResultText(none, false)).isEqualTo(255);
        assertThat(StripeAction.REFUND_CREATE.longestResultText(none, false)).isEqualTo(255);
        assertThat(StripeAction.PAYMENT_INTENT_CREATE.longestResultText(none, false))
                .isEqualTo(255);
        assertThat(StripeAction.PAYMENT_INTENT_CREATE.longestResultText(none, true))
                .isEqualTo(512);
        assertThat(StripeAction.CHECKOUT_SESSION_CREATE.longestResultText(none, false))
                .isEqualTo(1024);
        assertThat(StripeAction.CUSTOMER_CREATE.longestResultText(Map.of("description", "d".repeat(300)), false))
                .isEqualTo(300);
        assertThat(StripeAction.CUSTOMER_CREATE.longestResultText(
                        Map.of("parameters", Map.of("statement_descriptor", "s".repeat(400))), false))
                .isEqualTo(400);
        assertThat(StripeAction.REFUND_CREATE.longestResultText(
                        Map.of("parameters", "{\"description\":\"" + "j".repeat(600) + "\"}"), false))
                .isEqualTo(600);
        assertThat(StripeAction.REFUND_CREATE.longestResultText(
                        Map.of("parameters", Map.of("metadata", Map.of("k", "m".repeat(700)))), false))
                .isEqualTo(700);
    }
}
