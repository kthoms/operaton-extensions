/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.ACC;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.AGR;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.INST;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.REQ;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.TINK_ACCOUNT;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.WIREMOCK;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.json;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The class test of "an array the API reference always sends is required": one row per site that reads one. A
 * missing array fails with an {@link OpenBankingException} that names the operation and the key; the same answer with
 * an empty array is still legal. An empty list decides behaviour (no earlier requisition, no consent, no account), so
 * reading a missing one as empty would be a silent wrong answer.
 */
class MissingArrayTest {

    private static final String USER = "applicant-4711";
    private static final long EXPIRY_MILLIS = 1787227200000L;
    private static final String NOT_MEMBER = "does not belong to the consent";

    /**
     * One site. {@code stub} serves the answers with the array under test given as {@code array} ({@code null}: the
     * key is absent). {@code emptyOutcome} is {@code null} when the empty array succeeds, else the documented failure
     * an empty array leads to (an account that is not in an empty consent).
     */
    record Row(
            String site,
            boolean tink,
            OpenBankingAction action,
            Object[] params,
            String key,
            Consumer<String> stub,
            String emptyOutcome) {
        @Override
        public String toString() {
            return site;
        }
    }

    private static String member(String key, String array, String rest) {
        return array == null ? rest : "\"" + key + "\":" + array + (rest.isEmpty() ? "" : "," + rest);
    }

    // ---- GoCardless answers

    private static String requisition(String status, String accounts) {
        String full = Stubs.requisition(REQ, status, "r", List.of());
        return accounts == null
                ? full.replace("\"accounts\":[],", "")
                : full.replace("\"accounts\":[]", "\"accounts\":" + accounts);
    }

