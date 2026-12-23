/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.ACC;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.INST;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.REQ;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.WIREMOCK;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.json;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.client.WireMock;
import io.github.kthoms.operaton.connector.openbanking.internal.CallContext;
import io.github.kthoms.operaton.connector.openbanking.internal.Json;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The redirect allow-list ({@code allowed-redirect-urls}): the bank sends the end user only to an address the
 * connection allows, for every consent creation and renewal, also when a GoCardless renewal reuses the redirect from
 * the provider's answer. A refused redirect fails before the provider creates anything.
 */
class RedirectAllowListTest {

    @BeforeEach
    void setUp() {
        WIREMOCK.resetAll();
        Stubs.gcToken();
        Stubs.tinkTokens();
    }

    private static OpenBankingConfig gocardless(String... allowed) {
        OpenBankingConfig config = Stubs.gocardless();
        config.setAllowedRedirectUrls(new ArrayList<>(List.of(allowed)));
        return config;
    }

    private static OpenBankingConfig tink(String... allowed) {
        OpenBankingConfig config = Stubs.tink();
        config.setAllowedRedirectUrls(new ArrayList<>(List.of(allowed)));
        return config;
    }

    private static Map<String, Object> createGc(OpenBankingRegistry registry, String redirect) {
        return run(
                registry,
                OpenBankingAction.CONSENT_CREATE,
                "institution",
                INST,
                "reference",
                "applicant-1",
                "redirect",
                redirect);
    }

    private static Map<String, Object> createTink(OpenBankingRegistry registry, String redirect) {
        return run(registry, OpenBankingAction.CONSENT_CREATE, "reference", "applicant-1", "redirect", redirect);
    }

    private static void nothingCreated() {
        assertThat(WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v2/agreements/enduser/"))))
                .isEmpty();
        assertThat(WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v2/requisitions/"))))
                .isEmpty();
        assertThat(WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v1/user/create"))))
                .isEmpty();
    }

    private static void gcCreation() {
        Stubs.gcEmptyRequisitionList();
        Stubs.gcCreateAgreement();
        Stubs.gcCreateRequisition("applicant-1");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://app.example.com/consent",
                "https://app.example.com/consent/done",
                "https://app.example.com/consent/done?applicant=1",
                "https://APP.example.com:443/consent/done"
            })
    void aRedirectWithinAnAllowedPrefixIsSentToTheProvider(String redirect) {
        gcCreation();
        OpenBankingRegistry registry = Stubs.registry(gocardless("https://app.example.com/consent"));

        assertThat(createGc(registry, redirect)).containsEntry("consentId", REQ);

        String body = WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v2/requisitions/")))
                .get(0)
                .getBodyAsString();
        assertThat(Json.readObject(body)).containsEntry("redirect", redirect);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://evil.example/consent/done", // another host
                "https://app.example.com.evil.example/consent/done", // the allowed host as a prefix of another
                "https://app.example.com/consent-other", // a path that only starts with the allowed text
                "https://app.example.com/other",
                "https://app.example.com:8443/consent/done", // another port
                "http://app.example.com/consent/done", // plain http to a host that is not loopback
                "https://app.example.com/consent/../other", // a dot segment that leaves the prefix
                "https://app.example.com/consent/%2E%2E/other"
            })
    void aRedirectOutsideTheAllowListIsRefusedBeforeAnythingIsCreated(String redirect) {
        gcCreation();
        OpenBankingRegistry registry = Stubs.registry(gocardless("https://app.example.com/consent"));

        assertThatThrownBy(() -> createGc(registry, redirect))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("parameter 'redirect'")
                .hasMessageNotContaining("evil");
        nothingCreated();
    }

    @Test
    void plainHttpIsAllowedForALoopbackRedirectOnly() {
        gcCreation();
        OpenBankingRegistry loopback =
                Stubs.registry(gocardless("http://localhost:8080/consent/", "http://127.0.0.1/"));

        assertThat(createGc(loopback, "http://localhost:8080/consent/done")).containsEntry("consentId", REQ);
        assertThat(createGc(loopback, "http://127.0.0.1/done")).containsEntry("consentId", REQ);

        // an http entry for a host that is not loopback stops the engine at startup
        assertThatThrownBy(() -> Stubs.registry(gocardless("http://app.example.com/")))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("allowed-redirect-urls[0] must use https (http only for a loopback host)");
    }

    @Test
    void withoutAnAllowListEveryConsentOperationFailsBeforeAnyProviderCall() {
        OpenBankingRegistry gc = Stubs.registry(gocardless());
        OpenBankingRegistry tink = Stubs.registry(tink());

        assertThatThrownBy(() -> createGc(gc, "https://app.example.com/consent/done"))
                .hasMessageContaining("has no allowed-redirect-urls");
        assertThatThrownBy(() -> run(gc, OpenBankingAction.CONSENT_RENEW, "consentId", REQ, "reference", "r-2"))
                .hasMessageContaining("has no allowed-redirect-urls");
        assertThatThrownBy(() -> createTink(tink, "https://app.example.com/consent/done"))
                .hasMessageContaining("has no allowed-redirect-urls");
        assertThatThrownBy(() -> run(
                        tink,
                        OpenBankingAction.CONSENT_RENEW,
                        "consentId",
                        "applicant-1",
                        "redirect",
                        "https://app.example.com/consent/done"))
                .hasMessageContaining("has no allowed-redirect-urls");
        assertThat(WIREMOCK.findAll(anyRequestedFor(urlMatching(".*")))).isEmpty();
    }

    @Test
    void theDataOperationsDoNotNeedTheAllowList() {
        Stubs.gcRequisition(REQ, "LN", "r", List.of(ACC));

        assertThat(run(Stubs.registry(gocardless()), OpenBankingAction.CONSENT_STATUS, "consentId", REQ))
                .containsEntry("status", "LINKED");
    }

    /** The renewal copies the redirect from the provider's answer; the allow-list may have changed since. */
    @Test
    void aGoCardlessRenewalRefusesAProviderReturnedRedirectOutsideTheList() {
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC)); // redirect https://app.example.com/consent/done
        Stubs.gcAgreement("2026-05-22T12:00:00Z", 90);
        Stubs.gcEmptyRequisitionList();
        Stubs.gcCreateAgreement();
        OpenBankingRegistry registry = Stubs.registry(gocardless("https://other.example/"));

