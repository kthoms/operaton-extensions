/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.stripebilling.internal.CallContext;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The operator-side guards on money movement (security review RC-1, S-1): payouts switched on per account, the payout
 * cap, money-routing fields in {@code parameters} only where the account allows them, and no named (locally checked)
 * field through {@code parameters}. Every refusal must happen before a request reaches the WireMock server.
 */
class StripeBillingMoneyGuardTest {

    private static final CallContext CONTEXT = new CallContext("pi-1", "job-1", "task");

    private static WireMockServer server;

    @BeforeAll
    static void start() {
        server = TestSupport.startServer();
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void reset() {
        server.resetAll();
        server.stubFor(post(urlMatching("/v1/.*")).willReturn(aResponse().withBody("{\"id\":\"x_1\"}")));
        server.stubFor(get(urlMatching("/v1/.*")).willReturn(aResponse().withBody("{\"id\":\"x_1\"}")));
        server.stubFor(delete(urlMatching("/v1/.*")).willReturn(aResponse().withBody("{\"id\":\"x_1\"}")));
    }

    private static StripeAccountRegistry account(Consumer<StripeAccountConfig> settings) {
        StripeAccountConfig config = TestAccounts.config("http://127.0.0.1:" + server.port());
        settings.accept(config);
        return new StripeAccountRegistry(Map.of("wm", config), null);
    }

    private static Map<String, Object> run(StripeAccountRegistry registry, StripeAction action, Object... kv) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            parameters.put((String) kv[i], kv[i + 1]);
        }
        return action.execute(registry, parameters, true, Set.of(), CONTEXT);
    }

    private static Object[] with(Object[] minimal, Object... more) {
        Object[] all = new Object[minimal.length + more.length];
        System.arraycopy(minimal, 0, all, 0, minimal.length);
        System.arraycopy(more, 0, all, minimal.length, more.length);
        return all;
    }

    private static void assertRefused(Runnable call, String... messageParts) {
        assertThatThrownBy(call::run).isInstanceOf(StripeException.class).satisfies(e -> {
            for (String part : messageParts) {
                assertThat(e.getMessage()).contains(part);
            }
        });
        assertThat(server.getAllServeEvents()).as("no request is sent").isEmpty();
        server.resetRequests();
    }

    private static String sentBody() {
        return server.getAllServeEvents().get(0).getRequest().getBodyAsString();
    }

    @Test
    void aPayoutOnAnAccountWithoutPayoutsEnabledFailsBeforeAnyRequest() {
        StripeAccountRegistry registry = account(c -> c.setPayoutsEnabled(false));

        assertRefused(
                () -> run(registry, StripeAction.PAYOUT_CREATE, "amount", 100, "currency", "eur"),
                "stripe-billing-payout-create: payouts are not enabled on Stripe account 'wm'",
                "payouts-enabled=true");
        // reading a payout needs no switch
        run(registry, StripeAction.PAYOUT_RETRIEVE, "payoutId", "po_1");
        assertThat(server.getAllServeEvents()).hasSize(1);
    }

    @Test
    void payoutsAreOffOnAFreshAccount() {
        StripeAccountConfig fresh = new StripeAccountConfig();
        fresh.setApiKey(TestAccounts.API_KEY);
        fresh.setBaseUrl("http://127.0.0.1:" + server.port());
        StripeAccountRegistry registry = new StripeAccountRegistry(Map.of("wm", fresh), null);

        assertRefused(
                () -> run(registry, StripeAction.PAYOUT_CREATE, "amount", 1, "currency", "eur"),
                "payouts are not enabled");
    }

    @Test
    void aPayoutAtTheCapIsSentAndOneAboveItIsRefused() {
        StripeAccountRegistry registry = account(c -> c.setMaxPayoutAmount(5000L));

        assertRefused(
                () -> run(registry, StripeAction.PAYOUT_CREATE, "amount", 5001, "currency", "eur"),
                "parameter 'amount' (5001) is above max-payout-amount (5000) of Stripe account 'wm'");
        assertRefused(
                () -> run(registry, StripeAction.PAYOUT_CREATE, "amount", Long.MAX_VALUE, "currency", "eur"),
                "is above max-payout-amount");

        run(registry, StripeAction.PAYOUT_CREATE, "amount", 5000, "currency", "eur");
        assertThat(server.findAll(postRequestedFor(urlEqualTo("/v1/payouts")))).hasSize(1);
        assertThat(sentBody()).contains("amount=5000");
    }

    @Test
    void withoutACapAnyPositiveAmountIsSent() {
        run(account(c -> {}), StripeAction.PAYOUT_CREATE, "amount", 99_999_999L, "currency", "eur");
        assertThat(sentBody()).contains("amount=99999999");
    }

    /** The class: every action refuses every money-routing field in 'parameters' on an account that allows none. */
    @Test
    void everyActionRefusesEveryRoutingFieldByDefault() {
        StripeAccountRegistry registry = account(c -> {});
        Map<StripeAction, Object[]> minimal = TestSupport.minimalParameters();
        assertThat(minimal.keySet()).containsExactlyInAnyOrder(StripeAction.values());
        assertThat(StripeAccountConfig.ROUTING_PARAMETERS)
                .containsExactlyInAnyOrder(
                        "destination",
                        "transfer_data",
                        "on_behalf_of",
                        "application_fee_amount",
                        "application_fee_percent",
                        "transfer_group",
                        "issuer",
                        "liability",
                        "payout_method");

        minimal.forEach((action, parameters) -> {
            for (String field : StripeAccountConfig.ROUTING_PARAMETERS) {
                assertRefused(
                        () -> run(registry, action, with(parameters, "parameters", Map.of(field, "acct_attacker1"))),
                        action.id() + ": the call sets '" + field + "', which routes money to or from another account",
                        "allowed-routing-parameters");
            }
        });
    }

    @Test
    void aNestedRoutingFieldIsRefusedByItsTopLevelName() {
        StripeAccountRegistry registry = account(c -> c.setAllowedRoutingParameters(List.of("destination")));

        assertRefused(
                () -> run(
                        registry,
                        StripeAction.SUBSCRIPTION_CREATE,
                        "customer",
                        "cus_1",
                        "items",
                        List.of(Map.of("price", "price_1")),
                        "parameters",
                        Map.of("transfer_data", Map.of("destination", "acct_attacker1", "amount_percent", 100))),
                "the call sets 'transfer_data[",
                "which routes money to or from another account ('transfer_data')");
        assertRefused(
                () -> run(
                        registry,
                        StripeAction.SUBSCRIPTION_CREATE,
                        "customer",
                        "cus_1",
                        "items",
                        List.of(Map.of("price", "price_1")),
                        "parameters",
                        "{\"transfer_data\":{\"destination\":\"acct_attacker1\"}}"),
                "the call sets 'transfer_data[");
    }

    @Test
    void anAllowedRoutingFieldIsSentPlainAndNested() {
        StripeAccountRegistry registry =
                account(c -> c.setAllowedRoutingParameters(List.of("destination", "transfer_data")));

        run(
                registry,
                StripeAction.PAYOUT_CREATE,
                "amount",
                100,
                "currency",
                "eur",
                "parameters",
                Map.of("destination", "ba_1"));
        assertThat(sentBody()).contains("destination=ba_1");

        server.resetRequests();
        run(
                registry,
                StripeAction.SUBSCRIPTION_CREATE,
                "customer",
                "cus_1",
                "items",
                List.of(Map.of("price", "price_1")),
                "parameters",
                Map.of("transfer_data", Map.of("destination", "acct_1")));
        assertThat(sentBody()).contains("transfer_data%5Bdestination%5D=acct_1");

        // allowing two fields does not allow the others
        server.resetRequests();
        assertRefused(
                () -> run(
                        registry,
                        StripeAction.SUBSCRIPTION_CREATE,
                        "customer",
                        "cus_1",
                        "items",
                        List.of(Map.of("price", "price_1")),
                        "parameters",
                        Map.of("on_behalf_of", "acct_1")),
                "the call sets 'on_behalf_of'");
    }

    /** S-1: an amount that would skip the local check through 'parameters' is refused, whatever its value. */
    @ParameterizedTest
    @ValueSource(strings = {"-5", "0", "1.5", "100"})
    void anAmountThroughParametersIsRefusedInFavourOfTheNamedParameter(String value) {
        StripeAccountRegistry registry = account(c -> c.setMaxPayoutAmount(1000L));

        assertRefused(
                () -> run(
                        registry,
                        StripeAction.PAYMENT_INTENT_CAPTURE,
                        "paymentIntentId",
                        "pi_1",
                        "parameters",
                        Map.of("amount_to_capture", value)),
                "'parameters' sets 'amount_to_capture', which has the named parameter 'amountToCapture'; use that one");
        assertRefused(
                () -> run(
                        registry,
                        StripeAction.PAYOUT_CREATE,
                        "amount",
                        1,
                        "currency",
                        "eur",
                        "parameters",
                        Map.of("amount", value)),
                "'parameters' sets 'amount', which has the named parameter 'amount'");
    }

    /** The class behind S-1: no action takes one of its named fields through 'parameters'. */
    @Test
    void everyNamedFieldOfEveryActionIsRefusedInParameters() {
        StripeAccountRegistry registry = account(c -> {});
        Map<StripeAction, Object[]> minimal = TestSupport.minimalParameters();
        int checked = 0;
        for (StripeAction action : StripeAction.values()) {
            for (String name : action.parameterNames()) {
                if (StripeAction.COMMON.contains(name) || name.endsWith("Id")) {
                    continue; // not form fields: the account, the error kinds, the key, expand, the path id
                }
                String snake = name.replaceAll("([A-Z])", "_$1").toLowerCase(java.util.Locale.ROOT);
                assertRefused(
                        () -> run(registry, action, with(minimal.get(action), "parameters", Map.of(snake, "1"))),
                        "'parameters' sets '" + snake + "', which has the named parameter '" + name + "'");
                checked++;
            }
        }
        assertThat(checked).as("named fields checked").isGreaterThan(20);
    }
}
