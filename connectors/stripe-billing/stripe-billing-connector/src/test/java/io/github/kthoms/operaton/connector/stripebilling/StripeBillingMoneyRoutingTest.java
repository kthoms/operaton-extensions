/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from connectors/stripe (StripeMoneyRoutingTest, same authors, Apache-2.0) for the actions of this
 * connector; the redirect-URL cases are dropped because no endpoint here takes a redirect URL.
 */
package io.github.kthoms.operaton.connector.stripebilling;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.stripebilling.internal.CallContext;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The money-routing guard for every write: a routing field is refused at any nesting level, in any letter case, in
 * {@code parameters} and inside a named structured parameter, unless the account allows it; {@code metadata} keys are
 * free; an account that allows routing is reachable only as the default account. A refusal fails before any request
 * (the WireMock server stays unvisited) and names the field, never the value.
 */
class StripeBillingMoneyRoutingTest {

    private static final CallContext CONTEXT = new CallContext("pi-1", "job-1", "task");
    private static final String SECRET_VALUE = "acct_SECRETVALUE";

    private static WireMockServer server;
    private static StripeAccountRegistry registry;

    @BeforeAll
    static void start() {
        server = TestSupport.startServer();
        String url = "http://127.0.0.1:" + server.port();
        StripeAccountConfig closed = TestAccounts.config(url);
        StripeAccountConfig open = TestAccounts.config(url);
        open.setAllowedRoutingParameters(new ArrayList<>(StripeAccountConfig.ROUTING_PARAMETERS));
        registry = new StripeAccountRegistry(Map.of("closed", closed, "open", open), "open");
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void reset() {
        server.resetAll();
        server.stubFor(post(anyUrl()).willReturn(aResponse().withBody("{\"id\":\"obj_1\"}")));
        server.stubFor(delete(anyUrl()).willReturn(aResponse().withBody("{\"id\":\"obj_1\"}")));
        server.stubFor(get(anyUrl()).willReturn(aResponse().withBody("{\"id\":\"obj_1\"}")));
    }

    static Stream<StripeAction> writes() {
        return Arrays.stream(StripeAction.values()).filter(StripeAction::changesStripe);
    }

    @Test
    void everyWriteHasBaseParameters() {
        assertThat(TestSupport.minimalParameters().keySet()).containsExactlyInAnyOrder(StripeAction.values());
        assertThat(writes().toList())
                .contains(
                        StripeAction.SUBSCRIPTION_CREATE,
                        StripeAction.SUBSCRIPTION_UPDATE,
                        StripeAction.SUBSCRIPTION_CANCEL,
                        StripeAction.SUBSCRIPTION_CANCEL_AT_PERIOD_END,
                        StripeAction.PAYMENT_INTENT_CAPTURE,
                        StripeAction.PAYMENT_INTENT_CANCEL,
                        StripeAction.PAYOUT_CREATE)
                .doesNotContain(StripeAction.SUBSCRIPTION_RETRIEVE, StripeAction.PAYOUT_RETRIEVE);
    }

    private static Map<String, Object> run(StripeAction action, String account, Map<String, Object> extra) {
        Object[] minimal = TestSupport.minimalParameters().get(action);
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < minimal.length; i += 2) {
            parameters.put((String) minimal[i], minimal[i + 1]);
        }
        parameters.putAll(extra);
        if (!account.equals("open")) {
            // "open" allows routing and is the default account: it is reached only by leaving 'account' out
            parameters.put("account", account);
        }
        return action.execute(registry, parameters, true, Set.of(), CONTEXT);
    }

    private static void assertRefused(Runnable call, String... messageParts) {
        assertThatThrownBy(call::run)
                .isInstanceOf(StripeException.class)
                .hasMessageContainingAll(messageParts)
                .hasMessageNotContaining(SECRET_VALUE);
        assertThat(server.getAllServeEvents()).as("no request is sent").isEmpty();
    }

