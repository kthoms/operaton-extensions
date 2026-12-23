/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import io.github.kthoms.operaton.connector.openbanking.internal.CallContext;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;
import io.github.kthoms.operaton.connector.openbanking.internal.Sleeper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * WireMock plays the two providers, in the response shapes of their public API references:
 * GoCardless Bank Account Data https://bankaccountdata.gocardless.com/api/v2/swagger.json and
 * Tink https://docs.tink.com/api . Started once per JVM, before any engine is built. All values are throwaway
 * test values.
 */
final class Stubs {

    static final WireMockServer WIREMOCK;

    /** The instant the unit tests' clock stands at. */
    static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    static final String SECRET_ID = "test-secret-id-0000";
    static final String SECRET_KEY = "test-secret-key-0000";
    static final String CLIENT_ID = "test-client-id-0000";
    static final String CLIENT_SECRET = "test-client-secret-0000";
    static final String GC_ACCESS = "gc-access-token-aaaa";
    static final String TINK_CLIENT_TOKEN = "tink-client-token-bbbb";
    static final String TINK_USER_TOKEN = "tink-user-token-cccc";

    static final String REQ = "8126e9fb-93c9-4228-937c-68f0383c2df7";
    static final String AGR = "2dea1b84-97b0-4cb4-8805-302c227587c8";
    static final String ACC = "3fa85f64-5717-4562-b3fc-2c963f66afa6";
    static final String INST = "SANDBOXFINANCE_SFIN0000";

    /** The allowed redirect URLs of the test connections: the redirects the tests use, nothing else. */
    static final List<String> ALLOWED_REDIRECTS = List.of("https://app.example.com/", "https://a.example/");

    static {
        WIREMOCK = new WireMockServer(wireMockConfig().dynamicPort());
        WIREMOCK.start();
        Runtime.getRuntime().addShutdownHook(new Thread(WIREMOCK::stop));
    }

    private Stubs() {}

    static String url() {
        return "http://localhost:" + WIREMOCK.port();
    }

