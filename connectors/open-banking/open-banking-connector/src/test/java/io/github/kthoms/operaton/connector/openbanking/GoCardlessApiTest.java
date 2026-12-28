/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.ACC;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.AGR;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.INST;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.REQ;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.WIREMOCK;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.json;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.github.kthoms.operaton.connector.openbanking.internal.CallContext;
import io.github.kthoms.operaton.connector.openbanking.internal.Json;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Round 1 and 2 against GoCardless (WireMock in the shapes of its API reference): happy paths and bad input. */
class GoCardlessApiTest {

    private OpenBankingRegistry registry;

    @BeforeEach
    void setUp() {
        WIREMOCK.resetAll();
        Stubs.gcToken();
        registry = Stubs.registry(Stubs.gocardless());
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Map<String, Object> result, String key) {
        return (List<Map<String, Object>>) Json.read((String) result.get(key));
    }

    @Test
    void listsInstitutionsOfACountryFromTheTopLevelArray() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/institutions/"))
                .withQueryParam("country", equalTo("DE"))
                .willReturn(json(
                        200,
                        "[{\"id\":\"N26_NTSBDEB1\",\"name\":\"N26 Bank\",\"bic\":\"NTSBDEB1\","
                                + "\"transaction_total_days\":\"90\",\"countries\":[\"DE\"],\"logo\":\"https://x/logo.png\","
                                + "\"max_access_valid_for_days\":\"180\"}]")));

        Map<String, Object> result = run(registry, OpenBankingAction.INSTITUTIONS_LIST, "country", "de");

        assertThat(result).containsEntry("provider", "gocardless").containsEntry("institutionCount", 1);
        assertThat(list(result, "institutions"))
                .containsExactly(Map.of(
                        "id",
                        "N26_NTSBDEB1",
                        "name",
                        "N26 Bank",
                        "bic",
                        "NTSBDEB1",
                        "transactionTotalDays",
                        "90",
                        "maxAccessValidForDays",
                        "180"));
    }

    @Test
    void createsAnAgreementAndARequisitionAndReturnsTheLinkAndTheDerivedReference() {
        Stubs.gcEmptyRequisitionList();
        Stubs.gcCreateAgreement();
        String reference = "operaton-pi-1-job-1-askConsent-1";
        Stubs.gcCreateRequisition(reference);

        Map<String, Object> result = run(
                registry,
                OpenBankingAction.CONSENT_CREATE,
                new CallContext("pi-1", "job-1", "askConsent"),
                "institution",
                INST,
                "redirect",
                "https://app.example.com/consent/done",
                "accessValidForDays",
                90,
                "userLanguage",
                "en");

        assertThat(result)
                .containsEntry("consentId", REQ)
                .containsEntry("status", "PENDING")
                .containsEntry("providerStatus", "CR")
                .containsEntry("reference", reference)
                .containsEntry("link", "https://ob.gocardless.com/psd2/start/" + REQ + "/" + INST)
                .containsEntry("idempotentReplayed", false);
        LoggedRequest agreement = WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v2/agreements/enduser/")))
                .get(0);
        assertThat(Json.readObject(agreement.getBodyAsString()))
                .containsEntry("institution_id", INST)
                .containsEntry("access_valid_for_days", 90L)
                .containsEntry("max_historical_days", 90L);
        LoggedRequest requisition = WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v2/requisitions/")))
                .get(0);
        assertThat(Json.readObject(requisition.getBodyAsString()))
                .containsEntry("reference", reference)
                .containsEntry("agreement", AGR)
                .containsEntry("redirect", "https://app.example.com/consent/done")
                .containsEntry("user_language", "en");
        assertThat(requisition.getHeader("Authorization")).isEqualTo("Bearer " + Stubs.GC_ACCESS);
    }

    @Test
    void aRepeatedAttemptFindsTheRequisitionOfTheFirstAndCreatesNothing() {
        String reference = "operaton-pi-1-job-1-askConsent-1";
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(
                        200,
                        "{\"count\":1,\"next\":null,\"previous\":null,\"results\":["
                                + Stubs.requisition(REQ, "CR", reference, List.of()) + "]}")));

        Map<String, Object> result = run(
                registry,
                OpenBankingAction.CONSENT_CREATE,
                new CallContext("pi-1", "job-1", "askConsent"),
                "institution",
                INST,
                "redirect",
                "https://app.example.com/consent/done");

        assertThat(result).containsEntry("consentId", REQ).containsEntry("idempotentReplayed", true);
        assertThat(WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v2/requisitions/"))))
                .isEmpty();
        assertThat(WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v2/agreements/enduser/"))))
                .isEmpty();
    }

    @Test
    void aDeadRequisitionOfTheSameReferenceIsNotReused() {
        String reference = "applicant-4711";
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(
                        200,
                        "{\"count\":1,\"next\":null,\"previous\":null,\"results\":["
                                + Stubs.requisition("11111111-1111-4111-8111-111111111111", "EX", reference, List.of())
                                + "]}")));
        Stubs.gcCreateAgreement();
        Stubs.gcCreateRequisition(reference);

        Map<String, Object> result = run(
                registry,
                OpenBankingAction.CONSENT_CREATE,
                "institution",
                INST,
                "redirect",
                "https://app.example.com/consent/done",
                "reference",
                reference);

        assertThat(result).containsEntry("consentId", REQ).containsEntry("idempotentReplayed", false);
    }

    @Test
    void failsWhenNoReferenceIsGivenAndNoneCanBeDerived() {
        assertThatThrownBy(() -> run(
                        registry,
                        OpenBankingAction.CONSENT_CREATE,
                        new CallContext("pi-1", null, "askConsent"),
                        "institution",
                        INST,
                        "redirect",
                        "https://app.example.com/consent/done"))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("no 'reference' given and none can be derived")
                .hasMessageContaining("asyncBefore");
    }

    @Test
    void failsLoudlyWhenMoreRequisitionsExistThanTheScanCoversInsteadOfRiskingADuplicate() {
        OpenBankingConfig config = Stubs.gocardless();
        config.setMaxListPages(1);
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(
                        200,
                        "{\"count\":250,\"next\":\"http://elsewhere.invalid/api/v2/requisitions/?limit=100&offset=100\","
                                + "\"previous\":null,\"results\":[]}")));

        assertThatThrownBy(() -> run(
                        Stubs.registry(config),
                        OpenBankingAction.CONSENT_CREATE,
                        "institution",
                        INST,
                        "redirect",
                        "https://app.example.com/consent/done",
                        "reference",
                        "applicant-1"))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("cannot be ruled out");
        // the "next" URL of an answer is never followed
        assertThat(WIREMOCK.findAll(getRequestedFor(urlPathEqualTo("/api/v2/requisitions/"))))
                .hasSize(1);
    }

    @Test
    void readsTheStatusAndTheAccountsOfAConsent() {
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));

        Map<String, Object> result = run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ);

        assertThat(result)
                .containsEntry("status", "LINKED")
                .containsEntry("providerStatus", "LN")
                .containsEntry("accountIds", ACC)
                .containsEntry("accountCount", 1)
                .doesNotContainKey("link");
    }

    @Test
    void mapsEveryRequisitionStatusCode() {
        Map<String, String> expected = Map.of(
                "CR",
                "PENDING",
                "ID",
                "PENDING",
                "GC",
                "PENDING",
                "UA",
                "PENDING",
                "SA",
                "PENDING",
                "GA",
                "PENDING",
                "LN",
                "LINKED",
                "RJ",
                "REJECTED",
                "EX",
                "EXPIRED",
                "ER",
                "ERROR");
        expected.forEach((code, status) -> {
            Stubs.gcRequisition(REQ, code, "r", List.of());
            assertThat(run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ))
                    .as(code)
                    .containsEntry("status", status);
        });
        Stubs.gcRequisition(REQ, "SU", "r", List.of());
        assertThat(run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ))
                .containsEntry("status", "ERROR");
        Stubs.gcRequisition(REQ, "ZZ", "r", List.of());
        assertThatThrownBy(() -> run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("'ZZ'");
    }

    @Test
    void listsTheAccountsWithAndWithoutDetails() {
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/"))
                .willReturn(json(
                        200,
                        "{\"id\":\"" + ACC + "\",\"iban\":\"DE89370400440532013000\",\"institution_id\":\"" + INST
                                + "\",\"status\":\"READY\",\"owner_name\":\"Jane Doe\"}")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/details/"))
                .willReturn(json(
                        200,
                        "{\"account\":{\"resourceId\":\"r\",\"iban\":\"DE89370400440532013000\",\"currency\":\"EUR\","
                                + "\"name\":\"Main account\",\"product\":\"Giro\",\"cashAccountType\":\"CACC\"}}")));

        Map<String, Object> plain = run(registry, OpenBankingAction.ACCOUNTS_LIST, "consentId", REQ);
        assertThat(list(plain, "accounts"))
                .containsExactly(Map.of(
                        "id", ACC, "iban", "DE89370400440532013000", "ownerName", "Jane Doe", "status", "READY"));
        assertThat(WIREMOCK.findAll(getRequestedFor(urlPathEqualTo("/api/v2/accounts/" + ACC + "/details/"))))
                .isEmpty();

        Map<String, Object> detailed =
                run(registry, OpenBankingAction.ACCOUNTS_LIST, "consentId", REQ, "includeDetails", true);
        assertThat(list(detailed, "accounts").get(0))
                .containsEntry("name", "Main account")
                .containsEntry("currency", "EUR")
                .containsEntry("type", "CACC");
        assertThat(detailed).containsEntry("accountIds", ACC).containsEntry("accountCount", 1);
    }

    @Test
    void readsBalancesAsExactDecimalStrings() {
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));
        WIREMOCK.stubFor(
                get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/balances/")).willReturn(json(200, Stubs.GC_BALANCES)));

        Map<String, Object> result = run(registry, OpenBankingAction.BALANCES_READ, "consentId", REQ, "accountId", ACC);

        assertThat(result)
                .containsEntry("bookedBalance", "1305.50")
                .containsEntry("availableBalance", "1200.00")
                .containsEntry("currency", "EUR");
        assertThat(list(result, "balances"))
                .extracting(b -> b.get("type") + "=" + b.get("amount"))
                .containsExactly("closingBooked=1305.50", "interimAvailable=1200.00");
    }

    @Test
    void readsTransactionsInTheDateRangeBookedFirstThenPending() {
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/transactions/"))
                .withQueryParam("date_from", equalTo("2026-05-01"))
                .withQueryParam("date_to", equalTo("2026-05-31"))
                .willReturn(json(200, Stubs.GC_TRANSACTIONS)));

        Map<String, Object> result = run(
                registry,
                OpenBankingAction.TRANSACTIONS_READ,
                "consentId",
                REQ,
                "accountId",
                ACC,
                "dateFrom",
                "2026-05-01",
                "dateTo",
                "2026-05-31");

        assertThat(result).containsEntry("transactionCount", 3).containsEntry("truncated", false);
        List<Map<String, Object>> transactions = list(result, "transactions");
        assertThat(transactions.get(0))
                .containsEntry("id", "t1")
                .containsEntry("status", "BOOKED")
                .containsEntry("amount", "-45.10")
                .containsEntry("counterpartyName", "Grocer")
                .containsEntry("description", "Card payment")
                .containsEntry("reference", "e2e-1");
        assertThat(transactions.get(1))
                .containsEntry("amount", "2500.00")
                .containsEntry("counterpartyName", "Employer")
                .containsEntry("description", "Salary May");
        assertThat(transactions.get(2)).containsEntry("status", "PENDING").doesNotContainKey("id");
    }

    @Test
    void moreTransactionsThanTheCapFailUnlessTruncationIsAllowed() {
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/transactions/"))
                .willReturn(json(200, Stubs.GC_TRANSACTIONS)));

        assertThatThrownBy(() -> run(
                        registry,
                        OpenBankingAction.TRANSACTIONS_READ,
                        "consentId",
                        REQ,
                        "accountId",
                        ACC,
                        "maxTransactions",
                        2))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("more than the allowed 2 transactions");

        Map<String, Object> cut = run(
                registry,
                OpenBankingAction.TRANSACTIONS_READ,
                "consentId",
                REQ,
                "accountId",
                ACC,
                "maxTransactions",
                2,
                "allowTruncation",
                true);
        assertThat(cut).containsEntry("transactionCount", 2).containsEntry("truncated", true);

        // the exact boundary passes without truncation
        Map<String, Object> exact = run(
                registry,
                OpenBankingAction.TRANSACTIONS_READ,
                "consentId",
                REQ,
                "accountId",
                ACC,
                "maxTransactions",
                3);
        assertThat(exact).containsEntry("transactionCount", 3).containsEntry("truncated", false);
    }

    @Test
    void reportsTheExpiryAndWhenToRenew() {
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));
        // accepted 10 days before the test clock, valid for 90 days
        Stubs.gcAgreement("2026-05-22T12:00:00.123456Z", 90);

        Map<String, Object> result = run(registry, OpenBankingAction.CONSENT_EXPIRY, "consentId", REQ);

        assertThat(result)
                .containsEntry("status", "LINKED")
                .containsEntry("expiresAt", "2026-08-20T12:00:00.123456Z")
                .containsEntry("expired", false)
                .containsEntry("daysRemaining", 80L)
                .containsEntry("renewalDueAt", "2026-08-13T12:00:00.123456Z");

        Map<String, Object> early =
                run(registry, OpenBankingAction.CONSENT_EXPIRY, "consentId", REQ, "renewBeforeDays", 30);
        assertThat(early).containsEntry("renewalDueAt", "2026-07-21T12:00:00.123456Z");
    }

    @Test
    void anExpiredConsentIsReportedAsExpiredWithANegativeRemainingTime() {
        Stubs.gcRequisition(REQ, "EX", "applicant-4711", List.of(ACC));
        Stubs.gcAgreement("2026-01-01T00:00:00Z", 90);

        Map<String, Object> result = run(registry, OpenBankingAction.CONSENT_EXPIRY, "consentId", REQ);

        assertThat(result).containsEntry("status", "EXPIRED").containsEntry("expired", true);
        assertThat((Long) result.get("daysRemaining")).isNegative();
    }

    @Test
    void renewalCopiesTheAgreementCreatesANewRequisitionAndLinksBackToTheOldOne() {
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));
        Stubs.gcAgreement("2026-05-22T12:00:00Z", 90);
        String newId = "99999999-9999-4999-8999-999999999999";
        Stubs.gcEmptyRequisitionList();
        Stubs.gcCreateAgreement();
        WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(201, Stubs.requisition(newId, "CR", "operaton-pi-2-job-2-renew-1", List.of()))));

        Map<String, Object> result = run(
                registry, OpenBankingAction.CONSENT_RENEW, new CallContext("pi-2", "job-2", "renew"), "consentId", REQ);

        assertThat(result)
                .containsEntry("consentId", newId)
                .containsEntry("previousConsentId", REQ)
                .containsEntry("status", "PENDING")
                .containsEntry("idempotentReplayed", false);
        LoggedRequest created = WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v2/requisitions/")))
                .get(0);
        assertThat(Json.readObject(created.getBodyAsString()))
                .containsEntry("reference", "operaton-pi-2-job-2-renew-1")
                .containsEntry("redirect", "https://app.example.com/consent/done")
                .containsEntry("institution_id", INST);
    }

    /** The unused agreement's id comes from the provider's answer: only an identifier is logged, never CR/LF. */
    @Test
    void theLogOfAnUnusedAgreementNeverWritesAProviderValueThatIsNoIdentifier() {
        Stubs.gcEmptyRequisitionList();
        WIREMOCK.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/api/v2/agreements/enduser/"))
                        .willReturn(json(201, "{\"id\":\"agr-1\\nINJECTED forged log line\",\"accepted\":null}")));
        WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(400, "{\"summary\":\"Invalid\",\"type\":\"ValidationError\"}")));
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(
                io.github.kthoms.operaton.connector.openbanking.internal.GoCardlessApi.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThatThrownBy(() -> run(
                            registry,
                            OpenBankingAction.CONSENT_CREATE,
                            "institution",
                            INST,
                            "reference",
                            "r-1",
                            "redirect",
                            "https://app.example.com/consent/done"))
                    .isInstanceOf(OpenBankingException.class);
            assertThat(appender.list)
                    .filteredOn(event -> event.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .singleElement()
                    .satisfies(event -> assertThat(event.getFormattedMessage())
                            .contains("(not an identifier)")
                            .doesNotContain("INJECTED")
                            .doesNotContain("\n"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void renewalRefusesTheReferenceOfTheConsentItRenews() {
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));
        assertThatThrownBy(() ->
                        run(registry, OpenBankingAction.CONSENT_RENEW, "consentId", REQ, "reference", "applicant-4711"))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("must differ");
    }

    @Test
    void theAccessTokenIsObtainedOnceAndCachedAcrossOperations() {
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));

        run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ);
        run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ);

        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/api/v2/token/new/")));
        WIREMOCK.verify(
                2,
                getRequestedFor(urlEqualTo("/api/v2/requisitions/" + REQ + "/"))
                        .withHeader("Authorization", equalTo("Bearer " + Stubs.GC_ACCESS)));
        LoggedRequest tokenRequest = WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v2/token/new/")))
                .get(0);
        assertThat(Json.readObject(tokenRequest.getBodyAsString()))
                .containsEntry("secret_id", Stubs.SECRET_ID)
                .containsEntry("secret_key", Stubs.SECRET_KEY);
    }

    /** Concurrent jobs of one connection share one token call (single flight), and none waits longer than it. */
    @Test
    void concurrentCallsWithoutATokenMakeExactlyOneTokenCall() throws Exception {
        WIREMOCK.stubFor(Stubs.gcTokenMapping()
                .willReturn(json(
                                200,
                                "{\"access\":\"" + Stubs.GC_ACCESS + "\",\"access_expires\":86400,"
                                        + "\"refresh\":\"gc-refresh-token-dddd\",\"refresh_expires\":2592000}")
                        .withFixedDelay(500)));
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));
        int threads = 4;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
            List<java.util.concurrent.Future<Map<String, Object>>> results = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ);
                }));
            }
            go.countDown();
            for (java.util.concurrent.Future<Map<String, Object>> result : results) {
                assertThat(result.get(10, java.util.concurrent.TimeUnit.SECONDS))
                        .containsEntry("status", "LINKED");
            }
        } finally {
            pool.shutdownNow();
        }

        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/api/v2/token/new/")));
        WIREMOCK.verify(threads, getRequestedFor(urlEqualTo("/api/v2/requisitions/" + REQ + "/")));
    }

    @Test
    void aRejectedAccessTokenIsReplacedOnceAndTheCallRepeated() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/" + REQ + "/"))
                .inScenario("401")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(
                        json(
                                401,
                                "{\"summary\":\"Invalid token\",\"detail\":\"Token is invalid or expired\",\"status_code\":401}"))
                .willSetStateTo("fresh"));
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/" + REQ + "/"))
                .inScenario("401")
                .whenScenarioStateIs("fresh")
                .willReturn(json(200, Stubs.requisition(REQ, "LN", "r", List.of(ACC)))));

        Map<String, Object> result = run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ);

        assertThat(result).containsEntry("status", "LINKED");
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/api/v2/token/new/")));
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/api/v2/token/refresh/")));
    }

    @Test
    void aRejectedRefreshTokenFallsBackToANewTokenPairWithTheSecret() {
        WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/api/v2/token/refresh/"))
                .willReturn(json(401, "{\"summary\":\"Invalid token\",\"detail\":\"x\",\"status_code\":401}")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/" + REQ + "/"))
                .inScenario("refresh")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(json(401, "{\"summary\":\"Invalid token\",\"detail\":\"x\",\"status_code\":401}"))
                .willSetStateTo("fresh"));
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/" + REQ + "/"))
                .inScenario("refresh")
                .whenScenarioStateIs("fresh")
                .willReturn(json(200, Stubs.requisition(REQ, "LN", "r", List.of(ACC)))));

        Map<String, Object> result = run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ);

        assertThat(result).containsEntry("status", "LINKED");
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/api/v2/token/refresh/")));
        WIREMOCK.verify(2, postRequestedFor(urlPathEqualTo("/api/v2/token/new/")));
    }

    private static void requisitionPage(int offset, boolean more, String results) {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/"))
                .withQueryParam("offset", equalTo(String.valueOf(offset)))
                .willReturn(json(
                        200,
                        "{\"count\":300,\"next\":"
                                + (more ? "\"http://elsewhere.invalid/next\"" : "null")
                                + ",\"previous\":null,\"results\":[" + results + "]}")));
    }

    @Test
    void exactlyMaxListPagesOfRequisitionsAreScannedCompletely() {
        OpenBankingConfig config = Stubs.gocardless();
        config.setMaxListPages(2);
        requisitionPage(0, true, "");
        requisitionPage(100, false, Stubs.requisition(REQ, "CR", "applicant-1", List.of()));

        Map<String, Object> result = run(
                Stubs.registry(config),
                OpenBankingAction.CONSENT_CREATE,
                "institution",
                INST,
                "redirect",
                "https://app.example.com/consent/done",
                "reference",
                "applicant-1");

        assertThat(result).containsEntry("consentId", REQ).containsEntry("idempotentReplayed", true);
        WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo("/api/v2/agreements/enduser/")));
        WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo("/api/v2/requisitions/")));
    }

    @Test
    void onePageMoreThanMaxListPagesFailsInsteadOfCreatingAPossibleDuplicate() {
        OpenBankingConfig config = Stubs.gocardless();
        config.setMaxListPages(2);
        requisitionPage(0, true, "");
        requisitionPage(100, true, "");

        assertThatThrownBy(() -> run(
                        Stubs.registry(config),
                        OpenBankingAction.CONSENT_CREATE,
                        "institution",
                        INST,
                        "redirect",
                        "https://app.example.com/consent/done",
                        "reference",
                        "applicant-1"))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("more than 200 requisitions");
        WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo("/api/v2/agreements/enduser/")));
    }

    @Test
    void aSecondRejectionFailsTheCallInsteadOfLooping() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/" + REQ + "/"))
                .willReturn(json(401, "{\"summary\":\"Invalid token\",\"detail\":\"x\",\"status_code\":401}")));

        assertThatThrownBy(() -> run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ))
                .isInstanceOfSatisfying(
                        OpenBankingApiException.class,
                        e -> assertThat(e.httpStatus()).isEqualTo(401));
        WIREMOCK.verify(2, getRequestedFor(urlPathEqualTo("/api/v2/requisitions/" + REQ + "/")));
    }

    @Test
    void anInvalidSecretFailsWithoutEchoingIt() {
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/api/v2/token/new/"))
                .willReturn(json(
                        401,
                        "{\"summary\":\"Authentication failed\",\"detail\":\"No active account found with the given"
                                + " credentials\",\"status_code\":401}")));

        assertThatThrownBy(() -> run(registry, OpenBankingAction.CONSENT_STATUS, "consentId", REQ))
                .isInstanceOf(OpenBankingApiException.class)
                .hasMessageContaining("HTTP 401")
                .hasMessageNotContaining(Stubs.SECRET_ID)
                .hasMessageNotContaining(Stubs.SECRET_KEY)
                .hasMessageNotContaining("No active account");
    }

    @Test
    void dataOfAConsentThatIsNotGrantedOrExpiredFailsWithTheConsentErrors() {
        Stubs.gcRequisition(REQ, "CR", "r", List.of());
        assertThatThrownBy(() -> run(registry, OpenBankingAction.ACCOUNTS_LIST, "consentId", REQ))
                .isInstanceOfSatisfying(
                        OpenBankingConsentException.class,
                        e -> assertThat(e.kind()).isEqualTo(OpenBankingConsentException.Kind.CONSENT_NOT_GRANTED));
        Stubs.gcRequisition(REQ, "EX", "r", List.of());
        assertThatThrownBy(() -> run(registry, OpenBankingAction.ACCOUNTS_LIST, "consentId", REQ))
                .isInstanceOfSatisfying(
                        OpenBankingConsentException.class,
                        e -> assertThat(e.kind()).isEqualTo(OpenBankingConsentException.Kind.CONSENT_EXPIRED));
        Stubs.gcRequisition(REQ, "RJ", "r", List.of());
        assertThatThrownBy(() -> run(registry, OpenBankingAction.CONSENT_EXPIRY, "consentId", REQ))
                .isInstanceOf(OpenBankingConsentException.class);
    }

    @Test
    void bpmnErrorOnTurnsAConsentFailureIntoABpmnError() {
        Stubs.gcRequisition(REQ, "EX", "r", List.of());
        assertThatThrownBy(() -> run(
                        registry, OpenBankingAction.ACCOUNTS_LIST, "consentId", REQ, "bpmnErrorOn", "CONSENT_EXPIRED"))
                .isInstanceOfSatisfying(
                        org.operaton.bpm.engine.delegate.BpmnError.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("OPEN_BANKING_CONSENT_EXPIRED"));
        // a kind that is not selected stays an incident
        assertThatThrownBy(() -> run(
                        registry,
                        OpenBankingAction.ACCOUNTS_LIST,
                        "consentId",
                        REQ,
                        "bpmnErrorOn",
                        "CONSENT_NOT_GRANTED"))
                .isInstanceOf(OpenBankingConsentException.class);
    }

    @Test
    void anAccountOfAnotherConsentIsNeverRead() {
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));
        String other = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";

        assertThatThrownBy(() -> run(registry, OpenBankingAction.BALANCES_READ, "consentId", REQ, "accountId", other))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("does not belong to the consent");
        assertThat(WIREMOCK.findAll(getRequestedFor(urlPathEqualTo("/api/v2/accounts/" + other + "/balances/"))))
                .isEmpty();
    }

    @Test
    void aGoCardlessConnectionRefusesTinkOnlyParameters() {
        assertThatThrownBy(() -> run(
                        registry, OpenBankingAction.INSTITUTIONS_LIST, "country", "DE", "includeTestProviders", true))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("not supported for provider gocardless");
        assertThatThrownBy(
                        () -> run(registry, OpenBankingAction.CONSENT_EXPIRY, "consentId", REQ, "credentialsId", "c1"))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("credentialsId");
    }
}