    /** Every write x every routing field x the ways to write its name in {@code parameters}. */
    static Stream<Arguments> routingCases() {
        List<Arguments> cases = new ArrayList<>();
        writes().forEach(action -> {
            for (String field : StripeAccountConfig.ROUTING_PARAMETERS) {
                cases.add(Arguments.of(action, field, Map.of(field, SECRET_VALUE), field));
                cases.add(Arguments.of(
                        action,
                        field,
                        Map.of(field.toUpperCase(Locale.ROOT), SECRET_VALUE),
                        field.toUpperCase(Locale.ROOT)));
                cases.add(Arguments.of(
                        action, field, Map.of(field, Map.of("destination", SECRET_VALUE)), field + "[destination]"));
                cases.add(Arguments.of(
                        action,
                        field,
                        Map.of("subscription_data", Map.of(field, SECRET_VALUE)),
                        "subscription_data[" + field + "]"));
                cases.add(Arguments.of(
                        action,
                        field,
                        Map.of("invoice_settings", Map.of("items", List.of(Map.of(field, SECRET_VALUE)))),
                        "invoice_settings[items][0][" + field + "]"));
            }
        });
        return cases.stream();
    }

    @ParameterizedTest(name = "{0} {3}")
    @MethodSource("routingCases")
    void aRoutingFieldInParametersIsRefusedByDefault(
            StripeAction action, String field, Map<String, Object> parameters, String key) {
        assertRefused(
                () -> run(action, "closed", Map.of("parameters", parameters)),
                action.id(),
                "'" + key,
                "allowed-routing-parameters");
    }

    @ParameterizedTest(name = "{0} {3}")
    @MethodSource("routingCases")
    void aRoutingFieldInParametersIsSentWhenTheAccountAllowsIt(
            StripeAction action, String field, Map<String, Object> parameters, String key) {
        // names are compared ignoring case, so an allowed field is allowed in any spelling
        run(action, "open", Map.of("parameters", parameters));
        assertThat(server.getAllServeEvents())
                .singleElement()
                .satisfies(event -> assertThat(URLDecoder.decode(
                                event.getRequest().getUrl() + "&"
                                        + event.getRequest().getBodyAsString(),
                                StandardCharsets.UTF_8))
                        .contains(key + "=" + SECRET_VALUE));
    }

