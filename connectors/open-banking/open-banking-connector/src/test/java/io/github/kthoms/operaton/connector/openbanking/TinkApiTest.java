/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.TINK_ACCOUNT;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.WIREMOCK;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.json;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.github.kthoms.operaton.connector.openbanking.internal.CallContext;
import io.github.kthoms.operaton.connector.openbanking.internal.Json;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Round 1 and 2 against Tink (WireMock in the shapes of its API reference): happy paths and bad input. */
class TinkApiTest {

    private static final String USER = "applicant-4711";
    // 2026-08-20T12:00:00Z, three weeks after the test clock's 2026-06-01T12:00:00Z plus two months
    private static final long EXPIRY_MILLIS = 1787227200000L;

    private OpenBankingRegistry registry;

    @BeforeEach
    void setUp() {
        WIREMOCK.resetAll();
        Stubs.tinkTokens();
        registry = Stubs.registry(Stubs.tink());
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Map<String, Object> result, String key) {
        return (List<Map<String, Object>>) Json.read((String) result.get(key));
    }

    private static Map<String, String> query(String link) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String pair : URI.create(link).getRawQuery().split("&")) {
            String[] kv = pair.split("=", 2);
            out.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        return out;
    }

    @Test
    void listsTheProvidersOfAMarket() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/providers/DE"))
                .withQueryParam("includeTestProviders", equalTo("true"))
                .willReturn(json(
                        200,
                        "{\"providers\":[{\"name\":\"de-demobank-open-banking-redirect\",\"displayName\":\"Demo Bank\","
                                + "\"financialInstitutionId\":\"fi1\",\"market\":\"DE\",\"status\":\"ENABLED\","
                                + "\"type\":\"TEST\"}]}")));

        Map<String, Object> result =
                run(registry, OpenBankingAction.INSTITUTIONS_LIST, "country", "de", "includeTestProviders", true);

        assertThat(list(result, "institutions"))
                .containsExactly(Map.of(
                        "id",
                        "de-demobank-open-banking-redirect",
                        "name",
                        "Demo Bank",
                        "financialInstitutionId",
                        "fi1",
                        "type",
                        "TEST",
                        "status",
                        "ENABLED"));
        assertThat(WIREMOCK.findAll(getRequestedFor(urlPathEqualTo("/api/v1/providers/DE")))
                        .get(0)
                        .getHeader("Authorization"))
                .isEqualTo("Bearer " + Stubs.TINK_CLIENT_TOKEN);
    }

    @Test
    void createsTheUserAndReturnsATinkLinkWithAFreshAuthorizationCode() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v1/user/create"))
                .willReturn(json(200, "{\"external_user_id\":\"" + USER + "\",\"user_id\":\"u-1\"}")));

        Map<String, Object> result = run(
                registry,
                OpenBankingAction.CONSENT_CREATE,
                "reference",
                USER,
                "redirect",
                "https://app.example.com/consent/done?x=1&y=2",
                "institution",
                "de-demobank-open-banking-redirect");

        assertThat(result)
                .containsEntry("consentId", USER)
                .containsEntry("status", "PENDING")
                .containsEntry("reference", USER)
                .containsEntry("idempotentReplayed", false);
        String link = (String) result.get("link");
        assertThat(link).startsWith("https://link.tink.com/1.0/transactions/connect-accounts?");
        assertThat(query(link))
                .containsEntry("client_id", Stubs.CLIENT_ID)
                .containsEntry("redirect_uri", "https://app.example.com/consent/done?x=1&y=2")
                .containsEntry("authorization_code", "link-code-1")
                .containsEntry("market", "DE")
                .containsEntry("locale", "en_US")
                .containsEntry("state", USER)
                .containsEntry("input_provider", "de-demobank-open-banking-redirect");
        LoggedRequest user = WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v1/user/create")))
                .get(0);
        assertThat(Json.readObject(user.getBodyAsString()))
                .containsEntry("external_user_id", USER)
                .containsEntry("market", "DE")
                .containsEntry("locale", "en_US");
        LoggedRequest grant = WIREMOCK.findAll(
                        postRequestedFor(urlPathEqualTo("/api/v1/oauth/authorization-grant/delegate")))
                .get(0);
        assertThat(grant.getBodyAsString())
                .contains("external_user_id=" + USER)
                .contains("actor_client_id=df05e4b379934cd09963197cc855bfe9")
                .contains("response_type=code");
    }

    @Test
    void anExistingUserIsTheRepeatOfAnEarlierAttemptNotAFailure() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v1/user/create"))
                .willReturn(json(409, "{\"errorMessage\":\"User already exists\",\"errorCode\":\"CONFLICT\"}")));

        Map<String, Object> result = run(
                registry,
                OpenBankingAction.CONSENT_CREATE,
                "reference",
                USER,
                "redirect",
                "https://app.example.com/consent/done");

        assertThat(result).containsEntry("consentId", USER).containsEntry("idempotentReplayed", true);
        assertThat((String) result.get("link")).contains("authorization_code=link-code-1");
    }

    /**
     * Without a {@code reference} the external user id derives from the job: the retry of the job gets the same id
     * (and finds its own user, a 409), another job a different one, so no two applicants share a Tink user.
     */
    @Test
    void withoutAReferenceTheExternalUserIdDerivesFromTheJobsIdempotencyKey() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v1/user/create")).willReturn(json(200, "{\"user_id\":\"u-1\"}")));
        CallContext job = new CallContext("pi-1", "job-1", "askConsent");

        Map<String, Object> first =
                run(registry, OpenBankingAction.CONSENT_CREATE, job, "redirect", "https://app.example.com/done");
        Map<String, Object> retry =
                run(registry, OpenBankingAction.CONSENT_CREATE, job, "redirect", "https://app.example.com/done");
        Map<String, Object> otherJob = run(
                registry,
                OpenBankingAction.CONSENT_CREATE,
                new CallContext("pi-2", "job-2", "askConsent"),
                "redirect",
                "https://app.example.com/done");

        String id = (String) first.get("consentId");
        assertThat(id).matches("[0-9a-f]{64}").isEqualTo(first.get("reference"));
        assertThat(retry.get("consentId")).isEqualTo(id);
        assertThat(otherJob.get("consentId")).isNotEqualTo(id);
        assertThat(query((String) first.get("link"))).containsEntry("state", id);
        List<LoggedRequest> users = WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v1/user/create")));
        assertThat(Json.readObject(users.get(0).getBodyAsString())).containsEntry("external_user_id", id);
        assertThat(Json.readObject(users.get(1).getBodyAsString())).containsEntry("external_user_id", id);
    }

    @Test
    void aReferenceIsRequiredOutsideAJobAndMustBeAValidExternalUserId() {
        assertThatThrownBy(() -> run(registry, OpenBankingAction.CONSENT_CREATE, "redirect", "https://a.example/x"))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("no 'reference' given and none can be derived");
        assertThatThrownBy(() -> run(
                        registry,
                        OpenBankingAction.CONSENT_CREATE,
                        new CallContext("pi-1", null, "askConsent"),
                        "redirect",
                        "https://a.example/x"))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("asyncBefore");
        assertThatThrownBy(() -> run(
                        registry,
                        OpenBankingAction.CONSENT_CREATE,
                        "reference",
                        "Bad_User",
                        "redirect",
                        "https://a.example/x"))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("a-z, 0-9 and '-'");
    }

    @Test
    void readsTheStatusAndAccountsFromTheProviderConsents() {
        Stubs.tinkConsents("cred1", "UPDATED", EXPIRY_MILLIS, TINK_ACCOUNT);

        Map<String, Object> result = run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", USER);

        assertThat(result)
                .containsEntry("status", "LINKED")
                .containsEntry("providerStatus", "UPDATED")
                .containsEntry("accountIds", TINK_ACCOUNT)
                .containsEntry("accountCount", 1);
        assertThat(list(result, "consents").get(0))
                .containsEntry("credentialsId", "cred1")
                .containsEntry("expiresAt", "2026-08-20T12:00:00Z");
        // the user token comes from a grant for the external user id and the data scopes
        LoggedRequest grant = WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v1/oauth/authorization-grant")))
                .get(0);
        assertThat(grant.getBodyAsString())
                .contains("external_user_id=" + USER)
                .contains("scope=accounts%3Aread%2Cbalances%3Aread%2Ctransactions%3Aread%2Cprovider-consents%3Aread");
    }

    @Test
    void aUserWithoutAnyConsentIsPending() {
        WIREMOCK.stubFor(
                get(urlPathEqualTo("/api/v1/provider-consents")).willReturn(json(200, "{\"providerConsents\":[]}")));

        Map<String, Object> result = run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", USER);

        assertThat(result).containsEntry("status", "PENDING").containsEntry("providerStatus", "NO_CONSENT");
    }

    @Test
    void mapsTheCredentialsStatuses() {
        Map<String, String> expected = Map.of(
                "UPDATED",
                "LINKED",
                "UPDATING",
                "LINKED",
                "CREATED",
                "PENDING",
                "AUTHENTICATING",
                "PENDING",
                "SESSION_EXPIRED",
                "EXPIRED",
                "AUTHENTICATION_ERROR",
                "ERROR",
                "PERMANENT_ERROR",
                "ERROR");
        expected.forEach((code, status) -> {
            Stubs.tinkConsents("c", code, 0, TINK_ACCOUNT);
            assertThat(run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", USER))
                    .as(code)
                    .containsEntry("status", status);
        });
        Stubs.tinkConsents("c", "SOMETHING_NEW", 0, TINK_ACCOUNT);
        assertThatThrownBy(() -> run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", USER))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("'SOMETHING_NEW'");
    }

    @Test
    void listsAccountsAcrossPages() {
        Stubs.tinkConsents("cred1", "UPDATED", EXPIRY_MILLIS, TINK_ACCOUNT);
        WIREMOCK.stubFor(get(urlPathEqualTo("/data/v2/accounts"))
                .withQueryParam("pageToken", equalTo("p2"))
                .atPriority(1)
                .willReturn(
                        json(200, "{\"accounts\":[{\"id\":\"second\",\"name\":\"Savings\",\"type\":\"SAVINGS\"}]}")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/data/v2/accounts"))
                .willReturn(json(
                        200,
                        "{\"accounts\":[{\"balances\":{\"booked\":{\"amount\":{\"currencyCode\":\"EUR\",\"value\":"
                                + "{\"scale\":\"-3\",\"unscaledValue\":\"19\"}}}},\"financialInstitutionId\":\"fi1\","
                                + "\"id\":\"" + TINK_ACCOUNT
                                + "\",\"identifiers\":{\"iban\":{\"bban\":\"0000011273547693\","
                                + "\"iban\":\"SE6930000000011273547693\"}},\"name\":\"PERSONKONTO\",\"type\":\"CHECKING\"}],"
                                + "\"nextPageToken\":\"p2\"}")));

        Map<String, Object> result = run(registry, OpenBankingAction.ACCOUNTS_LIST, "consentId", USER);

        assertThat(result).containsEntry("accountCount", 2).containsEntry("accountIds", TINK_ACCOUNT + ",second");
        assertThat(list(result, "accounts").get(0))
                .containsEntry("iban", "SE6930000000011273547693")
                .containsEntry("currency", "EUR")
                .containsEntry("type", "CHECKING");
    }

    @Test
    void readsBalancesFromUnscaledValueAndScaleWithoutRounding() {
        Stubs.tinkConsents("cred1", "UPDATED", EXPIRY_MILLIS, TINK_ACCOUNT);
        WIREMOCK.stubFor(get(urlPathEqualTo("/data/v2/accounts/" + TINK_ACCOUNT + "/balances"))
                .willReturn(json(200, Stubs.TINK_BALANCES)));

        Map<String, Object> result =
                run(registry, OpenBankingAction.BALANCES_READ, "consentId", USER, "accountId", TINK_ACCOUNT);

        assertThat(result)
                .containsEntry("bookedBalance", "23.60")
                .containsEntry("availableBalance", "15.50")
                .containsEntry("currency", "EUR");
        assertThat(WIREMOCK.findAll(getRequestedFor(urlPathEqualTo("/data/v2/accounts/" + TINK_ACCOUNT + "/balances")))
                        .get(0)
                        .getHeader("Authorization"))
                .isEqualTo("Bearer " + Stubs.TINK_USER_TOKEN);
    }

    @Test
    void readsTransactionsPageByPageAndStopsAtTheCapPlusOne() {
        Stubs.tinkConsents("cred1", "UPDATED", EXPIRY_MILLIS, TINK_ACCOUNT);
        WIREMOCK.stubFor(get(urlPathEqualTo("/data/v2/transactions"))
                .withQueryParam("pageToken", equalTo("p2"))
                .atPriority(1)
                .willReturn(json(200, Stubs.tinkTransactions(null, "t3"))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/data/v2/transactions"))
                .willReturn(json(200, Stubs.tinkTransactions("p2", "t1", "t2"))));

        Map<String, Object> result = run(
                registry,
                OpenBankingAction.TRANSACTIONS_READ,
                "consentId",
                USER,
                "accountId",
                TINK_ACCOUNT,
                "dateFrom",
                "2026-05-01",
                "dateTo",
                "2026-05-31");

        assertThat(result).containsEntry("transactionCount", 3).containsEntry("truncated", false);
        assertThat(list(result, "transactions").get(0))
                .containsEntry("id", "t1")
                .containsEntry("status", "BOOKED")
                .containsEntry("amount", "-13.00")
                .containsEntry("currency", "EUR")
                .containsEntry("bookingDate", "2026-05-15")
                .containsEntry("counterpartyName", "Tesco")
                .containsEntry("description", "TESCO STORES 3297")
                .containsEntry("reference", "ref-t1");
        WIREMOCK.verify(
                1,
                getRequestedFor(urlPathEqualTo("/data/v2/transactions"))
                        .withQueryParam("accountIdIn", equalTo(TINK_ACCOUNT))
                        .withQueryParam("bookedDateGte", equalTo("2026-05-01"))
                        .withQueryParam("bookedDateLte", equalTo("2026-05-31"))
                        .withQueryParam("pageSize", equalTo("100"))
                        .withoutQueryParam("pageToken"));

        assertThatThrownBy(() -> run(
                        registry,
                        OpenBankingAction.TRANSACTIONS_READ,
                        "consentId",
                        USER,
                        "accountId",
                        TINK_ACCOUNT,
                        "maxTransactions",
                        2))
                .hasMessageContaining("more than the allowed 2");
        Map<String, Object> cut = run(
                registry,
                OpenBankingAction.TRANSACTIONS_READ,
                "consentId",
                USER,
                "accountId",
                TINK_ACCOUNT,
                "maxTransactions",
                2,
                "allowTruncation",
                true);
        assertThat(cut).containsEntry("transactionCount", 2).containsEntry("truncated", true);
    }

    @Test
    void reportsTheSessionExpiryAndWhenToRenew() {
        Stubs.tinkConsents("cred1", "UPDATED", EXPIRY_MILLIS, TINK_ACCOUNT);

        Map<String, Object> result = run(registry, OpenBankingAction.CONSENT_EXPIRY, "consentId", USER);

        assertThat(result)
                .containsEntry("status", "LINKED")
                .containsEntry("credentialsId", "cred1")
                .containsEntry("expiresAt", "2026-08-20T12:00:00Z")
                .containsEntry("expired", false)
                .containsEntry("daysRemaining", 80L)
                .containsEntry("renewalDueAt", "2026-08-13T12:00:00Z");
    }

    @Test
    void renewalLinksToTinksUpdateConsentWithTheCredentialsOfTheConsent() {
        Stubs.tinkConsents("cred1", "UPDATED", EXPIRY_MILLIS, TINK_ACCOUNT);

        Map<String, Object> result = run(
                registry,
                OpenBankingAction.CONSENT_RENEW,
                "consentId",
                USER,
                "redirect",
                "https://app.example.com/done");

        String link = (String) result.get("link");
        assertThat(link).startsWith("https://link.tink.com/1.0/transactions/update-consent?");
        assertThat(query(link))
                .containsEntry("credentials_id", "cred1")
                .containsEntry("authorization_code", "link-code-1")
                .containsEntry("redirect_uri", "https://app.example.com/done")
                .containsEntry("client_id", Stubs.CLIENT_ID);
        assertThat(result).containsEntry("consentId", USER).containsEntry("previousConsentId", USER);
    }

    @Test
    void dataOfAnExpiredOrMissingConsentFailsWithTheConsentErrors() {
        Stubs.tinkConsents("cred1", "SESSION_EXPIRED", EXPIRY_MILLIS, TINK_ACCOUNT);
        assertThatThrownBy(() -> run(registry, OpenBankingAction.ACCOUNTS_LIST, "consentId", USER))
                .isInstanceOfSatisfying(
                        OpenBankingConsentException.class,
                        e -> assertThat(e.kind()).isEqualTo(OpenBankingConsentException.Kind.CONSENT_EXPIRED));
        // no consent is an empty list; an answer without the list fails instead (MissingArrayTest)
        WIREMOCK.stubFor(
                get(urlPathEqualTo("/api/v1/provider-consents")).willReturn(json(200, "{\"providerConsents\":[]}")));
        assertThatThrownBy(() -> run(registry, OpenBankingAction.ACCOUNTS_LIST, "consentId", USER))
                .isInstanceOfSatisfying(
                        OpenBankingConsentException.class,
                        e -> assertThat(e.kind()).isEqualTo(OpenBankingConsentException.Kind.CONSENT_NOT_GRANTED));
        assertThatThrownBy(() -> run(registry, OpenBankingAction.CONSENT_EXPIRY, "consentId", USER))
                .isInstanceOf(OpenBankingConsentException.class);
    }

    @Test
    void anAccountOfAnotherUserIsNeverRead() {
        Stubs.tinkConsents("cred1", "UPDATED", EXPIRY_MILLIS, TINK_ACCOUNT);
        assertThatThrownBy(() ->
                        run(registry, OpenBankingAction.BALANCES_READ, "consentId", USER, "accountId", "someoneelse"))
                .hasMessageContaining("does not belong to the consent");
        assertThat(WIREMOCK.findAll(getRequestedFor(urlPathEqualTo("/data/v2/accounts/someoneelse/balances"))))
                .isEmpty();
    }

    @Test
    void anUnknownUserIsANotGrantedConsent() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v1/oauth/authorization-grant"))
                .willReturn(json(404, "{\"errorMessage\":\"User not found\",\"errorCode\":\"NOT_FOUND\"}")));
        assertThatThrownBy(() -> run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", "nobody"))
                .isInstanceOfSatisfying(
                        OpenBankingConsentException.class,
                        e -> assertThat(e.kind()).isEqualTo(OpenBankingConsentException.Kind.CONSENT_NOT_GRANTED));
    }

    @Test
    void tokensAreCachedAndTheClientSecretOnlyGoesToTheTokenEndpoint() {
        Stubs.tinkConsents("cred1", "UPDATED", EXPIRY_MILLIS, TINK_ACCOUNT);

        run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", USER);
        run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", USER);

        WIREMOCK.verify(2, postRequestedFor(urlPathEqualTo("/api/v1/oauth/token")));
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/api/v1/oauth/authorization-grant")));
        WIREMOCK.verify(
                2,
                postRequestedFor(urlPathEqualTo("/api/v1/oauth/token"))
                        .withRequestBody(containing(Stubs.CLIENT_SECRET)));
    }

    @Test
    void aTinkConnectionRefusesGoCardlessOnlyParameters() {
        assertThatThrownBy(() -> run(
                        registry,
                        OpenBankingAction.CONSENT_CREATE,
                        "reference",
                        USER,
                        "redirect",
                        "https://a.example/x",
                        "accessValidForDays",
                        90))
                .hasMessageContaining("not supported for provider tink");
        assertThatThrownBy(
                        () -> run(registry, OpenBankingAction.ACCOUNTS_LIST, "consentId", USER, "includeDetails", true))
                .hasMessageContaining("includeDetails");
    }

    /** Stubs {@code pages} pages of one transaction each, linked by next page tokens; the last has none. */
    private static void transactionPages(int pages) {
        for (int page = 1; page <= pages; page++) {
            String next = page == pages ? null : "p" + (page + 1);
            var mapping = get(urlPathEqualTo("/data/v2/transactions"));
            mapping = page == 1
                    ? mapping.withQueryParam("pageToken", absent())
                    : mapping.withQueryParam("pageToken", equalTo("p" + page));
            WIREMOCK.stubFor(mapping.willReturn(json(200, Stubs.tinkTransactions(next, "t" + page))));
        }
    }

    private Map<String, Object> readTransactions(Object... extra) {
        Object[] base = {"consentId", USER, "accountId", TINK_ACCOUNT};
        Object[] all = java.util.Arrays.copyOf(base, base.length + extra.length);
        System.arraycopy(extra, 0, all, base.length, extra.length);
        return run(registry, OpenBankingAction.TRANSACTIONS_READ, all);
    }

    @Test
    void exactlyTheMostPagesAreReadCompletely() {
        Stubs.tinkConsents("cred1", "UPDATED", EXPIRY_MILLIS, TINK_ACCOUNT);
        transactionPages(100);

        Map<String, Object> result = readTransactions();

        assertThat(result).containsEntry("transactionCount", 100).containsEntry("truncated", false);
        WIREMOCK.verify(100, getRequestedFor(urlPathEqualTo("/data/v2/transactions")));
    }

    @Test
    void onePageMoreThanTheMostFailsInsteadOfReportingAnIncompleteListAsComplete() {
        Stubs.tinkConsents("cred1", "UPDATED", EXPIRY_MILLIS, TINK_ACCOUNT);
        transactionPages(101);

        assertThatThrownBy(this::readTransactions)
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("more than 100 pages of transactions");
        WIREMOCK.verify(100, getRequestedFor(urlPathEqualTo("/data/v2/transactions")));

        Map<String, Object> cut = readTransactions("allowTruncation", true);
        assertThat(cut).containsEntry("transactionCount", 100).containsEntry("truncated", true);
    }

    @Test
    void aRejectedUserTokenIsDroppedAndTheCallRepeatedOnceWithANewOne() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/provider-consents"))
                .inScenario("revoked")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(401, "{\"errorMessage\":\"token revoked\",\"errorCode\":\"UNAUTHORIZED\"}"))
                .willSetStateTo("fresh"));
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/provider-consents"))
                .inScenario("revoked")
                .whenScenarioStateIs("fresh")
                .willReturn(json(
                        200,
                        "{\"providerConsents\":[{\"accountIds\":[\"" + TINK_ACCOUNT + "\"],\"credentialsId\":"
                                + "\"cred1\",\"providerName\":\"p\",\"sessionExpiryDate\":" + EXPIRY_MILLIS
                                + ",\"status\":\"UPDATED\"}]}")));

        Map<String, Object> result = run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", USER);

        assertThat(result).containsEntry("status", "LINKED");
        // the user token twice (the first one dropped after the 401), the client token once (cached)
        WIREMOCK.verify(2, postRequestedFor(urlPathEqualTo("/api/v1/oauth/authorization-grant")));
        WIREMOCK.verify(
                2,
                postRequestedFor(urlPathEqualTo("/api/v1/oauth/token"))
                        .withRequestBody(containing("grant_type=authorization_code")));
        WIREMOCK.verify(2, getRequestedFor(urlPathEqualTo("/api/v1/provider-consents")));
    }

    @Test
    void aRejectedClientTokenIsReplacedOnceAndASecondRejectionFails() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v1/user/create"))
                .willReturn(json(401, "{\"errorMessage\":\"invalid token\",\"errorCode\":\"UNAUTHORIZED\"}")));

        assertThatThrownBy(() -> run(
                        registry,
                        OpenBankingAction.CONSENT_CREATE,
                        "reference",
                        USER,
                        "redirect",
                        "https://app.example.com/consent/done"))
                .isInstanceOfSatisfying(
                        OpenBankingApiException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(401));
        WIREMOCK.verify(2, postRequestedFor(urlPathEqualTo("/api/v1/user/create")));
        WIREMOCK.verify(
                2,
                postRequestedFor(urlPathEqualTo("/api/v1/oauth/token"))
                        .withRequestBody(containing("grant_type=client_credentials")));
    }

    @Test
    void aFailedTokenCallNeverCarriesTheClientSecretInItsMessage() {
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v1/oauth/token"))
                .willReturn(json(
                        401,
                        "{\"errorMessage\":\"invalid client " + Stubs.CLIENT_ID + " / " + Stubs.CLIENT_SECRET
                                + "\",\"errorCode\":\"UNAUTHORIZED\"}")));

        assertThatThrownBy(() -> run(registry, OpenBankingAction.INSTITUTIONS_LIST, "country", "DE"))
                .isInstanceOf(OpenBankingApiException.class)
                .hasMessageContaining("HTTP 401")
                .hasMessageNotContaining(Stubs.CLIENT_SECRET)
                .hasMessageNotContaining(Stubs.CLIENT_ID)
                .satisfies(e -> assertThat(String.valueOf(e.getCause())).doesNotContain(Stubs.CLIENT_SECRET));
    }

    /**
     * A slow token call for one user never holds up another job thread on the same connection whose token is cached:
     * the token call runs outside the lock.
     */
    @Test
    void aSlowTokenCallForOneUserDoesNotBlockACallWithACachedToken() throws Exception {
        Stubs.tinkConsents("cred1", "UPDATED", EXPIRY_MILLIS, TINK_ACCOUNT);
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v1/oauth/authorization-grant"))
                .withRequestBody(containing("external_user_id=slow-user"))
                .atPriority(1)
                .willReturn(json(200, "{\"code\":\"data-code-slow\"}")));
        WIREMOCK.stubFor(post(urlPathEqualTo("/api/v1/oauth/token"))
                .withRequestBody(containing("code=data-code-slow"))
                .atPriority(1)
                .willReturn(json(
                                200,
                                "{\"access_token\":\"slow-user-token\",\"token_type\":\"bearer\","
                                        + "\"expires_in\":1800}")
                        .withFixedDelay(3000)));
        // the client token and the first user's token are cached
        run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", USER);

        ExecutorService pool = Executors.newFixedThreadPool(1);
        try {
            Future<Map<String, Object>> slow =
                    pool.submit(() -> run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", "slow-user"));
            // the slow token call is in flight once WireMock has received it
            await().atMost(Duration.ofSeconds(5))
                    .until(() -> WIREMOCK.countRequestsMatching(postRequestedFor(urlPathEqualTo("/api/v1/oauth/token"))
                                            .withRequestBody(containing("code=data-code-slow"))
                                            .build())
                                    .getCount()
                            == 1);
            run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", USER);

            // the call with the cached token returned while the slow token call had not
            assertThat(slow.isDone()).as("the slow call was still running").isFalse();
            assertThat(slow.get(10, TimeUnit.SECONDS)).containsEntry("status", "LINKED");
        } finally {
            pool.shutdownNow();
        }
    }
}
