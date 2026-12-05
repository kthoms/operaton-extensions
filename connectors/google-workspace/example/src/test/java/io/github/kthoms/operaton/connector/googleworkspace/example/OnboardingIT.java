/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the onboarding process end to end against PostgreSQL, with WireMock standing in for the
 * Google APIs (Sheets v4, Drive v3, OAuth token endpoint). There is no Google emulator image, so
 * the stubs follow the API references: Sheets
 * https://developers.google.com/sheets/api/reference/rest/v4/spreadsheets.values/append and Drive
 * https://developers.google.com/drive/api/reference/rest/v3/files,
 * https://developers.google.com/drive/api/reference/rest/v3/permissions/create
 */
@SpringBootTest
@Testcontainers
class OnboardingIT {

    static final String SHEET = "1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms";
    static final WireMockServer GOOGLE = new WireMockServer(wireMockConfig().dynamicPort());
    static Path keyFile;

    static {
        GOOGLE.start();
        Runtime.getRuntime().addShutdownHook(new Thread(GOOGLE::stop));
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            String pem = "-----BEGIN PRIVATE KEY-----\\n"
                    + Base64.getEncoder()
                            .encodeToString(
                                    generator.generateKeyPair().getPrivate().getEncoded())
                    + "\\n-----END PRIVATE KEY-----\\n";
            keyFile = Files.createTempFile("it-service-account", ".json");
            keyFile.toFile().deleteOnExit();
            Files.writeString(
                    keyFile,
                    "{\"type\":\"service_account\",\"client_email\":\"it@demo-project.iam.gserviceaccount.com\",\"private_key\":\""
                            + pem + "\",\"token_uri\":\"http://localhost:" + GOOGLE.port() + "/token\"}");
        } catch (IOException | java.security.NoSuchAlgorithmException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void google(DynamicPropertyRegistry registry) {
        String base = "http://localhost:" + GOOGLE.port();
        String prefix = "operaton.extensions.connector.google-workspace.accounts.hr.";
        registry.add(prefix + "service-account-key-path", () -> keyFile.toString());
        registry.add(prefix + "sheets-base-url", () -> base);
        registry.add(prefix + "drive-base-url", () -> base);
        registry.add(prefix + "gmail-base-url", () -> base);
        registry.add(prefix + "token-uri", () -> base + "/token");
        registry.add(prefix + "retry-delay", () -> "PT0.01S");
    }

    @Autowired
    OnboardingService onboarding;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void stubGoogle() {
        GOOGLE.resetAll();
        GOOGLE.stubFor(post("/token")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody(
                                "{\"access_token\":\"ya29.it-token\",\"expires_in\":3599,\"token_type\":\"Bearer\"}")));
        GOOGLE.stubFor(
                post(urlPathEqualTo("/v4/spreadsheets/" + SHEET + "/values/Roster!A1:append"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"spreadsheetId\":\"" + SHEET
                                                        + "\",\"tableRange\":\"Roster!A1:D3\",\"updates\":{\"updatedRange\":\"Roster!A4:D4\",\"updatedRows\":1,\"updatedColumns\":4,\"updatedCells\":4}}")));
        GOOGLE.stubFor(get(urlPathEqualTo("/drive/v3/files"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"files\":[]}")));
        GOOGLE.stubFor(
                post(urlPathEqualTo("/drive/v3/files"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"id\":\"1FolderAda\",\"name\":\"Onboarding Ada Lovelace\",\"webViewLink\":\"https://drive.google.com/drive/folders/1FolderAda\"}")));
        GOOGLE.stubFor(
                post(urlPathEqualTo("/upload/drive/v3/files"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"id\":\"1LetterAda\",\"name\":\"Welcome letter - Ada Lovelace.txt\",\"mimeType\":\"text/plain\",\"webViewLink\":\"https://drive.google.com/file/d/1LetterAda/view\"}")));
        GOOGLE.stubFor(
                post(urlPathEqualTo("/drive/v3/files/1FolderAda/permissions"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"kind\":\"drive#permission\",\"id\":\"perm-ada\",\"type\":\"user\",\"role\":\"reader\"}")));
    }

