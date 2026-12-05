/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** Review findings reproduced as failing first; each assertion states the documented property. */
class RegressionFindingsTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @BeforeEach
    void setUp() {
        wm.resetAll();
        Fixture.stubToken(wm);
    }

    @Test
    void headerLookupMessageCarriesNoSheetName() {
        wm.stubFor(get(urlPathEqualTo("/v4/spreadsheets/S1/values/Payroll%20Q3!1:1"))
                .willReturn(aResponse().withBody("{}")));
        wm.stubFor(get(com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching("/v4/spreadsheets/S1/values/.*"))
                .atPriority(9)
                .willReturn(aResponse().withBody("{}")));

        assertThatThrownBy(() -> Fixture.client(wm.baseUrl())
                        .execute(
                                Fixture.params(
                                        "operation",
                                        "sheets.append",
                                        "spreadsheetId",
                                        "S1",
                                        "range",
                                        "Payroll Q3!A1",
                                        "values",
                                        "[{\"a\":1}]",
                                        "header",
                                        true),
                                true))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("Payroll"));
    }

    @Test
    void driveListQueryCannotWidenTheFolderScope() {
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files")).willReturn(aResponse().withBody("{\"files\":[]}")));
        try {
            Fixture.client(wm.baseUrl())
                    .execute(
                            Fixture.params(
                                    "operation",
                                    "drive.list",
                                    "folderId",
                                    "F1",
                                    "query",
                                    "x') or (trashed = true or trashed = false"),
                            true);
        } catch (RuntimeException e) {
            // an early rejection also satisfies the property
            return;
        }
        String q = wm.findAll(getRequestedFor(urlPathEqualTo("/drive/v3/files")))
                .get(0)
                .getQueryParams()
                .get("q")
                .firstValue();
        assertThat(q).as("sent q").doesNotContain("trashed = true or");
    }

    // --- drive.list query: the clause cannot leave the folder restriction ---------------------

    @Test
    void driveListRejectsAQueryThatIsNotSelfContainedWithoutCallingGoogle() {
        for (String query : new String[] {
            "x') or (trashed = true or trashed = false",
            "name = 'a') or ('1' = '1",
            "name = 'a' ) or (trashed = true",
            "(name = 'a'",
            "name = 'a\\'",
            ")(",
            "x = \"(\" ) or ( y = \")\""
        }) {
            assertThatThrownBy(() -> Fixture.client(wm.baseUrl())
                            .execute(Fixture.params("operation", "drive.list", "folderId", "F1", "query", query), true))
                    .as(query)
                    .isInstanceOf(GoogleWorkspaceException.class)
                    .hasMessageContaining("balanced parentheses")
                    .hasMessageNotContaining("trashed");
        }
        wm.verify(0, getRequestedFor(urlPathEqualTo("/drive/v3/files")));
    }

    @Test
    void driveListAcceptsSelfContainedClausesAndSendsThemInsideTheGroup() {
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files")).willReturn(aResponse().withBody("{\"files\":[]}")));
        String query = "(name contains 'a)b' or name contains 'it\\'s (x') and mimeType = 'application/pdf'";

        Fixture.client(wm.baseUrl())
                .execute(Fixture.params("operation", "drive.list", "folderId", "F1", "query", query), true);

        String q = wm.findAll(getRequestedFor(urlPathEqualTo("/drive/v3/files")))
                .get(0)
                .getQueryParams()
                .get("q")
                .firstValue();
        assertThat(q).isEqualTo("'F1' in parents and trashed = false and (" + query + ")");
    }

    // --- token_uri of the key ------------------------------------------------------------------

    private static GoogleAccountConfig accountWithKeyTokenUri(String tokenUri) {
        GoogleAccountConfig config = Fixture.account("http://localhost:1");
        config.setServiceAccountKeyJson(Fixture.keyJson(tokenUri));
        return config;
    }

    @Test
    void theKeysTokenUriIsValidatedAtStartup() {
        for (String bad : new String[] {
            "http://example.com/token", "ftp://example.com/token", "not a uri", "/token", "https:///token"
        }) {
            assertThatThrownBy(() -> new GoogleWorkspaceRegistry(Map.of("a", accountWithKeyTokenUri(bad)), null))
                    .as(bad)
                    .isInstanceOf(GoogleWorkspaceException.class)
                    .hasMessageContaining("Google account 'a': ")
                    .hasMessageContaining("'token_uri' of the service account key")
                    .hasMessageNotContaining(bad);
        }
        for (String good : new String[] {
            "https://oauth2.googleapis.com/token",
            "http://localhost:8089/token",
            "http://127.0.0.1:8089/token",
            "http://[::1]:8089/token"
        }) {
            new GoogleWorkspaceRegistry(Map.of("a", accountWithKeyTokenUri(good)), null);
        }
    }

    @Test
    void theTokenUriOverrideFollowsTheSameRule() {
        GoogleAccountConfig config = Fixture.account("http://localhost:1");
        config.setTokenUri("http://example.com/token");
        assertThatThrownBy(() -> new GoogleWorkspaceRegistry(Map.of("a", config), null))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("token-uri is not a valid absolute https URI");
    }

    @Test
    void aGmailScopeNeedsASubjectAtStartup() {
        GoogleAccountConfig config = Fixture.account("http://localhost:1");
        config.setScopes(java.util.List.of(GoogleAccountConfig.SCOPE_GMAIL_SEND));
        assertThatThrownBy(() -> new GoogleWorkspaceRegistry(Map.of("a", config), null))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("Google account 'a': a Gmail scope needs 'subject'");
        config.setSubject("hr@example.com");
        new GoogleWorkspaceRegistry(Map.of("a", config), null);
    }

    // --- plugin ownership ----------------------------------------------------------------------

    @Test
    void thePluginClosesOnlyARegistryItCreated() {
        GoogleWorkspaceRegistry external =
                new GoogleWorkspaceRegistry(Map.of("a", Fixture.account("http://localhost:1")), null);
        GoogleWorkspacePlugin passedIn = new GoogleWorkspacePlugin(external);
        passedIn.close();
        assertThat(external.account("a")).isNotNull();

        GoogleWorkspacePlugin own = new GoogleWorkspacePlugin();
        own.setAccounts(Map.of("a", Fixture.account("http://localhost:1")));
        own.preInit(null);
        GoogleWorkspaceRegistry created = own.getRegistry();
        own.close();
        assertThatThrownBy(() -> created.account("a")).hasMessageContaining("registry is closed");
    }

    // --- Retry-After ---------------------------------------------------------------------------

    private void retryAfterThenOk(String retryAfter, Fixture.RecordingSleeper sleeper, Fixture.MovableClock clock) {
        wm.stubFor(get(urlPathEqualTo("/v4/spreadsheets/S1/values/A1"))
                .inScenario("ra")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", retryAfter))
                .willSetStateTo("ok"));
        wm.stubFor(get(urlPathEqualTo("/v4/spreadsheets/S1/values/A1"))
                .inScenario("ra")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse().withBody("{\"values\":[[\"a\"]]}")));
        Fixture.client(Fixture.account(wm.baseUrl()), sleeper, clock)
                .execute(Fixture.params("operation", "sheets.read", "spreadsheetId", "S1", "range", "A1"), true);
    }

    @Test
    void aNegativeNumericRetryAfterWaitsZeroLikeAPastDate() {
        Fixture.RecordingSleeper sleeper = new Fixture.RecordingSleeper();
        retryAfterThenOk("-5", sleeper, new Fixture.MovableClock());
        assertThat(sleeper.waits()).containsExactly(java.time.Duration.ZERO);
    }

    @Test
    void theRealSleeperTreatsANegativeDurationAsZero() throws InterruptedException {
        Sleeper.real().sleep(java.time.Duration.ofSeconds(-1));
    }

    @Test
    void aRetryAfterDateIsRelativeToTheInjectedClock() {
        Fixture.RecordingSleeper sleeper = new Fixture.RecordingSleeper();
        // the fixture clock stands at 2026-01-15T10:00:00Z (a Thursday)
        retryAfterThenOk("Thu, 15 Jan 2026 10:00:03 GMT", sleeper, new Fixture.MovableClock());
        assertThat(sleeper.waits()).containsExactly(java.time.Duration.ofSeconds(3));
    }

    @Test
    void aTokenAnswerWithoutExpiresInFailsLoudly() {
        wm.resetAll();
        wm.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post("/token")
                .willReturn(aResponse().withBody("{\"access_token\":\"t\",\"token_type\":\"Bearer\"}")));
        assertThatThrownBy(() -> Fixture.client(wm.baseUrl())
                        .execute(
                                Fixture.params("operation", "sheets.read", "spreadsheetId", "S1", "range", "A1"), true))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("without a positive expires_in");
    }

    // --- fileNotDownloadable is a modelling error ----------------------------------------------

    @Test
    void aGoogleNativeFileWithoutExportMimeTypeIsAnIncidentNotAPermissionError() {
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files/DOC1"))
                .withQueryParam("alt", com.github.tomakehurst.wiremock.client.WireMock.equalTo("media"))
                .willReturn(aResponse()
                        .withStatus(403)
                        .withBody("{\"error\":{\"code\":403,\"message\":\"Only files with binary content can be"
                                + " downloaded.\",\"errors\":[{\"reason\":\"fileNotDownloadable\"}]}}")));
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files/DOC1"))
                .atPriority(9)
                .willReturn(aResponse()
                        .withBody("{\"id\":\"DOC1\",\"name\":\"Doc\","
                                + "\"mimeType\":\"application/vnd.google-apps.document\"}")));

        assertThatThrownBy(() -> Fixture.client(wm.baseUrl())
                        .execute(
                                Fixture.params("operation", "drive.download", "fileId", "DOC1", "bpmnErrors", true),
                                true))
                .isNotInstanceOf(org.operaton.bpm.engine.delegate.BpmnError.class)
                .isNotInstanceOf(GoogleApiException.class)
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("needs 'exportMimeType'");
        assertThat(new GoogleApiException("m", 403, "fileNotDownloadable", null).isPermissionDenied())
                .isFalse();
        assertThat(new GoogleApiException("m", 403, "forbidden", null).isPermissionDenied())
                .isTrue();
    }

    // --- drive.share with anyone ---------------------------------------------------------------

    private void stubShare() {
        wm.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/drive/v3/files/F1/permissions"))
                        .willReturn(aResponse().withBody("{\"id\":\"P\",\"type\":\"anyone\",\"role\":\"reader\"}")));
    }

    @Test
    void anyoneMayOnlyReadOrCommentUnlessTheAccountAllowsMore() {
        stubShare();
        GoogleWorkspaceClient client = Fixture.client(wm.baseUrl());
        for (String role : new String[] {"writer", "fileOrganizer", "organizer"}) {
            assertThatThrownBy(() -> client.execute(
                            Fixture.params("operation", "drive.share", "fileId", "F1", "type", "anyone", "role", role),
                            true))
                    .as(role)
                    .isInstanceOf(GoogleWorkspaceException.class)
                    .hasMessageContaining("allow-public-edit-share");
        }
        wm.verify(
                0,
                com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor(
                        urlPathEqualTo("/drive/v3/files/F1/permissions")));
        for (String role : new String[] {"reader", "commenter"}) {
            client.execute(
                    Fixture.params("operation", "drive.share", "fileId", "F1", "type", "anyone", "role", role), true);
        }

        GoogleAccountConfig allowed = Fixture.account(wm.baseUrl());
        allowed.setAllowPublicEditShare(true);
        Fixture.client(allowed, new Fixture.RecordingSleeper(), java.time.Clock.systemUTC())
                .execute(
                        Fixture.params("operation", "drive.share", "fileId", "F1", "type", "anyone", "role", "writer"),
                        true);
        // a named user may still be given writer without the flag
        client.execute(
                Fixture.params(
                        "operation", "drive.share", "fileId", "F1", "role", "writer", "emailAddress", "a@example.com"),
                true);
    }
}