    private static void gcRequisition(String status, String accounts) {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/" + REQ + "/"))
                .willReturn(json(200, requisition(status, accounts))));
    }

    private static void gcLinkedWithAccount() {
        gcRequisition("LN", "[\"" + ACC + "\"]");
    }

    private static void gcRequisitionList(String results) {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(
                        200, "{" + member("results", results, "\"count\":0,\"next\":null,\"previous\":null") + "}")));
    }

    private static void gcOldAgreement(String scope) {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/agreements/enduser/" + AGR + "/"))
                .willReturn(json(
                        200,
                        "{"
                                + member(
                                        "access_scope",
                                        scope,
                                        "\"id\":\"" + AGR + "\",\"institution_id\":\"" + INST
                                                + "\",\"max_historical_days\":90,\"access_valid_for_days\":90,"
                                                + "\"accepted\":\"2026-05-01T10:05:00.000000Z\"")
                                + "}")));
    }

    // ---- Tink answers

    private static void tinkConsents(String body) {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/provider-consents")).willReturn(json(200, body)));
    }

    private static String tinkConsent(String accountIds) {
        return "{\"providerConsents\":[{"
                + member(
                        "accountIds",
                        accountIds,
                        "\"credentialsId\":\"cred-1\",\"providerName\":\"de-demobank-open-banking-redirect\","
                                + "\"sessionExpiryDate\":" + EXPIRY_MILLIS
                                + ",\"status\":\"UPDATED\",\"statusUpdated\":1780000000000")
                + "}]}";
    }

    private static void tinkLinkedWithAccount() {
        tinkConsents(tinkConsent("[\"" + TINK_ACCOUNT + "\"]"));
    }

    static Stream<Arguments> rows() {
        return Stream.of(
                        new Row(
                                "GoCardlessApi consentStatus: requisition accounts",
                                false,
                                OpenBankingAction.CONSENT_STATUS,
                                new Object[] {"consentId", REQ},
                                "accounts",
                                a -> gcRequisition("LN", a),
                                null),
                        new Row(
                                "GoCardlessApi consentRenew: agreement access_scope",
                                false,
                                OpenBankingAction.CONSENT_RENEW,
                                new Object[] {"consentId", REQ, "reference", "renewal-1"},
                                "access_scope",
                                a -> {
                                    gcRequisition("LN", "[\"" + ACC + "\"]");
                                    Stubs.gcEmptyRequisitionList();
                                    gcOldAgreement(a);
                                    Stubs.gcCreateAgreement();
                                    Stubs.gcCreateRequisition("renewal-1");
                                },
                                null),
                        new Row(
                                "GoCardlessApi accountsList: requisition accounts",
                                false,
                                OpenBankingAction.ACCOUNTS_LIST,
                                new Object[] {"consentId", REQ},
                                "accounts",
                                a -> gcRequisition("LN", a),
                                null),
                        new Row(
                                "GoCardlessApi balancesRead: balances",
                                false,
                                OpenBankingAction.BALANCES_READ,
                                new Object[] {"consentId", REQ, "accountId", ACC},
                                "balances",
                                a -> {
                                    gcLinkedWithAccount();
                                    WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/balances/"))
                                            .willReturn(json(200, "{" + member("balances", a, "") + "}")));
                                },
                                null),
                        new Row(
                                "GoCardlessApi transactionsRead: booked",
                                false,
                                OpenBankingAction.TRANSACTIONS_READ,
                                new Object[] {"consentId", REQ, "accountId", ACC},
                                "booked",
                                a -> {
                                    gcLinkedWithAccount();
                                    WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/transactions/"))
                                            .willReturn(
                                                    json(200, "{\"transactions\":{" + member("booked", a, "") + "}}")));
                                },
                                null),
                        new Row(
                                "GoCardlessApi consentCreate (findRequisition): results",
                                false,
                                OpenBankingAction.CONSENT_CREATE,
                                new Object[] {
                                    "institution", INST,
                                    "redirect", "https://app.example.com/consent/done",
                                    "reference", "ref-1"
                                },
                                "results",
                                a -> {
                                    gcRequisitionList(a);
                                    Stubs.gcCreateAgreement();
                                    Stubs.gcCreateRequisition("ref-1");
                                },
                                null),
                        new Row(
                                "GoCardlessApi balancesRead (member): requisition accounts",
                                false,
                                OpenBankingAction.BALANCES_READ,
                                new Object[] {"consentId", REQ, "accountId", ACC},
                                "accounts",
                                a -> gcRequisition("LN", a),
                                NOT_MEMBER),
                        new Row(
                                "TinkApi institutionsList: providers",
                                true,
                                OpenBankingAction.INSTITUTIONS_LIST,
                                new Object[] {"country", "DE"},
                                "providers",
                                a -> WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/providers/DE"))
                                        .willReturn(json(200, "{" + member("providers", a, "") + "}"))),
                                null),
                        new Row(
                                "TinkApi consentStatus: providerConsents",
                                true,
                                OpenBankingAction.CONSENT_STATUS,
                                new Object[] {"consentId", USER},
                                "providerConsents",
                                a -> tinkConsents("{" + member("providerConsents", a, "") + "}"),
                                null),
                        new Row(
                                "TinkApi consentStatus: consent accountIds",
                                true,
                                OpenBankingAction.CONSENT_STATUS,
                                new Object[] {"consentId", USER},
                                "accountIds",
                                a -> tinkConsents(tinkConsent(a)),
                                null),
                        new Row(
                                "TinkApi accountsList: accounts",
                                true,
                                OpenBankingAction.ACCOUNTS_LIST,
                                new Object[] {"consentId", USER},
                                "accounts",
                                a -> {
                                    tinkLinkedWithAccount();
                                    WIREMOCK.stubFor(get(urlPathEqualTo("/data/v2/accounts"))
                                            .willReturn(json(200, "{" + member("accounts", a, "") + "}")));
                                },
                                null),
                        new Row(
                                "TinkApi balancesRead (requireLinkedConsent): consent accountIds",
                                true,
                                OpenBankingAction.BALANCES_READ,
                                new Object[] {"consentId", USER, "accountId", TINK_ACCOUNT},
                                "accountIds",
                                a -> tinkConsents(tinkConsent(a)),
                                NOT_MEMBER),
                        new Row(
                                "TinkApi transactionsRead: transactions",
                                true,
                                OpenBankingAction.TRANSACTIONS_READ,
                                new Object[] {"consentId", USER, "accountId", TINK_ACCOUNT},
                                "transactions",
                                a -> {
                                    tinkLinkedWithAccount();
                                    WIREMOCK.stubFor(get(urlPathEqualTo("/data/v2/transactions"))
                                            .willReturn(json(200, "{" + member("transactions", a, "") + "}")));
                                },
                                null))
                .map(Arguments::of);
    }

    @BeforeEach
    void setUp() {
        WIREMOCK.resetAll();
    }

    private static OpenBankingRegistry registry(Row row) {
        if (row.tink()) {
            Stubs.tinkTokens();
            return Stubs.registry(Stubs.tink());
        }
        Stubs.gcToken();
        return Stubs.registry(Stubs.gocardless());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rows")
    void aMissingArrayFailsAndNamesTheOperationAndTheKey(Row row) {
        OpenBankingRegistry registry = registry(row);
        row.stub().accept(null);

        assertThatThrownBy(() -> run(registry, row.action(), row.params()))
                .isExactlyInstanceOf(OpenBankingException.class)
                .isNotInstanceOf(OpenBankingConsentException.class)
                .hasMessage(row.action().id() + ": the answer of the provider has no '" + row.key() + "'");
        if (row.action() == OpenBankingAction.CONSENT_CREATE || row.action() == OpenBankingAction.CONSENT_RENEW) {
            // nothing is created at the provider on a broken answer: no second consent, no widened agreement
            WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo("/api/v2/requisitions/")));
            WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo("/api/v2/agreements/enduser/")));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rows")
    void anEmptyArrayIsStillLegal(Row row) {
        OpenBankingRegistry registry = registry(row);
        row.stub().accept("[]");

        if (row.emptyOutcome() == null) {
            assertThat(run(registry, row.action(), row.params())).isNotEmpty();
        } else {
            assertThatThrownBy(() -> run(registry, row.action(), row.params()))
                    .isExactlyInstanceOf(OpenBankingException.class)
                    .hasMessageContaining(row.emptyOutcome());
        }
    }
}
