/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.ACC;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.INST;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.REQ;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.WIREMOCK;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Round 2: bad input is refused before anything is sent to the provider. */
class InputValidationTest {

    private OpenBankingRegistry gc;
    private OpenBankingRegistry tink;

    @BeforeEach
    void setUp() {
        WIREMOCK.resetAll();
        Stubs.gcToken();
        Stubs.tinkTokens();
        gc = Stubs.registry(Stubs.gocardless());
        tink = Stubs.registry(Stubs.tink());
    }

    private static void nothingSent() {
        assertThat(WIREMOCK.findAll(anyRequestedFor(urlMatching(".*")))).isEmpty();
    }

    @Test
    void everyActionHasADocumentedParameterSetAndRejectsAMisspelling() {
        for (OpenBankingAction action : OpenBankingAction.values()) {
            assertThatThrownBy(() -> run(gc, action, "consentID", REQ))
                    .as(action.id())
                    .isInstanceOf(OpenBankingException.class)
                    .hasMessageContaining("unknown parameter(s) [consentID]");
        }
        nothingSent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"../etc", "a/b", "a b", "a?x=1", "%2e%2e", "x\ny", ""})
    void anIdThatCouldChangeThePathOfARequestIsRefused(String id) {
        assertThatThrownBy(() -> run(gc, OpenBankingAction.CONSENT_STATUS, "consentId", id))
                .isInstanceOf(OpenBankingException.class);
        assertThatThrownBy(() -> run(gc, OpenBankingAction.BALANCES_READ, "consentId", REQ, "accountId", id))
                .isInstanceOf(OpenBankingException.class);
        nothingSent();
    }

    /** URL encoding keeps dots, so "." and ".." would be path segments that change the request's path. */
    @ParameterizedTest
    @ValueSource(strings = {".", "..", "...", "...."})
    void anIdOfOnlyDotsIsRefusedBeforeAnyRequest(String id) {
        assertThatThrownBy(() -> run(gc, OpenBankingAction.CONSENT_STATUS, "consentId", id))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("must not consist of dots only");
        assertThatThrownBy(() -> run(gc, OpenBankingAction.BALANCES_READ, "consentId", REQ, "accountId", id))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("must not consist of dots only");
        nothingSent();
    }

    @Test
    void anIdWithDotsAndOtherCharactersIsStillAccepted() {
        Stubs.gcRequisition("a.b", "LN", "r", java.util.List.of());

        assertThat(run(gc, OpenBankingAction.CONSENT_STATUS, "consentId", "a.b"))
                .containsEntry("consentId", "a.b");
    }

    @Test
    void theIdParametersAreRequired() {
        assertThatThrownBy(() -> run(gc, OpenBankingAction.CONSENT_STATUS)).hasMessageContaining("'consentId'");
        assertThatThrownBy(() -> run(gc, OpenBankingAction.TRANSACTIONS_READ, "consentId", REQ))
                .hasMessageContaining("'accountId'");
        assertThatThrownBy(() -> run(gc, OpenBankingAction.CONSENT_CREATE, "institution", INST, "reference", "r"))
                .hasMessageContaining("'redirect'");
        nothingSent();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ftp://app.example.com/x",
                "javascript:alert(1)",
                "https://user:pw@app.example.com/x",
                "https://app.example.com/x#frag",
                "app.example.com/x",
                "https://"
            })
    void aRedirectThatIsNoPlainHttpUrlIsRefused(String redirect) {
        assertThatThrownBy(() -> run(
                        gc,
                        OpenBankingAction.CONSENT_CREATE,
                        "institution",
                        INST,
                        "reference",
                        "applicant-1",
                        "redirect",
                        redirect))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("redirect")
                .hasMessageNotContaining("pw@");
        nothingSent();
    }

    @Test
    void aTooLongRedirectIsRefused() {
        assertThatThrownBy(() -> run(
                        gc,
                        OpenBankingAction.CONSENT_CREATE,
                        "institution",
                        INST,
                        "reference",
                        "applicant-1",
                        "redirect",
                        "https://app.example.com/" + "a".repeat(1100)))
                .hasMessageContaining("1024");
        nothingSent();
    }

    @Test
    void datesMustBeIsoAndInOrderAndTheCapBounded() {
        assertThatThrownBy(() -> run(
                        gc,
                        OpenBankingAction.TRANSACTIONS_READ,
                        "consentId",
                        REQ,
                        "accountId",
                        ACC,
                        "dateFrom",
                        "01.05.2026"))
                .hasMessageContaining("dateFrom");
        assertThatThrownBy(() -> run(
                        gc,
                        OpenBankingAction.TRANSACTIONS_READ,
                        "consentId",
                        REQ,
                        "accountId",
                        ACC,
                        "dateFrom",
                        "2026-06-01",
                        "dateTo",
                        "2026-05-01"))
                .hasMessageContaining("dateFrom");
        assertThatThrownBy(() -> run(
                        gc,
                        OpenBankingAction.TRANSACTIONS_READ,
                        "consentId",
                        REQ,
                        "accountId",
                        ACC,
                        "maxTransactions",
                        0))
                .hasMessageContaining("maxTransactions");
        assertThatThrownBy(() -> run(
                        gc,
                        OpenBankingAction.TRANSACTIONS_READ,
                        "consentId",
                        REQ,
                        "accountId",
                        ACC,
                        "maxTransactions",
                        10_001))
                .hasMessageContaining("maxTransactions");
        assertThatThrownBy(() -> run(
                        gc,
                        OpenBankingAction.TRANSACTIONS_READ,
                        "consentId",
                        REQ,
                        "accountId",
                        ACC,
                        "allowTruncation",
                        "maybe"))
                .hasMessageContaining("allowTruncation");
        nothingSent();
    }

    @Test
    void theMaxTransactionsOfACallCannotExceedTheConnectionCap() {
        OpenBankingConfig config = Stubs.gocardless();
        config.setMaxTransactions(5);
        assertThatThrownBy(() -> run(
                        Stubs.registry(config),
                        OpenBankingAction.TRANSACTIONS_READ,
                        "consentId",
                        REQ,
                        "accountId",
                        ACC,
                        "maxTransactions",
                        6))
                .hasMessageContaining("maxTransactions");
        nothingSent();
    }

    @Test
    void countryAndConsentParametersAreValidated() {
        assertThatThrownBy(() -> run(gc, OpenBankingAction.INSTITUTIONS_LIST, "country", "Germany"))
                .hasMessageContaining("country");
        assertThatThrownBy(() -> run(gc, OpenBankingAction.INSTITUTIONS_LIST)).hasMessageContaining("country");
        assertThatThrownBy(() -> run(
                        gc,
                        OpenBankingAction.CONSENT_CREATE,
                        "institution",
                        INST,
                        "reference",
                        "r",
                        "redirect",
                        "https://app.example.com/x",
                        "accessValidForDays",
                        0))
                .hasMessageContaining("accessValidForDays");
        assertThatThrownBy(() -> run(
                        gc,
                        OpenBankingAction.CONSENT_CREATE,
                        "institution",
                        INST,
                        "reference",
                        "r",
                        "redirect",
                        "https://app.example.com/x",
                        "userLanguage",
                        "eng"))
                .hasMessageContaining("'userLanguage' must be a two-letter language code");
        assertThatThrownBy(() -> run(gc, OpenBankingAction.CONSENT_EXPIRY, "consentId", REQ, "renewBeforeDays", -1))
                .hasMessageContaining("renewBeforeDays");
        nothingSent();
    }

    @Test
    void anUnknownConnectionIsRefused() {
        assertThatThrownBy(() -> run(gc, OpenBankingAction.CONSENT_STATUS, "consentId", REQ, "connection", "nope"))
                .hasMessageContaining("Unknown Open Banking connection");
        nothingSent();
    }

    @Test
    void aBpmnErrorOnKindMustBeKnown() {
        assertThatThrownBy(() -> run(gc, OpenBankingAction.CONSENT_STATUS, "consentId", REQ, "bpmnErrorOn", "NOPE"))
                .hasMessageContaining("bpmnErrorOn");
        nothingSent();
    }

    @Test
    void tinkRefusesAnAccountOrConsentIdThatIsNotAnIdentifier() {
        assertThatThrownBy(() -> run(tink, OpenBankingAction.BALANCES_READ, "consentId", "u", "accountId", "a/../b"))
                .isInstanceOf(OpenBankingException.class);
        assertThat(List.of(OpenBankingAction.values())).hasSize(8);
        nothingSent();
    }
}