    @Test
    void aNewEmployeeIsAddedToTheRosterAndGetsAFolderWithTheWelcomeLetter() {
        String id = onboarding.onboard("Ada Lovelace", "ada@example.com", "Engineering", "2026-03-02");

        assertThat(endedActivities(id))
                .contains("appendRoster", "createFolder", "uploadLetter", "shareFolder", "onboarded");
        GOOGLE.verify(
                postRequestedFor(urlPathEqualTo("/v4/spreadsheets/" + SHEET + "/values/Roster!A1:append"))
                        .withHeader("Authorization", equalTo("Bearer ya29.it-token"))
                        .withQueryParam("valueInputOption", equalTo("RAW"))
                        .withRequestBody(
                                equalToJson(
                                        "{\"majorDimension\":\"ROWS\",\"values\":[[\"Ada Lovelace\",\"ada@example.com\",\"Engineering\",\"2026-03-02\"]]}")));
        GOOGLE.verify(
                postRequestedFor(urlPathEqualTo("/drive/v3/files"))
                        .withRequestBody(
                                equalToJson(
                                        "{\"name\":\"Onboarding Ada Lovelace\",\"mimeType\":\"application/vnd.google-apps.folder\",\"parents\":[\"0B7_RootFolderOfHr\"]}")));
        var upload = GOOGLE.findAll(postRequestedFor(urlPathEqualTo("/upload/drive/v3/files")))
                .get(0);
        assertThat(upload.getBodyAsString())
                .contains("\"name\":\"Welcome letter - Ada Lovelace.txt\"")
                .contains("\"parents\":[\"1FolderAda\"]")
                .contains("Dear Ada Lovelace,")
                .contains("welcome to the Engineering team! Your first day is 2026-03-02.");
        GOOGLE.verify(postRequestedFor(urlPathEqualTo("/drive/v3/files/1FolderAda/permissions"))
                .withQueryParam("sendNotificationEmail", equalTo("true"))
                .withRequestBody(
                        equalToJson("{\"type\":\"user\",\"role\":\"reader\",\"emailAddress\":\"ada@example.com\"}")));
        assertThat(variable(id, "rosterRange")).isEqualTo("Roster!A4:D4");
        assertThat(variable(id, "folderId")).isEqualTo("1FolderAda");
        assertThat(variable(id, "folderLink")).isEqualTo("https://drive.google.com/drive/folders/1FolderAda");
        assertThat(variable(id, "letterFileId")).isEqualTo("1LetterAda");
        assertThat(variable(id, "permissionId")).isEqualTo("perm-ada");
    }

    @Test
    void aMissingRosterSheetEndsTheProcessThroughTheBpmnErrorWithoutTouchingDrive() {
        GOOGLE.stubFor(
                post(urlPathEqualTo("/v4/spreadsheets/" + SHEET + "/values/Roster!A1:append"))
                        .atPriority(1)
                        .willReturn(
                                aResponse()
                                        .withStatus(404)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"error\":{\"code\":404,\"message\":\"Requested entity was not found.\",\"status\":\"NOT_FOUND\"}}")));

        String id = onboarding.onboard("Bob Builder", "bob@example.com", "Facilities", "2026-03-09");

        assertThat(endedActivities(id))
                .contains("rosterMissing", "rosterMissingEnd")
                .doesNotContain("createFolder", "onboarded");
        GOOGLE.verify(0, getRequestedFor(urlPathEqualTo("/drive/v3/files")));
        GOOGLE.verify(0, postRequestedFor(urlPathEqualTo("/drive/v3/files")));
    }

    @Test
    void aRateLimitedRosterAppendIsRetriedBeforeTheProcessContinues() {
        GOOGLE.stubFor(post(urlPathEqualTo("/v4/spreadsheets/" + SHEET + "/values/Roster!A1:append"))
                .inScenario("limit")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .atPriority(1)
                .willReturn(
                        aResponse()
                                .withStatus(429)
                                .withBody(
                                        "{\"error\":{\"code\":429,\"message\":\"Quota exceeded\",\"status\":\"RESOURCE_EXHAUSTED\"}}"))
                .willSetStateTo("open"));

        String id = onboarding.onboard("Ada Lovelace", "ada@example.com", "Engineering", "2026-03-02");

        assertThat(endedActivities(id)).contains("onboarded");
        GOOGLE.verify(2, postRequestedFor(urlPathEqualTo("/v4/spreadsheets/" + SHEET + "/values/Roster!A1:append")));
    }

    @Test
    void anUnexpectedGoogleErrorFailsTheTaskLoudlyAndLeavesNoHalfDoneState() {
        GOOGLE.stubFor(
                post(urlPathEqualTo("/drive/v3/files/1FolderAda/permissions"))
                        .atPriority(1)
                        .willReturn(
                                aResponse()
                                        .withStatus(400)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"error\":{\"code\":400,\"message\":\"Bad request for ada@example.com\",\"status\":\"INVALID_ARGUMENT\"}}")));

        assertThatThrownBy(() -> onboarding.onboard("Ada Lovelace", "ada@example.com", "Engineering", "2026-03-02"))
                .hasStackTraceContaining("HTTP 400 (INVALID_ARGUMENT)")
                .satisfies(e -> assertThat(String.valueOf(e.getMessage())).doesNotContain("ada@example.com"));
        assertThat(runtimeService.createProcessInstanceQuery().active().count()).isZero();
    }

    private Object variable(String processInstanceId, String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableName(name)
                .singleResult()
                .getValue();
    }

    private List<String> endedActivities(String processInstanceId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }
}