    /** The named structured parameters: {@code items} on the subscription writes. */
    static Stream<Arguments> namedObjectCases() {
        List<Arguments> cases = new ArrayList<>();
        for (StripeAction action : List.of(StripeAction.SUBSCRIPTION_CREATE, StripeAction.SUBSCRIPTION_UPDATE)) {
            for (String field : StripeAccountConfig.ROUTING_PARAMETERS) {
                for (String spelling : List.of(field, field.toUpperCase(Locale.ROOT))) {
                    cases.add(Arguments.of(action, Map.of(spelling, SECRET_VALUE), "items[0][" + spelling + "]"));
                    cases.add(Arguments.of(
                            action,
                            Map.of("price_data", Map.of(spelling, Map.of("destination", SECRET_VALUE))),
                            "items[0][price_data][" + spelling + "][destination]"));
                }
            }
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{0} {2}")
    @MethodSource("namedObjectCases")
    void aRoutingFieldInANamedObjectParameterIsRefusedAfterFlattening(
            StripeAction action, Map<String, Object> item, String key) {
        Map<String, Object> entry = new HashMap<>(item);
        entry.put("price", "price_1");
        assertRefused(
                () -> run(action, "closed", Map.of("items", List.of(entry))), action.id(), "'" + key, "routes money");
        server.resetRequests();
        run(action, "open", Map.of("items", List.of(entry)));
        assertThat(server.getAllServeEvents()).hasSize(1);
    }

    @Test
    void anAllowListNamesSingleFieldsNotAll() {
        StripeAccountConfig some = TestAccounts.config("http://127.0.0.1:" + server.port());
        some.setAllowedRoutingParameters(List.of("transfer_data"));
        StripeAccountRegistry partial = new StripeAccountRegistry(Map.of("some", some), "some");
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("customer", "cus_1");
        parameters.put("items", List.of(Map.of("price", "price_1")));
        parameters.put("parameters", Map.of("transfer_data", Map.of("destination", SECRET_VALUE)));
        assertThatCode(() -> StripeAction.SUBSCRIPTION_CREATE.execute(partial, parameters, true, Set.of(), CONTEXT))
                .doesNotThrowAnyException();
        server.resetRequests();
        parameters.put("parameters", Map.of("on_behalf_of", SECRET_VALUE));
        assertRefused(
                () -> StripeAction.SUBSCRIPTION_CREATE.execute(partial, parameters, true, Set.of(), CONTEXT),
                "'on_behalf_of'");

        // allowing the part does not allow the field it sits in
        StripeAccountConfig part = TestAccounts.config("http://127.0.0.1:" + server.port());
        part.setAllowedRoutingParameters(List.of("destination"));
        StripeAccountRegistry onlyDestination = new StripeAccountRegistry(Map.of("part", part), "part");
        parameters.put("parameters", Map.of("transfer_data", Map.of("destination", SECRET_VALUE)));
        assertRefused(
                () -> StripeAction.SUBSCRIPTION_CREATE.execute(onlyDestination, parameters, true, Set.of(), CONTEXT),
                "'transfer_data[destination]'",
                "('transfer_data')");
    }

    @Test
    void metadataKeysAreFreeNamesNotRoutingFields() {
        run(StripeAction.PAYOUT_CREATE, "closed", Map.of("metadata", Map.of("destination", "warehouse-3")));
        run(StripeAction.PAYOUT_CREATE, "closed", Map.of("metadata", Map.of("DESTINATION", "warehouse-3")));
        run(StripeAction.PAYMENT_INTENT_CAPTURE, "closed", Map.of("metadata", Map.of("transfer_group", "g")));
        run(
                StripeAction.SUBSCRIPTION_CREATE,
                "closed",
                Map.of("items", List.of(Map.of("price", "price_1", "metadata", Map.of("transfer_data", "x")))));
        run(StripeAction.SUBSCRIPTION_UPDATE, "closed", Map.of("metadata", Map.of("on_behalf_of", "x")));
        assertThat(server.getAllServeEvents()).hasSize(5);
    }

    @Test
    void aBracketedKeyInParametersIsRefused() {
        assertRefused(
                () -> run(
                        StripeAction.PAYOUT_CREATE,
                        "open",
                        Map.of("parameters", Map.of("transfer_data[destination]", SECRET_VALUE))),
                "without brackets");
    }

    @Test
    void aRoutingAccountIsRefusedWhenACallNamesIt() {
        // the name may be a process variable: naming "open" is refused, leaving 'account' out reaches it
        for (StripeAction action : writes().toList()) {
            Map<String, Object> named = new HashMap<>();
            named.put("account", "open");
            assertRefused(
                    () -> {
                        Object[] minimal = TestSupport.minimalParameters().get(action);
                        for (int i = 0; i < minimal.length; i += 2) {
                            named.put((String) minimal[i], minimal[i + 1]);
                        }
                        action.execute(registry, named, true, Set.of(), CONTEXT);
                    },
                    "'open'",
                    "default account");
        }
        run(StripeAction.SUBSCRIPTION_CANCEL, "closed", Map.of());
        assertThat(server.getAllServeEvents()).hasSize(1);
    }

    @Test
    void aRoutingAccountThatIsNotTheDefaultStopsStartup() {
        String url = "http://127.0.0.1:" + server.port();
        StripeAccountConfig closed = TestAccounts.config(url);
        StripeAccountConfig open = TestAccounts.config(url);
        open.setAllowedRoutingParameters(List.of("transfer_data"));
        Map<String, StripeAccountConfig> both = Map.of("closed", closed, "open", open);
        assertThatThrownBy(() -> new StripeAccountRegistry(both, "closed"))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("'open'")
                .hasMessageContaining("must be the default-account");
        assertThatThrownBy(() -> new StripeAccountRegistry(both, null))
                .hasMessageContaining("must be the default-account");
        assertThatCode(() -> new StripeAccountRegistry(both, "open")).doesNotThrowAnyException();
        assertThatCode(() -> new StripeAccountRegistry(Map.of("open", open), null))
                .doesNotThrowAnyException();
    }

    @Test
    void anEmptyEntryInAnAllowListStopsStartupNamingTheProperty() {
        StripeAccountConfig config = TestAccounts.config("http://127.0.0.1:1");
        config.setAllowedRoutingParameters(Arrays.asList("transfer_data", null));
        assertThatThrownBy(() -> config.validate("x"))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("allowed-routing-parameters must not contain an empty entry");
        config.setAllowedRoutingParameters(null);
        assertThatThrownBy(() -> config.validate("x"))
                .hasMessageContaining("allowed-routing-parameters must not be null");
        config.setAllowedRoutingParameters(List.of("Transfer_Data"));
        assertThatThrownBy(() -> config.validate("x")).hasMessageContaining("allowed-routing-parameters lists a name");
        assertThatThrownBy(() -> new StripeAccountRegistry(Map.of("x", config), null))
                .isInstanceOf(StripeException.class);
    }
}
