/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.stripe.internal.CallContext;
import io.github.kthoms.operaton.connector.stripe.internal.StripeAction;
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
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The money-routing and redirect guards, for every write: a money-routing field in {@code parameters} is refused
 * unless the account allows it, and a redirect URL must lie under an allowed prefix of the account. A refusal fails
 * before any request (the WireMock server stays unvisited) and names the field, never the value.
 */
class StripeMoneyRoutingTest {

    private static final CallContext CONTEXT = new CallContext("pi-1", "job-1", "task");
    private static final String SECRET_VALUE = "acct_SECRETVALUE";
    private static final String ALLOWED_PREFIX = "https://shop.example.com/ok";

    private static WireMockServer server;
    private static StripeAccountRegistry registry;

    /** The parameters each write needs besides the ones under test; a new write without an entry fails here. */
    private static final Map<StripeAction, Map<String, Object>> BASE = Map.of(
            StripeAction.CUSTOMER_CREATE, Map.of(),
            StripeAction.PAYMENT_INTENT_CREATE, Map.of("amount", 100, "currency", "eur"),
            StripeAction.REFUND_CREATE, Map.of("paymentIntent", "pi_1"),
            StripeAction.CHECKOUT_SESSION_CREATE, Map.of("mode", "payment"));

    @BeforeAll
    static void start() {
        server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        String url = "http://localhost:" + server.port();
        StripeAccountConfig closed = TestAccounts.config(url);
        closed.setAllowedRedirectUrls(List.of());
        StripeAccountConfig open = TestAccounts.config(url);
        open.setAllowedRoutingParameters(new ArrayList<>(StripeAccountConfig.ROUTING_PARAMETERS));
        open.setAllowedRedirectUrls(List.of(ALLOWED_PREFIX));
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
    }

    static Stream<StripeAction> writes() {
        return Arrays.stream(StripeAction.values()).filter(StripeAction::changesStripe);
    }

    @Test
    void everyWriteHasBaseParameters() {
        assertThat(BASE.keySet()).containsExactlyInAnyOrderElementsOf(writes().toList());
    }