    static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody(body);
    }

    // ---- configuration and execution helpers

    static OpenBankingConfig gocardless() {
        OpenBankingConfig config = new OpenBankingConfig();
        config.setProvider(OpenBankingConfig.Provider.GOCARDLESS);
        config.setSecretId(SECRET_ID);
        config.setSecretKey(SECRET_KEY);
        return fast(config);
    }

    static OpenBankingConfig tink() {
        OpenBankingConfig config = new OpenBankingConfig();
        config.setProvider(OpenBankingConfig.Provider.TINK);
        config.setClientId(CLIENT_ID);
        config.setClientSecret(CLIENT_SECRET);
        config.setMarket("DE");
        return fast(config);
    }

    private static OpenBankingConfig fast(OpenBankingConfig config) {
        config.setTestBaseUrl(url());
        config.setRetryDelay(Duration.ofMillis(10));
        config.setMaxRetryWait(Duration.ofSeconds(2));
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setAllowedRedirectUrls(new ArrayList<>(ALLOWED_REDIRECTS));
        return config;
    }

    /** The sleeper that records what it was asked to wait. */
    static final class RecordingSleeper implements Sleeper {
        final List<Duration> waits = new ArrayList<>();

        @Override
        public void sleep(Duration duration) {
            waits.add(duration);
        }
    }

    static OpenBankingRegistry registry(String name, OpenBankingConfig config, RecordingSleeper sleeper) {
        return new OpenBankingRegistry(Map.of(name, config), null, 2000, sleeper, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    static OpenBankingRegistry registry(OpenBankingConfig config) {
        return registry("bank", config, new RecordingSleeper());
    }

    static Map<String, Object> run(OpenBankingRegistry registry, OpenBankingAction action, Object... namesAndValues) {
        return run(registry, action, CallContext.none(), namesAndValues);
    }

    static Map<String, Object> run(
            OpenBankingRegistry registry, OpenBankingAction action, CallContext call, Object... namesAndValues) {
        Map<String, Object> parameters = new java.util.HashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            parameters.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return action.execute(registry, parameters, Set.of(), call);
    }

    // ---- GoCardless

    static MappingBuilder gcTokenMapping() {
        return post(urlPathEqualTo("/api/v2/token/new/"))
                .willReturn(json(
                        200,
                        "{\"access\":\"" + GC_ACCESS + "\",\"access_expires\":86400,"
                                + "\"refresh\":\"gc-refresh-token-dddd\",\"refresh_expires\":2592000}"));
    }

    static void gcToken() {
        WIREMOCK.stubFor(gcTokenMapping());
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v2/token/refresh/"))
                .willReturn(json(200, "{\"access\":\"" + GC_ACCESS + "\",\"access_expires\":86400}")));
    }

    static String requisition(String id, String status, String reference, List<String> accounts) {
        return "{\"id\":\"" + id + "\",\"created\":\"2026-05-01T10:00:00.000000Z\","
                + "\"redirect\":\"https://app.example.com/consent/done\",\"status\":\"" + status + "\","
                + "\"institution_id\":\"" + INST + "\",\"agreement\":\"" + AGR + "\","
                + (reference == null ? "" : "\"reference\":\"" + reference + "\",")
                + "\"accounts\":["
                + String.join(",", accounts.stream().map(a -> "\"" + a + "\"").toList()) + "],"
                + "\"user_language\":\"EN\",\"link\":\"https://ob.gocardless.com/psd2/start/" + id + "/" + INST + "\","
                + "\"ssn\":null,\"account_selection\":false,\"redirect_immediate\":false}";
    }

    static void gcRequisition(String id, String status, String reference, List<String> accounts) {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/" + id + "/"))
                .willReturn(json(200, requisition(id, status, reference, accounts))));
    }

    static void gcAgreement(String accepted, int validDays) {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/agreements/enduser/" + AGR + "/"))
                .willReturn(json(
                        200,
                        "{\"id\":\"" + AGR + "\",\"created\":\"2026-05-01T10:00:00.000000Z\",\"institution_id\":\""
                                + INST + "\",\"max_historical_days\":90,\"access_valid_for_days\":" + validDays
                                + ",\"access_scope\":[\"balances\",\"details\",\"transactions\"],\"accepted\":"
                                + (accepted == null ? "null" : "\"" + accepted + "\"") + "}")));
    }

    static void gcEmptyRequisitionList() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(200, "{\"count\":0,\"next\":null,\"previous\":null,\"results\":[]}")));
    }

    static void gcCreateAgreement() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v2/agreements/enduser/"))
                .willReturn(json(
                        201,
                        "{\"id\":\"" + AGR + "\",\"created\":\"2026-06-01T12:00:00.000000Z\",\"institution_id\":\""
                                + INST + "\",\"max_historical_days\":90,\"access_valid_for_days\":90,"
                                + "\"access_scope\":[\"balances\",\"details\",\"transactions\"],\"accepted\":null}")));
    }

    static void gcCreateRequisition(String reference) {
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(201, requisition(REQ, "CR", reference, List.of()))));
    }

    static final String GC_BALANCES = "{\"balances\":[{\"balanceAmount\":{\"amount\":\"1305.50\",\"currency\":\"EUR\"},"
            + "\"balanceType\":\"closingBooked\",\"referenceDate\":\"2026-05-31\"},"
            + "{\"balanceAmount\":{\"amount\":\"1200.00\",\"currency\":\"EUR\"},\"balanceType\":\"interimAvailable\","
            + "\"referenceDate\":\"2026-06-01\"}]}";

    static final String GC_TRANSACTIONS = "{\"transactions\":{\"booked\":["
            + "{\"transactionId\":\"t1\",\"bookingDate\":\"2026-05-30\",\"valueDate\":\"2026-05-30\","
            + "\"transactionAmount\":{\"currency\":\"EUR\",\"amount\":\"-45.10\"},\"creditorName\":\"Grocer\","
            + "\"remittanceInformationUnstructured\":\"Card payment\",\"endToEndId\":\"e2e-1\"},"
            + "{\"transactionId\":\"t2\",\"bookingDate\":\"2026-05-29\",\"valueDate\":\"2026-05-29\","
            + "\"transactionAmount\":{\"currency\":\"EUR\",\"amount\":\"2500.00\"},\"debtorName\":\"Employer\","
            + "\"remittanceInformationUnstructuredArray\":[\"Salary\",\"May\"]}],"
            + "\"pending\":[{\"valueDate\":\"2026-06-01\",\"transactionAmount\":{\"currency\":\"EUR\","
            + "\"amount\":\"-9.99\"},\"remittanceInformationUnstructured\":\"Pending\"}]},"
            + "\"last_updated\":\"2026-06-01T11:00:00Z\"}";

    // ---- Tink

    static void tinkTokens() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v1/oauth/token"))
                .withRequestBody(
                        com.github.tomakehurst.wiremock.client.WireMock.containing("grant_type=client_credentials"))
                .willReturn(json(
                        200,
                        "{\"access_token\":\"" + TINK_CLIENT_TOKEN
                                + "\",\"token_type\":\"bearer\",\"expires_in\":1800,\"scope\":\"x\"}")));
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v1/oauth/token"))
                .withRequestBody(
                        com.github.tomakehurst.wiremock.client.WireMock.containing("grant_type=authorization_code"))
                .willReturn(json(
                        200,
                        "{\"access_token\":\"" + TINK_USER_TOKEN
                                + "\",\"token_type\":\"bearer\",\"expires_in\":1800,\"scope\":\"x\"}")));
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v1/oauth/authorization-grant"))
                .willReturn(json(200, "{\"code\":\"data-code-1\"}")));
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v1/oauth/authorization-grant/delegate"))
                .willReturn(json(200, "{\"code\":\"link-code-1\"}")));
    }

    static void tinkConsents(String credentialsId, String status, long expiryMillis, String... accountIds) {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/provider-consents"))
                .willReturn(json(
                        200,
                        "{\"providerConsents\":[{\"accountIds\":["
                                + String.join(
                                        ",",
                                        java.util.Arrays.stream(accountIds)
                                                .map(a -> "\"" + a + "\"")
                                                .toList())
                                + "],\"credentialsId\":\"" + credentialsId
                                + "\",\"providerName\":\"de-demobank-open-banking-redirect\",\"sessionExpiryDate\":"
                                + expiryMillis + ",\"status\":\"" + status + "\",\"statusUpdated\":1780000000000}]}")));
    }

    static final String TINK_ACCOUNT = "ee7ddbd178494220bb184791783f4f63";

    static final String TINK_BALANCES = "{\"accountId\":\"" + TINK_ACCOUNT + "\",\"balances\":{"
            + "\"availableBalanceExcludingCredit\":{\"amount\":{\"currencyCode\":\"EUR\",\"value\":{\"scale\":2,"
            + "\"unscaledValue\":1550}}},"
            + "\"bookedBalance\":{\"amount\":{\"currencyCode\":\"EUR\",\"value\":{\"scale\":2,\"unscaledValue\":2360}}}},"
            + "\"creditLimit\":{\"amount\":{\"currencyCode\":\"EUR\",\"value\":{\"scale\":2,\"unscaledValue\":450}}},"
            + "\"refreshed\":\"2026-05-31T15:01:40Z\"}";

    static String tinkTransactions(String nextPageToken, String... ids) {
        List<String> items = new ArrayList<>();
        for (String id : ids) {
            items.add("{\"accountId\":\"" + TINK_ACCOUNT + "\",\"amount\":{\"currencyCode\":\"EUR\",\"value\":"
                    + "{\"scale\":\"2\",\"unscaledValue\":\"-1300\"}},\"dates\":{\"booked\":\"2026-05-15\","
                    + "\"value\":\"2026-05-15\"},\"descriptions\":{\"display\":\"Tesco\",\"original\":\"TESCO STORES 3297\"},"
                    + "\"id\":\"" + id + "\",\"merchantInformation\":{\"merchantName\":\"Tesco\"},"
                    + "\"reference\":\"ref-" + id + "\",\"status\":\"BOOKED\"}");
        }
        return "{\"transactions\":[" + String.join(",", items) + "]"
                + (nextPageToken == null ? "" : ",\"nextPageToken\":\"" + nextPageToken + "\"") + "}";
    }
}