        assertThatThrownBy(() -> run(
                        registry,
                        OpenBankingAction.CONSENT_RENEW,
                        new CallContext("pi-2", "job-2", "renew"),
                        "consentId",
                        REQ))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("the redirect of the consent it renews")
                .hasMessageContaining("is not in the connection's allowed-redirect-urls");
        nothingCreated();
    }

    @Test
    void aGoCardlessRenewalWithAnAllowedRedirectParameterUsesIt() {
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));
        Stubs.gcAgreement("2026-05-22T12:00:00Z", 90);
        Stubs.gcEmptyRequisitionList();
        Stubs.gcCreateAgreement();
        WIREMOCK.stubFor(WireMock.post(urlPathEqualTo("/api/v2/requisitions/"))
                .willReturn(json(201, Stubs.requisition("new-req", "CR", "r-2", List.of()))));
        OpenBankingRegistry registry = Stubs.registry(gocardless("https://other.example/"));

        run(
                registry,
                OpenBankingAction.CONSENT_RENEW,
                "consentId",
                REQ,
                "reference",
                "r-2",
                "redirect",
                "https://other.example/back");

        String body = WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/api/v2/requisitions/")))
                .get(0)
                .getBodyAsString();
        assertThat(Json.readObject(body)).containsEntry("redirect", "https://other.example/back");
    }

    @Test
    void tinkRefusesARedirectOutsideTheListOnCreateAndRenew() {
        OpenBankingRegistry registry = Stubs.registry(tink("https://app.example.com/consent/"));

        assertThatThrownBy(() -> createTink(registry, "https://evil.example/consent/done"))
                .hasMessageContaining("is not in the connection's allowed-redirect-urls");
        assertThatThrownBy(() -> run(
                        registry,
                        OpenBankingAction.CONSENT_RENEW,
                        "consentId",
                        "applicant-1",
                        "redirect",
                        "http://app.example.com/consent/done"))
                .hasMessageContaining("must use https");
        assertThat(WIREMOCK.findAll(anyRequestedFor(urlMatching(".*")))).isEmpty();
    }

    @Test
    void tinkSendsAnAllowedRedirectAsTheRedirectUri() {
        WIREMOCK.stubFor(WireMock.post(urlPathEqualTo("/api/v1/user/create"))
                .willReturn(json(200, "{\"external_user_id\":\"applicant-1\",\"user_id\":\"u-1\"}")));
        OpenBankingRegistry registry = Stubs.registry(tink("https://app.example.com/consent/"));

        String link = (String)
                createTink(registry, "https://app.example.com/consent/done").get("link");

        assertThat(link).contains("redirect_uri=https%3A%2F%2Fapp.example.com%2Fconsent%2Fdone");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "app.example.com/consent",
                "ftp://app.example.com/",
                "https://user:pw@app.example.com/",
                "https://app.example.com/?x=1",
                "https://app.example.com/#f",
                "https://app.example.com/a/../b",
                "http://10.0.0.1/",
                " "
            })
    void anInvalidAllowListEntryStopsTheEngineAtStartupWithoutQuotingIt(String entry) {
        assertThatThrownBy(() -> Stubs.registry(gocardless("https://ok.example/", entry)))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("allowed-redirect-urls[1]")
                .hasMessageNotContaining("pw");
    }

    @Test
    void theRegistryKeepsItsOwnCopyOfTheList() {
        OpenBankingConfig config = gocardless("https://app.example.com/consent/");
        OpenBankingRegistry registry = Stubs.registry(config);
        config.getAllowedRedirectUrls().add("https://evil.example/");
        gcCreation();

        assertThatThrownBy(() -> createGc(registry, "https://evil.example/x"))
                .hasMessageContaining("is not in the connection's allowed-redirect-urls");
    }
}