    private static Map<String, Object> run(StripeAction action, String account, Map<String, Object> extra) {
        Map<String, Object> parameters = new HashMap<>(BASE.get(action));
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

    /** Every write × every routing field × the ways to write its name in {@code parameters}. */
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
                        Map.of("payment_intent_data", Map.of(field, SECRET_VALUE)),
                        "payment_intent_data[" + field + "]"));
                cases.add(Arguments.of(
                        action,
                        field,
                        Map.of("subscription_data", Map.of("items", List.of(Map.of(field, SECRET_VALUE)))),
                        "subscription_data[items][0][" + field + "]"));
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
                .satisfies(event -> assertThat(
                                URLDecoder.decode(event.getRequest().getBodyAsString(), StandardCharsets.UTF_8))
                        .contains(key + "=" + SECRET_VALUE));
    }

    @Test
    void anAllowListNamesSingleFieldsNotAll() {
        StripeAccountConfig some = TestAccounts.config("http://localhost:" + server.port());
        some.setAllowedRoutingParameters(List.of("transfer_data"));
        StripeAccountRegistry partial = new StripeAccountRegistry(Map.of("some", some), "some");
        Map<String, Object> parameters = new HashMap<>(BASE.get(StripeAction.PAYMENT_INTENT_CREATE));
        parameters.put("parameters", Map.of("transfer_data", Map.of("destination", SECRET_VALUE)));
        assertThatCode(() -> StripeAction.PAYMENT_INTENT_CREATE.execute(partial, parameters, true, Set.of(), CONTEXT))
                .doesNotThrowAnyException();
        server.resetAll();
        server.stubFor(post(anyUrl()).willReturn(aResponse().withBody("{\"id\":\"obj_1\"}")));
        parameters.put("parameters", Map.of("on_behalf_of", SECRET_VALUE));
        assertRefused(
                () -> StripeAction.PAYMENT_INTENT_CREATE.execute(partial, parameters, true, Set.of(), CONTEXT),
                "'on_behalf_of'");

        // allowing the part does not allow the field it sits in
        StripeAccountConfig part = TestAccounts.config("http://localhost:" + server.port());
        part.setAllowedRoutingParameters(List.of("destination"));
        StripeAccountRegistry onlyDestination = new StripeAccountRegistry(Map.of("part", part), "part");
        parameters.put("parameters", Map.of("transfer_data", Map.of("destination", SECRET_VALUE)));
        assertRefused(
                () -> StripeAction.PAYMENT_INTENT_CREATE.execute(onlyDestination, parameters, true, Set.of(), CONTEXT),
                "'transfer_data[destination]'",
                "('transfer_data')");
    }

    @Test
    void metadataKeysAreFreeNamesNotRoutingFields() {
        run(
                StripeAction.PAYMENT_INTENT_CREATE,
                "closed",
                Map.of("parameters", Map.of("metadata", Map.of("destination", "warehouse-3"))));
        assertThat(server.getAllServeEvents()).hasSize(1);
    }

    @Test
    void aBracketedKeyInParametersIsRefused() {
        assertRefused(
                () -> run(
                        StripeAction.PAYMENT_INTENT_CREATE,
                        "open",
                        Map.of("parameters", Map.of("transfer_data[destination]", SECRET_VALUE))),
                "without brackets");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://shop.example.com/ok",
                "https://shop.example.com/ok/",
                "https://shop.example.com/ok/done",
                "https://shop.example.com/ok?session_id={CHECKOUT_SESSION_ID}",
                "https://shop.example.com/ok#paid",
                "HTTPS://SHOP.EXAMPLE.COM/ok",
                "https://shop.example.com:443/ok"
            })
    void aRedirectUrlUnderTheAllowedPrefixIsSent(String url) {
        run(StripeAction.CHECKOUT_SESSION_CREATE, "open", Map.of("successUrl", url, "cancelUrl", url));
        run(StripeAction.PAYMENT_INTENT_CREATE, "open", Map.of("returnUrl", url));
        run(StripeAction.CHECKOUT_SESSION_CREATE, "open", Map.of("parameters", Map.of("return_url", url)));
        assertThat(server.getAllServeEvents()).hasSize(3);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://evil.example/ok",
                "http://shop.example.com/ok",
                "https://shop.example.com@evil.example/ok",
                "https://shop.example.com:443@evil.example/ok",
                "https://user:pw@shop.example.com/ok",
                "https://shop.example.com/okay",
                "https://shop.example.com/",
                "https://shop.example.com",
                "https://shop.example.com/OK",
                "https://shop.example.com/ok/../admin",
                "https://shop.example.com/ok/..;/admin",
                "https://shop.example.com/ok;x/../admin",
                "https://shop.example.com/ok/a%3Bb",
                "https://shop.example.com/ok/./x",
                "https://shop.example.com/ok/%2e%2e/admin",
                "https://shop.example.com/ok%2F..%2Fadmin",
                "https://shop.example.com\\@evil.example/ok",
                "https://shop.example.com.evil.example/ok",
                "https://evil.example/https://shop.example.com/ok",
                "https://%73hop.example.com/ok",
                "https://shöp.example.com/ok",
                "https://shop.example.com:8443/ok",
                "https://[::1]/ok",
                " https://shop.example.com/ok",
                "//shop.example.com/ok",
                "javascript:alert(1)//shop.example.com/ok",
                "not a url"
            })
    void aRedirectUrlOutsideTheAllowedPrefixIsRefused(String url) {
        assertRefused(
                () -> run(StripeAction.CHECKOUT_SESSION_CREATE, "open", Map.of("successUrl", url)),
                "parameter 'successUrl'",
                "allowed-redirect-urls");
        assertRefused(
                () -> run(StripeAction.CHECKOUT_SESSION_CREATE, "open", Map.of("cancelUrl", url)),
                "parameter 'cancelUrl'");
        assertRefused(
                () -> run(StripeAction.PAYMENT_INTENT_CREATE, "open", Map.of("returnUrl", url)),
                "parameter 'returnUrl'");
        for (String field : StripeAccountConfig.REDIRECT_PARAMETERS) {
            assertRefused(
                    () -> run(StripeAction.CUSTOMER_CREATE, "open", Map.of("parameters", Map.of(field, url))),
                    "'parameters' entry '" + field + "'");
            assertRefused(
                    () -> run(
                            StripeAction.CHECKOUT_SESSION_CREATE,
                            "open",
                            Map.of("parameters", Map.of("payment_method_options", Map.of("x", Map.of(field, url))))),
                    "'parameters' entry 'payment_method_options[x][" + field + "]'");
        }
    }

    @Test
    void everyRedirectUrlIsRefusedWhenTheAccountListsNone() {
        assertRefused(
                () -> run(StripeAction.CHECKOUT_SESSION_CREATE, "closed", Map.of("successUrl", ALLOWED_PREFIX)),
                "parameter 'successUrl'",
                "allowed-redirect-urls");
        assertRefused(
                () -> run(StripeAction.PAYMENT_INTENT_CREATE, "closed", Map.of("returnUrl", ALLOWED_PREFIX)),
                "parameter 'returnUrl'");
    }

    @Test
    void aRefusedRedirectUrlIsNotEchoed() {
        String url = "https://evil.example/ok?token=" + SECRET_VALUE;
        assertRefused(() -> run(StripeAction.CHECKOUT_SESSION_CREATE, "open", Map.of("successUrl", url)), "successUrl");
    }

    @Test
    void theConfigurationRefusesUnknownRoutingNamesAndInvalidPrefixes() {
        StripeAccountConfig config = TestAccounts.config("http://localhost:1");
        config.setAllowedRoutingParameters(List.of("Transfer_Data"));
        assertThatThrownBy(() -> config.validate("x")).hasMessageContaining("allowed-routing-parameters lists a name");
        config.setAllowedRoutingParameters(null);
        assertThatThrownBy(() -> config.validate("x")).hasMessageContaining("allowed-routing-parameters must not");
        config.setAllowedRoutingParameters(List.of());
        for (String prefix : List.of(
                "http://shop.example.com/ok",
                "https://user@shop.example.com/ok",
                "https://shop.example.com/ok?x=1",
                "https://shop.example.com/ok#x",
                "https://%73hop.example.com/",
                "shop.example.com/ok")) {
            config.setAllowedRedirectUrls(List.of(prefix));
            assertThatThrownBy(() -> config.validate("x"))
                    .as(prefix)
                    .hasMessageContaining("allowed-redirect-urls[0] must be an https URL")
                    .hasMessageNotContaining(prefix);
        }
        config.setAllowedRedirectUrls(null);
        assertThatThrownBy(() -> config.validate("x")).hasMessageContaining("allowed-redirect-urls must not");
        config.setAllowedRedirectUrls(List.of("https://shop.example.com", "https://shop.example.com:8443/a/"));
        assertThatCode(() -> config.validate("x")).doesNotThrowAnyException();
    }

    @Test
    void theDefaultsAllowNoRoutingAndNoRedirect() {
        StripeAccountConfig config = new StripeAccountConfig();
        assertThat(config.getAllowedRoutingParameters()).isEmpty();
        assertThat(config.getAllowedRedirectUrls()).isEmpty();
    }

    @Test
    void aRoutingAccountIsRefusedWhenACallNamesIt() {
        // the name may be a process variable: naming "open" is refused, leaving 'account' out reaches it
        Map<String, Object> parameters = new HashMap<>(BASE.get(StripeAction.CUSTOMER_CREATE));
        parameters.put("account", "open");
        assertRefused(
                () -> StripeAction.CUSTOMER_CREATE.execute(registry, parameters, true, Set.of(), CONTEXT),
                "'open'",
                "default account");
        parameters.put("account", "closed");
        StripeAction.CUSTOMER_CREATE.execute(registry, parameters, true, Set.of(), CONTEXT);
        assertThat(server.getAllServeEvents()).hasSize(1);
    }

    @Test
    void aRoutingAccountThatIsNotTheDefaultStopsStartup() {
        String url = "http://localhost:" + server.port();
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
    void aRoutingFieldInANamedObjectParameterIsRefusedButMetadataIsFree() {
        assertRefused(
                () -> run(
                        StripeAction.CHECKOUT_SESSION_CREATE,
                        "closed",
                        Map.of("lineItems", List.of(Map.of("transfer_data", Map.of("destination", SECRET_VALUE))))),
                "line_items[0][transfer_data][destination]");
        run(StripeAction.CUSTOMER_CREATE, "closed", Map.of("metadata", Map.of("destination", "warehouse-3")));
        assertThat(server.getAllServeEvents()).hasSize(1);
    }

    @Test
    void anEmptyEntryInAnAllowListStopsStartupNamingTheProperty() {
        StripeAccountConfig config = TestAccounts.config("http://localhost:1");
        config.setAllowedRoutingParameters(Arrays.asList("transfer_data", null));
        assertThatThrownBy(() -> config.validate("x"))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("allowed-routing-parameters must not contain an empty entry");
        config.setAllowedRoutingParameters(List.of());
        config.setAllowedRedirectUrls(Arrays.asList("https://shop.example.com", null));
        assertThatThrownBy(() -> config.validate("x"))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("allowed-redirect-urls[1] must not be empty");
    }
}
