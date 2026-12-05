/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * The Drive and Gmail operations against WireMock. Shapes: Drive v3 files.create / files.get /
 * files.list / permissions.create (https://developers.google.com/drive/api/reference/rest/v3/files,
 * https://developers.google.com/drive/api/reference/rest/v3/permissions), multipart upload
 * (https://developers.google.com/drive/api/guides/manage-uploads#multipart), export
 * (https://developers.google.com/drive/api/reference/rest/v3/files/export) and Gmail
 * users.messages.send (https://developers.google.com/gmail/api/reference/rest/v1/users.messages/send).
 */
class DriveAndGmailOperationsTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private GoogleWorkspaceClient client;

    @BeforeEach
    void setUp() {
        Fixture.stubToken(wm);
        client = Fixture.client(wm.baseUrl());
    }

    private Map<String, Object> run(Object... params) {
        return client.execute(Fixture.params(params), true);
    }

    // --- upload -------------------------------------------------------------------------------

    @Test
    void uploadSendsMetadataAndContentAsMultipartRelated() {
        wm.stubFor(
                post(urlPathEqualTo("/upload/drive/v3/files"))
                        .willReturn(
                                aResponse()
                                        .withBody(
                                                "{\"kind\":\"drive#file\",\"id\":\"FILE1\",\"name\":\"welcome.pdf\",\"mimeType\":\"application/pdf\",\"size\":\"11\",\"webViewLink\":\"https://drive.google.com/file/d/FILE1/view\",\"parents\":[\"FOLDER1\"]}")));

        Map<String, Object> result = run(
                "operation",
                "drive.upload",
                "name",
                "welcome.pdf",
                "parentId",
                "FOLDER1",
                "mimeType",
                "application/pdf",
                "content",
                new ByteArrayInputStream("hello bytes".getBytes(StandardCharsets.UTF_8)));

        assertThat(result)
                .containsEntry("fileId", "FILE1")
                .containsEntry("name", "welcome.pdf")
                .containsEntry("size", 11L)
                .containsEntry("webViewLink", "https://drive.google.com/file/d/FILE1/view");
        wm.verify(postRequestedFor(urlPathEqualTo("/upload/drive/v3/files"))
                .withQueryParam("uploadType", equalTo("multipart"))
                .withQueryParam("supportsAllDrives", equalTo("true"))
                .withHeader("Content-Type", matching("multipart/related; boundary=operaton-.+")));
        var request = wm.findAll(postRequestedFor(urlPathEqualTo("/upload/drive/v3/files")))
                .get(0);
        String boundary = request.getHeader("Content-Type").substring("multipart/related; boundary=".length());
        String body = request.getBodyAsString();
        String[] parts = body.split("--" + boundary);
        assertThat(parts[1]).contains("Content-Type: application/json; charset=UTF-8");
        assertThat(parts[1].substring(parts[1].indexOf("\r\n\r\n")).trim())
                .isEqualTo("{\"name\":\"welcome.pdf\",\"parents\":[\"FOLDER1\"],\"mimeType\":\"application/pdf\"}");
        assertThat(parts[2]).contains("Content-Type: application/pdf").contains("\r\n\r\nhello bytes\r\n");
        assertThat(body).endsWith("--" + boundary + "--");
    }

    @Test
    void uploadAcceptsTextAndBytesAndDefaultsTheMimeType() {
        wm.stubFor(post(urlPathEqualTo("/upload/drive/v3/files"))
                .willReturn(aResponse().withBody("{\"id\":\"F\"}")));

        Map<String, Object> text = run("operation", "drive.upload", "name", "a.txt", "content", "Grüße");
        run("operation", "drive.upload", "name", "a.bin", "content", new byte[] {1, 2, 3});

        assertThat(text).containsEntry("fileId", "F").containsEntry("size", null);
        List<String> bodies = wm.findAll(postRequestedFor(urlPathEqualTo("/upload/drive/v3/files"))).stream()
                .map(r -> r.getBodyAsString())
                .toList();
        assertThat(bodies.get(0)).contains("text/plain; charset=UTF-8").contains("Grüße");
        // the Drive file gets the bare type, the charset stays on the content part
        assertThat(bodies.get(0)).containsPattern("\"mimeType\"\\s*:\\s*\"text/plain\"");
        assertThat(bodies.get(1)).contains("application/octet-stream");
    }

    @Test
    void uploadRejectsOversizedBadTypedAndMissingContent() {
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setMaxUploadSize(4);
        GoogleWorkspaceClient small =
                Fixture.client(config, new Fixture.RecordingSleeper(), java.time.Clock.systemUTC());

        assertThatThrownBy(() -> small.execute(
                        Fixture.params("operation", "drive.upload", "name", "a", "content", "12345"), true))
                .hasMessageContaining("more than max-upload-size 4 bytes");
        assertThatThrownBy(() -> small.execute(
                        Fixture.params(
                                "operation",
                                "drive.upload",
                                "name",
                                "a",
                                "content",
                                new ByteArrayInputStream(new byte[100])),
                        true))
                .hasMessageContaining("more than max-upload-size 4 bytes");
        assertThatThrownBy(() -> run("operation", "drive.upload", "name", "a", "content", 42))
                .hasMessageContaining("must be a file variable, bytes or text, was Integer");
        assertThatThrownBy(() -> run("operation", "drive.upload", "name", "a"))
                .hasMessageContaining("parameter 'content' is required");
        assertThatThrownBy(() ->
                        run("operation", "drive.upload", "name", "a", "content", "x", "mimeType", "a/b\r\nX: SECRET"))
                .hasMessageContaining("control characters")
                .hasMessageNotContaining("SECRET");
        assertThatThrownBy(() -> run("operation", "drive.upload", "name", "a", "content", "x", "parentId", "a b"))
                .hasMessageContaining("not a valid Google id");
        wm.verify(0, postRequestedFor(urlPathEqualTo("/upload/drive/v3/files")));
    }

    // --- download -----------------------------------------------------------------------------

    @Test
    void downloadReturnsTheBytesAndAFileValue() {
        wm.stubFor(
                get(urlPathEqualTo("/drive/v3/files/FILE1"))
                        .withQueryParam("fields", equalTo("id,name,mimeType,size"))
                        .willReturn(
                                aResponse()
                                        .withBody(
                                                "{\"id\":\"FILE1\",\"name\":\"report.pdf\",\"mimeType\":\"application/pdf\",\"size\":\"5\"}")));
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files/FILE1"))
                .withQueryParam("alt", equalTo("media"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/pdf")
                        .withBody("%PDF-")));

        Map<String, Object> result = run("operation", "drive.download", "fileId", "FILE1");

        assertThat(result)
                .containsEntry("name", "report.pdf")
                .containsEntry("mimeType", "application/pdf")
                .containsEntry("size", 5L);
        assertThat((byte[]) result.get("content")).isEqualTo("%PDF-".getBytes(StandardCharsets.US_ASCII));
        FileValue file = (FileValue) result.get("file");
        assertThat(file.getFilename()).isEqualTo("report.pdf");
        assertThat(file.getMimeType()).isEqualTo("application/pdf");
    }

    @Test
    void downloadOfAGoogleNativeDocumentUsesExport() {
        wm.stubFor(
                get(urlPathEqualTo("/drive/v3/files/DOC1"))
                        .willReturn(
                                aResponse()
                                        .withBody(
                                                "{\"id\":\"DOC1\",\"name\":\"Plan\",\"mimeType\":\"application/vnd.google-apps.document\"}")));
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files/DOC1/export"))
                .withQueryParam("mimeType", equalTo("application/pdf"))
                .willReturn(aResponse().withBody("PDFDATA")));

        Map<String, Object> result =
                run("operation", "drive.download", "fileId", "DOC1", "exportMimeType", "application/pdf");

        assertThat(result).containsEntry("mimeType", "application/pdf").containsEntry("size", 7L);
    }

    @Test
    void downloadRefusesFilesAboveTheLimitBeforeFetchingTheContent() {
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files/BIG"))
                .willReturn(aResponse()
                        .withBody("{\"id\":\"BIG\",\"name\":\"b\",\"mimeType\":\"x/y\",\"size\":\"99999999999\"}")));

        assertThatThrownBy(() -> run("operation", "drive.download", "fileId", "BIG"))
                .hasMessageContaining("more than max-download-size");
        wm.verify(0, getRequestedFor(urlPathEqualTo("/drive/v3/files/BIG")).withQueryParam("alt", equalTo("media")));
    }

    @Test
    void downloadRefusesContentAboveTheLimitEvenWhenTheSizeWasNotAnnounced() {
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setMaxDownloadSize(3);
        GoogleWorkspaceClient small =
                Fixture.client(config, new Fixture.RecordingSleeper(), java.time.Clock.systemUTC());
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files/F"))
                .withQueryParam("fields", equalTo("id,name,mimeType,size"))
                .willReturn(aResponse().withBody("{\"id\":\"F\",\"name\":\"n\",\"mimeType\":\"x/y\"}")));
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files/F"))
                .withQueryParam("alt", equalTo("media"))
                .willReturn(aResponse().withBody("12345678")));

        assertThatThrownBy(() -> small.execute(Fixture.params("operation", "drive.download", "fileId", "F"), true))
                .hasMessageContaining("bytes");
    }

    // --- list ---------------------------------------------------------------------------------

    @Test
    void listFollowsPageTokensAndStopsAtMaxResults() {
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files"))
                .withQueryParam("pageSize", equalTo("2"))
                .withQueryParam(
                        "q", equalTo("'FOLDER1' in parents and trashed = false and (mimeType = 'application/pdf')"))
                .withQueryParam("orderBy", equalTo("name"))
                .willReturn(aResponse().withBody("""
                        {"kind":"drive#fileList","nextPageToken":"TOKEN2","incompleteSearch":false,"files":[
                          {"kind":"drive#file","id":"F1","name":"a.pdf","mimeType":"application/pdf"},
                          {"kind":"drive#file","id":"F2","name":"b.pdf","mimeType":"application/pdf"}]}""")));
        wm.stubFor(
                get(urlPathEqualTo("/drive/v3/files"))
                        .withQueryParam("pageToken", equalTo("TOKEN2"))
                        .willReturn(
                                aResponse()
                                        .withBody(
                                                "{\"files\":[{\"id\":\"F3\",\"name\":\"c.pdf\"},{\"id\":\"F4\",\"name\":\"d.pdf\"}],\"nextPageToken\":\"TOKEN3\"}")));

        Map<String, Object> all = run(
                "operation",
                "drive.list",
                "folderId",
                "FOLDER1",
                "pageSize",
                2,
                "maxResults",
                3,
                "orderBy",
                "name",
                "query",
                "mimeType = 'application/pdf'");

        assertThat(all).containsEntry("fileCount", 3).containsEntry("truncated", true);
        assertThat(all.get("filesJson").toString()).contains("\"id\":\"F3\"").doesNotContain("F4");
        wm.verify(2, getRequestedFor(urlPathEqualTo("/drive/v3/files")));
    }

    @Test
    void listReadsAllPagesWhenTheyFitAndReportsNotTruncated() {
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files"))
                .withQueryParam("pageToken", equalTo("T2"))
                .atPriority(1)
                .willReturn(aResponse().withBody("{\"files\":[{\"id\":\"F2\"}]}")));
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files"))
                .withQueryParam("includeItemsFromAllDrives", equalTo("true"))
                .willReturn(aResponse().withBody("{\"files\":[{\"id\":\"F1\"}],\"nextPageToken\":\"T2\"}")));

        Map<String, Object> result = run("operation", "drive.list", "folderId", "FOLDER1");

        assertThat(result).containsEntry("fileCount", 2).containsEntry("truncated", false);
    }

    @Test
    void listOfAnEmptyFolderReturnsNoFiles() {
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files")).willReturn(aResponse().withBody("{\"files\":[]}")));

        assertThat(run("operation", "drive.list", "folderId", "FOLDER1"))
                .containsEntry("fileCount", 0)
                .containsEntry("filesJson", "[]");
    }

    @Test
    void listValidatesTheFolderIdAndTheLimits() {
        assertThatThrownBy(() -> run("operation", "drive.list", "folderId", "x' or '1'='1"))
                .hasMessageContaining("not a valid Google id");
        assertThatThrownBy(() -> run("operation", "drive.list", "folderId", "F", "pageSize", 0))
                .hasMessageContaining("must be between 1 and 1000");
        assertThatThrownBy(() -> run("operation", "drive.list", "folderId", "F", "maxResults", "many"))
                .hasMessageContaining("must be a whole number");
    }

    // --- create folder ------------------------------------------------------------------------

    @Test
    void createFolderPostsAFolderMimeType() {
        wm.stubFor(
                post(urlPathEqualTo("/drive/v3/files"))
                        .willReturn(
                                aResponse()
                                        .withBody(
                                                "{\"kind\":\"drive#file\",\"id\":\"NEW1\",\"name\":\"Onboarding\",\"webViewLink\":\"https://drive.google.com/drive/folders/NEW1\"}")));

        Map<String, Object> result =
                run("operation", "drive.create-folder", "name", "Onboarding", "parentId", "PARENT1");

        assertThat(result).containsEntry("folderId", "NEW1").containsEntry("created", true);
        wm.verify(
                postRequestedFor(urlPathEqualTo("/drive/v3/files"))
                        .withRequestBody(
                                equalToJson(
                                        "{\"name\":\"Onboarding\",\"mimeType\":\"application/vnd.google-apps.folder\",\"parents\":[\"PARENT1\"]}")));
    }

    @Test
    void createFolderWithReuseExistingReturnsTheFolderOfThatNameAndEscapesTheQuery() {
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files"))
                .withQueryParam(
                        "q",
                        equalTo(
                                "name = 'O\\'Brien \\\\ team' and mimeType = 'application/vnd.google-apps.folder' and 'root' in parents and trashed = false"))
                .willReturn(aResponse().withBody("{\"files\":[{\"id\":\"OLD1\",\"name\":\"O'Brien \\\\ team\"}]}")));

        Map<String, Object> result =
                run("operation", "drive.create-folder", "name", "O'Brien \\ team", "reuseExisting", true);

        assertThat(result).containsEntry("folderId", "OLD1").containsEntry("created", false);
        wm.verify(0, postRequestedFor(urlPathEqualTo("/drive/v3/files")));
    }

    @Test
    void createFolderWithReuseExistingCreatesWhenNoneExists() {
        wm.stubFor(get(urlPathEqualTo("/drive/v3/files")).willReturn(aResponse().withBody("{\"files\":[]}")));
        wm.stubFor(post(urlPathEqualTo("/drive/v3/files"))
                .willReturn(aResponse().withBody("{\"id\":\"NEW2\",\"name\":\"x\"}")));

        assertThat(run("operation", "drive.create-folder", "name", "x", "reuseExisting", "true"))
                .containsEntry("folderId", "NEW2")
                .containsEntry("created", true);
    }

    // --- share --------------------------------------------------------------------------------

    @Test
    void shareGrantsAUserPermissionWithoutNotificationByDefault() {
        wm.stubFor(
                post(urlPathEqualTo("/drive/v3/files/FILE1/permissions"))
                        .willReturn(
                                aResponse()
                                        .withBody(
                                                "{\"kind\":\"drive#permission\",\"id\":\"PERM1\",\"type\":\"user\",\"role\":\"writer\",\"emailAddress\":\"bob@example.com\"}")));

        Map<String, Object> result = run(
                "operation",
                "drive.share",
                "fileId",
                "FILE1",
                "type",
                "user",
                "role",
                "writer",
                "emailAddress",
                "bob@example.com");

        assertThat(result)
                .containsEntry("permissionId", "PERM1")
                .containsEntry("role", "writer")
                .containsEntry("emailAddress", "bob@example.com");
        wm.verify(postRequestedFor(urlPathEqualTo("/drive/v3/files/FILE1/permissions"))
                .withQueryParam("sendNotificationEmail", equalTo("false"))
                .withRequestBody(
                        equalToJson("{\"type\":\"user\",\"role\":\"writer\",\"emailAddress\":\"bob@example.com\"}")));
    }

    @Test
    void shareWithNotificationAndMessage() {
        wm.stubFor(post(urlPathEqualTo("/drive/v3/files/FILE1/permissions"))
                .willReturn(aResponse().withBody("{\"id\":\"P\"}")));

        run(
                "operation",
                "drive.share",
                "fileId",
                "FILE1",
                "emailAddress",
                "bob@example.com",
                "sendNotification",
                true,
                "message",
                "Welcome");

        wm.verify(postRequestedFor(urlPathEqualTo("/drive/v3/files/FILE1/permissions"))
                .withQueryParam("sendNotificationEmail", equalTo("true"))
                .withQueryParam("emailMessage", equalTo("Welcome"))
                .withRequestBody(
                        equalToJson("{\"type\":\"user\",\"role\":\"reader\",\"emailAddress\":\"bob@example.com\"}")));
    }

    @Test
    void shareToADomainOrAnyoneSendsNoNotificationParameter() {
        wm.stubFor(post(urlPathEqualTo("/drive/v3/files/FILE1/permissions"))
                .willReturn(
                        aResponse().withBody("{\"id\":\"anyoneWithLink\",\"type\":\"anyone\",\"role\":\"reader\"}")));

        run(
                "operation",
                "drive.share",
                "fileId",
                "FILE1",
                "type",
                "domain",
                "domain",
                "example.com",
                "role",
                "commenter");
        Map<String, Object> anyone = run("operation", "drive.share", "fileId", "FILE1", "type", "anyone");

        assertThat(anyone).containsEntry("permissionId", "anyoneWithLink");
        var requests = wm.findAll(postRequestedFor(urlPathEqualTo("/drive/v3/files/FILE1/permissions")));
        assertThat(requests.get(0).getUrl()).doesNotContain("sendNotificationEmail");
        assertThat(requests.get(0).getBodyAsString())
                .isEqualTo("{\"type\":\"domain\",\"role\":\"commenter\",\"domain\":\"example.com\"}");
        assertThat(requests.get(1).getBodyAsString()).isEqualTo("{\"type\":\"anyone\",\"role\":\"reader\"}");
    }

    @Test
    void shareValidatesTypeRoleAndTheTargetWithoutEchoingValues() {
        assertThatThrownBy(
                        () -> run("operation", "drive.share", "fileId", "F", "emailAddress", "a@b.c", "role", "owner"))
                .hasMessageContaining("transferring ownership is not supported");
        assertThatThrownBy(
                        () -> run("operation", "drive.share", "fileId", "F", "emailAddress", "a@b.c", "role", "SECRET"))
                .hasMessageContaining("'role' must be one of")
                .hasMessageNotContaining("SECRET");
        assertThatThrownBy(() -> run("operation", "drive.share", "fileId", "F", "type", "SECRET"))
                .hasMessageContaining("'type' must be one of")
                .hasMessageNotContaining("SECRET");
        assertThatThrownBy(() -> run("operation", "drive.share", "fileId", "F"))
                .hasMessageContaining("'emailAddress' is required for type 'user'");
        assertThatThrownBy(() -> run("operation", "drive.share", "fileId", "F", "type", "domain"))
                .hasMessageContaining("'domain' is required");
        assertThatThrownBy(() -> run("operation", "drive.share", "fileId", "F", "emailAddress", "a@b.c, d@e.f"))
                .hasMessageContaining("not a single e-mail address")
                .hasMessageNotContaining("d@e.f");
        assertThatThrownBy(() -> run("operation", "drive.share", "fileId", "F", "type", "anyone", "domain", "x.y"))
                .hasMessageContaining("'domain' does not apply to type 'anyone'");
        assertThatThrownBy(() ->
                        run("operation", "drive.share", "fileId", "F", "type", "anyone", "sendNotification", true))
                .hasMessageContaining("only applies to type 'user' or 'group'");
        assertThatThrownBy(
                        () -> run("operation", "drive.share", "fileId", "F", "emailAddress", "a@b.c", "message", "hi"))
                .hasMessageContaining("needs type 'user' or 'group' and sendNotification=true");
    }

    // --- gmail --------------------------------------------------------------------------------

    @Test
    void gmailSendBuildsAnRfc822MessageAndReturnsTheIds() {
        wm.stubFor(post(urlPathEqualTo("/gmail/v1/users/me/messages/send"))
                .willReturn(aResponse()
                        .withBody("{\"id\":\"18c0ffee\",\"threadId\":\"18c0ffee\",\"labelIds\":[\"SENT\"]}")));

        Map<String, Object> result = run(
                "operation",
                "gmail.send",
                "to",
                "ada@example.com, bob@example.com",
                "cc",
                List.of("carol@example.com"),
                "bcc",
                "[\"dave@example.com\"]",
                "subject",
                "Willkommen, Zoë",
                "body",
                "Hallo Zoë, <b>willkommen</b>",
                "html",
                true);

        assertThat(result).containsEntry("messageId", "18c0ffee").containsEntry("threadId", "18c0ffee");
        var request = wm.findAll(postRequestedFor(urlPathEqualTo("/gmail/v1/users/me/messages/send")))
                .get(0);
        String raw = (String) Json.readObject(request.getBodyAsString()).get("raw");
        String mime = new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8);
        assertThat(mime)
                .startsWith(
                        "To: ada@example.com, bob@example.com\r\nCc: carol@example.com\r\nBcc: dave@example.com\r\n")
                .contains("Subject: =?UTF-8?B?"
                        + Base64.getEncoder().encodeToString("Willkommen, Zoë".getBytes(StandardCharsets.UTF_8))
                        + "?=\r\n")
                .contains("Content-Type: text/html; charset=UTF-8\r\n")
                .contains("Content-Transfer-Encoding: base64\r\n\r\n");
        String body = mime.substring(mime.indexOf("\r\n\r\n") + 4);
        assertThat(new String(Base64.getMimeDecoder().decode(body), StandardCharsets.UTF_8))
                .isEqualTo("Hallo Zoë, <b>willkommen</b>");
    }

    @Test
    void gmailSendKeepsAPlainAsciiSubjectAndSplitsLongEncodedSubjects() {
        wm.stubFor(post(urlPathEqualTo("/gmail/v1/users/me/messages/send"))
                .willReturn(aResponse().withBody("{\"id\":\"1\",\"threadId\":\"1\"}")));

        run("operation", "gmail.send", "to", "a@b.c", "subject", "Plain subject", "body", "x");
        run("operation", "gmail.send", "to", "a@b.c", "subject", "Ünïcödé ".repeat(20), "body", "x");

        List<String> mimes = wm.findAll(postRequestedFor(urlPathEqualTo("/gmail/v1/users/me/messages/send"))).stream()
                .map(r -> new String(
                        Base64.getUrlDecoder().decode((String)
                                Json.readObject(r.getBodyAsString()).get("raw")),
                        StandardCharsets.UTF_8))
                .toList();
        assertThat(mimes.get(0)).contains("Subject: Plain subject\r\n").contains("text/plain");
        String subject = mimes.get(1)
                .substring(mimes.get(1).indexOf("Subject: "), mimes.get(1).indexOf("MIME-Version"));
        for (String word : subject.substring("Subject: ".length()).trim().split("\r\n ")) {
            assertThat(word.length()).isLessThanOrEqualTo(75);
        }
    }

    @Test
    void gmailSendBoundsBodyAndRecipients() {
        assertThatThrownBy(() ->
                        run("operation", "gmail.send", "to", "a@b.c", "subject", "s", "body", "x".repeat(5_000_001)))
                .hasMessageContaining("more than 5000000 characters");
        assertThatThrownBy(() -> run(
                        "operation",
                        "gmail.send",
                        "to",
                        "a@b.c".repeat(1) + ",x@y.z".repeat(500),
                        "subject",
                        "s",
                        "body",
                        "b"))
                .hasMessageContaining("more than 500 addresses");
    }

    @Test
    void gmailSendRejectsHeaderInjectionAndMissingRecipients() {
        assertThatThrownBy(() -> run(
                        "operation",
                        "gmail.send",
                        "to",
                        "a@b.c",
                        "subject",
                        "Hi\r\nBcc: SECRET@evil.example",
                        "body",
                        "x"))
                .hasMessageContaining("must not contain line breaks")
                .hasMessageNotContaining("SECRET");
        assertThatThrownBy(() -> run(
                        "operation",
                        "gmail.send",
                        "to",
                        "a@b.c\r\nBcc: SECRET@evil.example",
                        "subject",
                        "s",
                        "body",
                        "x"))
                .hasMessageContaining("not a single e-mail address")
                .hasMessageNotContaining("SECRET");
        assertThatThrownBy(() -> run("operation", "gmail.send", "subject", "s", "body", "x"))
                .hasMessageContaining("'to' needs at least one address");
        assertThatThrownBy(() -> run("operation", "gmail.send", "to", "a@b.c", "subject", "s"))
                .hasMessageContaining("parameter 'body' is required");
        wm.verify(0, postRequestedFor(urlPathEqualTo("/gmail/v1/users/me/messages/send")));
    }
}
