/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.binaryEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.variable.Variables;

/**
 * Every operation against the stubbed Graph. Request and response payloads are the examples of the
 * Graph REST reference (v1.0), cited per test.
 */
class GraphActionTest {

    private GraphAccountRegistry registry;

    @BeforeEach
    void setUp() {
        GraphStub.reset();
        registry = new GraphAccountRegistry(Map.of("app", GraphStub.app(), "user", GraphStub.delegated()), "app");
    }

    private Map<String, Object> run(GraphAction action, Object... keyValues) {
        java.util.Map<String, Object> parameters = new java.util.HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            parameters.put((String) keyValues[i], keyValues[i + 1]);
        }
        return action.execute(registry, parameters);
    }

    // --- mail ---------------------------------------------------------------------------------

    @Test
    void sendMailPostsTheDocumentedMessageWithAFileAttachment() {
        // https://learn.microsoft.com/en-us/graph/api/user-sendmail?view=graph-rest-1.0#example-3-create-a-message-with-a-file-attachment-and-send-the-message
        GraphStub.SERVER.stubFor(post(urlEqualTo("/v1.0/users/robot@contoso.com/sendMail"))
                .willReturn(aResponse().withStatus(202).withHeader("request-id", "mail-req-1")));

        Map<String, Object> out = run(
                GraphAction.MAIL_SEND,
                "to",
                "meganb@contoso.com",
                "cc",
                List.of("danas@contoso.com"),
                "subject",
                "Meet for lunch?",
                "body",
                "The new cafeteria is open.",
                "attachment",
                "Hello World!".getBytes(StandardCharsets.UTF_8),
                "attachmentName",
                "attachment.txt",
                "attachmentContentType",
                "text/plain",
                "saveToSentItems",
                false);

        GraphStub.SERVER.verify(postRequestedFor(urlEqualTo("/v1.0/users/robot@contoso.com/sendMail"))
                .withHeader("Authorization", equalTo("Bearer " + GraphStub.TOKEN))
                .withRequestBody(equalToJson("""
                        {
                          "message": {
                            "subject": "Meet for lunch?",
                            "body": {"contentType": "Text", "content": "The new cafeteria is open."},
                            "toRecipients": [{"emailAddress": {"address": "meganb@contoso.com"}}],
                            "ccRecipients": [{"emailAddress": {"address": "danas@contoso.com"}}],
                            "attachments": [{
                              "@odata.type": "#microsoft.graph.fileAttachment",
                              "name": "attachment.txt",
                              "contentType": "text/plain",
                              "contentBytes": "SGVsbG8gV29ybGQh"
                            }]
                          },
                          "saveToSentItems": false
                        }
                        """)));
        assertThat(out)
                .containsEntry("user", "robot@contoso.com")
                .containsEntry("accepted", true)
                .containsEntry("recipientCount", 2)
                .containsEntry("attachmentCount", 1)
                .containsEntry("requestId", "mail-req-1");
    }

    @Test
    void sendMailAsASharedMailboxWithHtmlAndRecipientLists() {
        GraphStub.SERVER.stubFor(post(urlEqualTo("/v1.0/users/shared@contoso.com/sendMail"))
                .willReturn(aResponse().withStatus(202)));
        run(
                GraphAction.MAIL_SEND,
                "user",
                "shared@contoso.com",
                "to",
                "a@x.com, b@x.com;c@x.com",
                "bcc",
                "d@x.com",
                "subject",
                "Hi",
                "body",
                "<b>Hi</b>",
                "contentType",
                "html",
                "importance",
                "HIGH");
        var request = GraphStub.SERVER
                .findAll(postRequestedFor(urlEqualTo("/v1.0/users/shared@contoso.com/sendMail")))
                .get(0);
        assertThat(request.getBodyAsString())
                .contains("\"contentType\":\"HTML\"", "\"importance\":\"high\"", "c@x.com", "bccRecipients")
                .doesNotContain("saveToSentItems");
    }

    @Test
    void sendMailRefusesBadInputBeforeAnyHttpCall() {
        assertThatThrownBy(() -> run(GraphAction.MAIL_SEND, "subject", "s", "body", "b"))
                .hasMessageContaining("'to' needs at least one recipient");
        assertThatThrownBy(() -> run(GraphAction.MAIL_SEND, "to", "not-an-address", "subject", "s", "body", "b"))
                .hasMessageContaining("entry 1 of 'to' is not an e-mail address");
        assertThatThrownBy(() -> run(GraphAction.MAIL_SEND, "to", "a@x.com", "body", "b"))
                .hasMessageContaining("parameter 'subject' is required");
        assertThatThrownBy(() ->
                        run(GraphAction.MAIL_SEND, "to", "a@x.com", "subject", "s", "body", "b", "contentType", "rtf"))
                .hasMessageContaining("'contentType' must be 'text' or 'html'");
        assertThatThrownBy(() -> run(
                        GraphAction.MAIL_SEND, "to", "a@x.com", "subject", "s", "body", "b", "attachment", new byte[1]))
                .hasMessageContaining("attachment 1 has no name");
        GraphStub.SERVER.verify(0, postRequestedFor(urlEqualTo("/v1.0/users/robot@contoso.com/sendMail")));
    }

    @Test
    void anAttachmentAboveTheLimitFailsLoudly() {
        GraphAccountConfig small = GraphStub.app();
        small.setMaxAttachmentBytes(10);
        GraphAccountRegistry limited = new GraphAccountRegistry(Map.of("app", small), null);
        assertThatThrownBy(() -> GraphAction.MAIL_SEND.execute(
                        limited,
                        Map.of(
                                "to", "a@x.com",
                                "subject", "s",
                                "body", "b",
                                "attachments", List.of(Map.of("name", "big.bin", "content", new byte[11])))))
                .hasMessageContaining("attachment 1 is larger than the configured limit of 10 bytes");
    }

    // --- drive upload ---------------------------------------------------------------------------

    @Test
    void uploadPutsTheBytesToThePathAndReturnsTheDriveItem() {
        // https://learn.microsoft.com/en-us/graph/api/driveitem-put-content?view=graph-rest-1.0#example-1-upload-a-new-file
        GraphStub.SERVER.stubFor(put(urlPathEqualTo(
                        "/v1.0/drives/b!defaultDrive/root:/Contracts/2026/signed%20contract.pdf:/content"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"0123456789abc\",\"name\":\"FileB.txt\",\"size\":35,\"file\":{}}")));

        Map<String, Object> out = run(
                GraphAction.DRIVE_UPLOAD,
                "path",
                "/Contracts//2026/signed contract.pdf",
                "content",
                "The contents of the file goes here.",
                "contentType",
                "application/pdf");

        GraphStub.SERVER.verify(putRequestedFor(urlPathEqualTo(
                        "/v1.0/drives/b!defaultDrive/root:/Contracts/2026/signed%20contract.pdf:/content"))
                .withQueryParam("@microsoft.graph.conflictBehavior", equalTo("replace"))
                .withHeader("Content-Type", equalTo("application/pdf"))
                .withHeader("Authorization", equalTo("Bearer " + GraphStub.TOKEN))
                .withRequestBody(
                        binaryEqualTo("The contents of the file goes here.".getBytes(StandardCharsets.UTF_8))));
        assertThat(out)
                .containsEntry("itemId", "0123456789abc")
                .containsEntry("name", "FileB.txt")
                .containsEntry("size", 35L)
                .containsKeys("webUrl", "eTag", "driveId");
    }

    @Test
    void uploadToAFolderTakesTheFileNameAndTypeOfAFileVariable() {
        GraphStub.SERVER.stubFor(put(urlPathEqualTo(
                        "/v1.0/sites/contoso.sharepoint.com,guid1,guid2/drive/root:/Inbox/scan.pdf:/content"))
                .willReturn(aResponse().withStatus(201).withBody("{\"id\":\"1\",\"name\":\"scan.pdf\",\"size\":3}")));
        var file = Variables.fileValue("scan.pdf")
                .file(new byte[] {1, 2, 3})
                .mimeType("application/pdf")
                .create();

        run(
                GraphAction.DRIVE_UPLOAD,
                "siteId",
                "contoso.sharepoint.com,guid1,guid2",
                "path",
                "Inbox/",
                "content",
                file,
                "conflictBehavior",
                "rename");

        GraphStub.SERVER.verify(putRequestedFor(urlPathEqualTo(
                        "/v1.0/sites/contoso.sharepoint.com,guid1,guid2/drive/root:/Inbox/scan.pdf:/content"))
                .withQueryParam("@microsoft.graph.conflictBehavior", equalTo("rename"))
                .withHeader("Content-Type", equalTo("application/pdf")));
    }

    @Test
    void uploadRefusesBadPathsConflictBehaviorsAndMissingContent() {
        assertThatThrownBy(() -> run(GraphAction.DRIVE_UPLOAD, "path", "a/../b", "content", "x"))
                .hasMessageContaining("must not contain '.' or '..'");
        assertThatThrownBy(() -> run(GraphAction.DRIVE_UPLOAD, "path", "// ", "content", "x"))
                .hasMessageContaining("names no file or folder");
        assertThatThrownBy(
                        () -> run(GraphAction.DRIVE_UPLOAD, "path", "a.txt", "content", "x", "conflictBehavior", "x"))
                .hasMessageContaining("'conflictBehavior' must be one of [fail, rename, replace]");
        assertThatThrownBy(() -> run(GraphAction.DRIVE_UPLOAD, "path", "a.txt"))
                .hasMessageContaining("parameter 'content' is required");
        assertThatThrownBy(() -> run(GraphAction.DRIVE_UPLOAD, "path", "folder/", "content", "x"))
                .hasMessageContaining("content has no file name");
        assertThatThrownBy(() -> run(GraphAction.DRIVE_UPLOAD, "content", "x"))
                .hasMessageContaining("parameter 'path' is required");
    }

    @Test
    void uploadAboveTheConfiguredLimitFailsBeforeTheCall() {
        GraphAccountConfig small = GraphStub.app();
        small.setMaxUploadBytes(4);
        GraphAccountRegistry limited = new GraphAccountRegistry(Map.of("app", small), null);
        assertThatThrownBy(() -> GraphAction.DRIVE_UPLOAD.execute(
                        limited, Map.of("path", "a.bin", "content", new ByteArrayInputStream(new byte[5]))))
                .hasMessageContaining("larger than the configured limit of 4 bytes");
    }

    @Test
    void withoutAnyDriveLocationUploadFailsAndSaysWhatToConfigure() {
        GraphAccountConfig bare = GraphStub.app();
        bare.setDefaultDriveId(null);
        bare.setDefaultUser(null);
        GraphAccountRegistry noDrive = new GraphAccountRegistry(Map.of("app", bare), null);
        assertThatThrownBy(() -> GraphAction.DRIVE_UPLOAD.execute(noDrive, Map.of("path", "a", "content", "x")))
                .hasMessageContaining("no drive: give 'driveId', 'siteId' or 'user'");
    }

    // --- drive download ---------------------------------------------------------------------------

    @Test
    void downloadReadsTheMetadataThenFollowsTheRedirectWithoutTheToken() {
        // https://learn.microsoft.com/en-us/graph/api/driveitem-get-content?view=graph-rest-1.0#response
        // (302 with a pre-authenticated Location; no Authorization header for that URL)
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/root:/Contracts/signed.pdf:"))
                .withQueryParam("$select", equalTo("id,name,size,webUrl,eTag,file,parentReference"))
                .willReturn(aResponse()
                        .withBody("{\"id\":\"01ABC\",\"name\":\"signed.pdf\",\"size\":12,\"eTag\":\"\\\"{E1},1\\\"\","
                                + "\"webUrl\":\"https://contoso.sharepoint.com/signed.pdf\","
                                + "\"parentReference\":{\"driveId\":\"b!defaultDrive\"},"
                                + "\"file\":{\"mimeType\":\"application/pdf\"}}")));
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/root:/Contracts/signed.pdf:/content"))
                .willReturn(aResponse()
                        .withStatus(302)
                        .withHeader("Location", GraphStub.url() + "/files/y23vmagahszhxzlcvhasdhasghasodfi")));
        GraphStub.SERVER.stubFor(get(urlEqualTo("/files/y23vmagahszhxzlcvhasdhasghasodfi"))
                .willReturn(aResponse().withBody("%PDF-signed!!")));

        Map<String, Object> out = run(GraphAction.DRIVE_DOWNLOAD, "path", "Contracts/signed.pdf");

        GraphStub.SERVER.verify(getRequestedFor(urlEqualTo("/files/y23vmagahszhxzlcvhasdhasghasodfi"))
                .withHeader("Authorization", absent()));
        GraphDownload download = (GraphDownload) out.get("download");
        assertThat(download.getText()).isEqualTo("%PDF-signed!!");
        assertThat(download.getFileName()).isEqualTo("signed.pdf");
        assertThat(download.getContentType()).isEqualTo("application/pdf");
        assertThat(download.getFileValue().getFilename()).isEqualTo("signed.pdf");
        assertThat(out)
                .containsEntry("itemId", "01ABC")
                .containsEntry("driveId", "b!defaultDrive")
                .containsEntry("contentType", "application/pdf")
                .containsEntry("size", 12L);
    }

    /**
     * Class guard: every caller-supplied value that {@link GraphAction} puts into a request path as one segment. The
     * encoding keeps the dot, so '.' and '..' must be refused before any request (RFC 3986 section 5.2.4).
     */
    @Test
    void dotSegmentsAreRefusedInEveryPathSegmentBeforeAnyRequest() {
        Object[][] table = {
            // action, parameter under test, the other parameters the action needs
            {GraphAction.MAIL_SEND, "user", new Object[] {"to", "a@x.com", "subject", "s", "body", "b"}},
            {GraphAction.DRIVE_UPLOAD, "driveId", new Object[] {"path", "a.txt", "content", "x"}},
            {GraphAction.DRIVE_UPLOAD, "siteId", new Object[] {"path", "a.txt", "content", "x"}},
            {GraphAction.DRIVE_UPLOAD, "user", new Object[] {"path", "a.txt", "content", "x"}},
            {GraphAction.DRIVE_DOWNLOAD, "driveId", new Object[] {"itemId", "i1"}},
            {GraphAction.DRIVE_DOWNLOAD, "itemId", new Object[] {"driveId", "d1"}},
            {GraphAction.DRIVE_LIST, "driveId", new Object[] {}},
            {GraphAction.DRIVE_LIST, "siteId", new Object[] {}},
            {GraphAction.DRIVE_LIST, "user", new Object[] {}},
            {GraphAction.TEAMS_POST_MESSAGE, "teamId", new Object[] {"channelId", "c1", "content", "x"}},
            {GraphAction.TEAMS_POST_MESSAGE, "channelId", new Object[] {"teamId", "t1", "content", "x"}},
            {
                GraphAction.TEAMS_POST_MESSAGE,
                "replyToId",
                new Object[] {"teamId", "t1", "channelId", "c1", "content", "x"}
            },
            {GraphAction.TODO_CREATE_TASK, "user", new Object[] {"listId", "l1", "title", "t"}},
            {GraphAction.TODO_CREATE_TASK, "listId", new Object[] {"user", "u1", "title", "t"}},
        };
        for (Object[] row : table) {
            for (String dots : new String[] {".", "..", ""}) {
                if (dots.isEmpty()
                        && !row[1].equals("teamId")
                        && !row[1].equals("channelId")
                        && !row[1].equals("listId")) {
                    continue; // a blank optional parameter means "not given" and falls back to the account default
                }
                java.util.List<Object> arguments =
                        new java.util.ArrayList<>(java.util.Arrays.asList((Object[]) row[2]));
                arguments.add(row[1]);
                arguments.add(dots);
                assertThatThrownBy(() -> run((GraphAction) row[0], arguments.toArray()))
                        .as("%s %s=%s", row[0], row[1], dots)
                        .isInstanceOf(GraphException.class)
                        .hasMessageContaining(
                                dots.isEmpty()
                                        ? "parameter '" + row[1] + "' is required"
                                        : "The parameter '" + row[1] + "' must not be empty, '.' or '..'");
            }
        }
        GraphStub.SERVER.verify(0, anyRequestedFor(urlPathMatching("/v1.0/.*")));
    }

    /** The account defaults (default-drive-id, default-site-id, default-user) are path segments as well. */
    @Test
    void dotSegmentAccountDefaultsAreRefusedBeforeAnyRequest() {
        for (String bad : new String[] {".", "..", ""}) {
            for (String which : new String[] {"default-drive-id", "default-site-id", "default-user"}) {
                GraphAccountConfig config = GraphStub.app();
                config.setDefaultDriveId(which.equals("default-drive-id") ? bad : null);
                config.setDefaultSiteId(which.equals("default-site-id") ? bad : null);
                config.setDefaultUser(which.equals("default-user") ? bad : null);
                GraphAccountRegistry own = new GraphAccountRegistry(Map.of("app", config), "app");
                assertThatThrownBy(() -> GraphAction.DRIVE_LIST.execute(own, new java.util.HashMap<>()))
                        .as("%s=%s", which, bad)
                        .isInstanceOf(GraphException.class)
                        .hasMessageContaining("The parameter '" + which + "' must not be empty, '.' or '..'");
            }
        }
        GraphStub.SERVER.verify(0, anyRequestedFor(urlPathMatching("/v1.0/.*")));
    }

    @Test
    void dottedSegmentsAreStillSentUnchanged() {
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/d.1/items/i.1"))
                .willReturn(aResponse().withBody("{\"id\":\"i.1\",\"name\":\"a.txt\",\"size\":2,\"file\":{}}")));
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/d.1/items/i.1/content"))
                .willReturn(aResponse().withBody("hi")));
        Map<String, Object> out = run(GraphAction.DRIVE_DOWNLOAD, "driveId", "d.1", "itemId", "i.1");
        assertThat(((GraphDownload) out.get("download")).getText()).isEqualTo("hi");
    }

    @Test
    void downloadByItemIdUsesTheItemsEndpoint() {
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/d1/items/01XYZ"))
                .willReturn(aResponse().withBody("{\"id\":\"01XYZ\",\"name\":\"a.txt\",\"size\":2,\"file\":{}}")));
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/d1/items/01XYZ/content"))
                .willReturn(aResponse().withBody("hi")));
        Map<String, Object> out = run(GraphAction.DRIVE_DOWNLOAD, "driveId", "d1", "itemId", "01XYZ");
        assertThat(((GraphDownload) out.get("download")).getText()).isEqualTo("hi");
    }

    @Test
    void downloadRefusesFoldersAndFilesAboveTheLimitBeforeFetchingTheContent() {
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/d1/items/folder"))
                .willReturn(aResponse()
                        .withBody("{\"id\":\"folder\",\"name\":\"Documents\",\"folder\":{\"childCount\":4}}")));
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/d1/items/big"))
                .willReturn(
                        aResponse().withBody("{\"id\":\"big\",\"name\":\"big.iso\",\"size\":99999999,\"file\":{}}")));
        assertThatThrownBy(() -> run(GraphAction.DRIVE_DOWNLOAD, "driveId", "d1", "itemId", "folder"))
                .hasMessageContaining("is not a file");
        assertThatThrownBy(() -> run(GraphAction.DRIVE_DOWNLOAD, "driveId", "d1", "itemId", "big", "maxSize", 1000))
                .hasMessageContaining("the file is 99999999 bytes, more than the allowed 1000");
        assertThatThrownBy(() -> run(GraphAction.DRIVE_DOWNLOAD, "driveId", "d1"))
                .hasMessageContaining("one of 'path' or 'itemId' is required");
        GraphStub.SERVER.verify(0, getRequestedFor(urlPathEqualTo("/v1.0/drives/d1/items/big/content")));
    }

    @Test
    void aBodyLargerThanTheMetadataAnnouncedIsStillCapped() {
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/d1/items/liar"))
                .willReturn(aResponse().withBody("{\"id\":\"liar\",\"name\":\"x\",\"size\":1,\"file\":{}}")));
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/d1/items/liar/content"))
                .willReturn(aResponse().withBody("0123456789")));
        assertThatThrownBy(() -> run(GraphAction.DRIVE_DOWNLOAD, "driveId", "d1", "itemId", "liar", "maxSize", 5))
                .hasMessageContaining("larger than the allowed 5 bytes");
    }

    // --- drive list -------------------------------------------------------------------------------

    @Test
    void listReturnsTheChildrenOfTheRootAndFollowsNextLinks() {
        // https://learn.microsoft.com/en-us/graph/api/driveitem-list-children?view=graph-rest-1.0#response
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/root/children"))
                .withQueryParam("$top", equalTo("200"))
                .willReturn(aResponse()
                        .withBody("{\"value\":[{\"name\":\"myfile.jpg\",\"size\":2048,\"file\":{}},"
                                + "{\"name\":\"Documents\",\"folder\":{\"childCount\":4}}],"
                                + "\"@odata.nextLink\":\"" + GraphStub.url() + "/v1.0/next-page?$skiptoken=abc\"}")));
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/next-page"))
                .withQueryParam("$skiptoken", equalTo("abc"))
                .withHeader("Authorization", equalTo("Bearer " + GraphStub.TOKEN))
                .willReturn(aResponse()
                        .withBody("{\"value\":[{\"name\":\"Photos\",\"folder\":{\"childCount\":203}},"
                                + "{\"name\":\"my sheet(1).xlsx\",\"size\":197}]}")));

        Map<String, Object> out = run(GraphAction.DRIVE_LIST);

        assertThat(out).containsEntry("count", 4).containsEntry("truncated", false);
        assertThat((String) out.get("itemsJson"))
                .contains("\"name\":\"myfile.jpg\"", "\"folder\":true", "\"name\":\"my sheet(1).xlsx\"");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("items");
        assertThat(items)
                .extracting(i -> i.get("name"))
                .containsExactly("myfile.jpg", "Documents", "Photos", "my sheet(1).xlsx");
    }

    @Test
    void listOfAFolderByPathStopsAtMaxItemsAndSaysItWasTruncated() {
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/root:/Contracts/2026:/children"))
                .withQueryParam("$top", equalTo("2"))
                .willReturn(aResponse()
                        .withBody("{\"value\":[{\"name\":\"a\"},{\"name\":\"b\"}],\"@odata.nextLink\":\""
                                + GraphStub.url() + "/v1.0/more\"}")));
        Map<String, Object> out = run(GraphAction.DRIVE_LIST, "path", "Contracts/2026", "maxItems", 2);
        assertThat(out).containsEntry("count", 2).containsEntry("truncated", true);
        GraphStub.SERVER.verify(0, getRequestedFor(urlPathEqualTo("/v1.0/more")));
        assertThatThrownBy(() -> run(GraphAction.DRIVE_LIST, "maxItems", 0))
                .hasMessageContaining("'maxItems' must be between 1 and 5000");
    }

    @Test
    void truncatedMeansAFurtherPageWasAnnouncedNotThatItHasItems() {
        // README: "truncated" is true when maxItems were collected and Graph announced a next page
        // (@odata.nextLink); that page is not fetched and may be empty.
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/root/children"))
                .willReturn(aResponse()
                        .withBody("{\"value\":[{\"name\":\"a\"}],\"@odata.nextLink\":\"" + GraphStub.url()
                                + "/v1.0/empty-next\"}")));
        GraphStub.SERVER.stubFor(
                get(urlPathEqualTo("/v1.0/empty-next")).willReturn(aResponse().withBody("{\"value\":[]}")));
        assertThat(run(GraphAction.DRIVE_LIST, "maxItems", 1))
                .containsEntry("count", 1)
                .containsEntry("truncated", true);
        GraphStub.SERVER.verify(0, getRequestedFor(urlPathEqualTo("/v1.0/empty-next")));
    }

    @Test
    void aPageThatEndsExactlyAtMaxItemsWithoutNextLinkIsNotTruncated() {
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/root/children"))
                .willReturn(aResponse().withBody("{\"value\":[{\"name\":\"a\"},{\"name\":\"b\"}]}")));
        assertThat(run(GraphAction.DRIVE_LIST, "maxItems", 2))
                .containsEntry("count", 2)
                .containsEntry("truncated", false);
    }

    // --- teams ------------------------------------------------------------------------------------

    @Test
    void teamsPostsTheDocumentedChannelMessageAsTheDelegatedAccount() {
        // https://learn.microsoft.com/en-us/graph/api/chatmessage-post?view=graph-rest-1.0
        String channel = "19:4a95f7d8db4c4e7fae857bcebe0623e6@thread.tacv2";
        GraphStub.SERVER.stubFor(post(urlPathEqualTo("/v1.0/teams/fbe2bf47-16c8-47cf-b4a5-4b9b187c508b/channels/"
                        + channel.replace(":", "%3A") + "/messages"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":\"1616990032035\",\"messageType\":\"message\","
                                + "\"createdDateTime\":\"2021-03-29T03:53:52.035Z\","
                                + "\"body\":{\"contentType\":\"text\",\"content\":\"Hello World\"}}")));

        Map<String, Object> out = run(
                GraphAction.TEAMS_POST_MESSAGE,
                "account",
                "user",
                "teamId",
                "fbe2bf47-16c8-47cf-b4a5-4b9b187c508b",
                "channelId",
                channel,
                "content",
                "Hello World");

        GraphStub.SERVER.verify(postRequestedFor(
                        urlPathEqualTo("/v1.0/teams/fbe2bf47-16c8-47cf-b4a5-4b9b187c508b/channels/"
                                + channel.replace(":", "%3A") + "/messages"))
                .withRequestBody(equalToJson("{\"body\":{\"contentType\":\"text\",\"content\":\"Hello World\"}}")));
        assertThat(out)
                .containsEntry("messageId", "1616990032035")
                .containsEntry("createdDateTime", "2021-03-29T03:53:52.035Z");
        // the delegated account asked for a refresh token grant
        GraphStub.SERVER.verify(postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH))
                .withRequestBody(
                        com.github.tomakehurst.wiremock.client.WireMock.containing("grant_type=refresh_token")));
    }

    @Test
    void teamsRepliesGoToTheRepliesEndpointWithHtmlAndImportance() {
        GraphStub.SERVER.stubFor(post(urlPathEqualTo("/v1.0/teams/t/channels/c/messages/m1/replies"))
                .willReturn(aResponse().withStatus(201).withBody("{\"id\":\"r1\"}")));
        run(
                GraphAction.TEAMS_POST_MESSAGE,
                "teamId",
                "t",
                "channelId",
                "c",
                "replyToId",
                "m1",
                "content",
                "<b>done</b>",
                "contentType",
                "html",
                "importance",
                "urgent",
                "subject",
                "Status");
        GraphStub.SERVER.verify(postRequestedFor(urlPathEqualTo("/v1.0/teams/t/channels/c/messages/m1/replies"))
                .withRequestBody(equalToJson("{\"subject\":\"Status\",\"importance\":\"urgent\","
                        + "\"body\":{\"contentType\":\"html\",\"content\":\"<b>done</b>\"}}")));
    }

    // --- planner ----------------------------------------------------------------------------------

    @Test
    void plannerCreatesTheDocumentedTask() {
        // https://learn.microsoft.com/en-us/graph/api/planner-post-tasks?view=graph-rest-1.0#example
        GraphStub.SERVER.stubFor(
                post(urlEqualTo("/v1.0/planner/tasks"))
                        .willReturn(
                                aResponse()
                                        .withStatus(201)
                                        .withBody(
                                                "{\"planId\":\"xqQg5FS2LkCp935s-FIFm2QAFkHM\",\"bucketId\":\"hsOf2dhOJkqyYYZEtdzDe2QAIUCR\","
                                                        + "\"title\":\"Update client list\",\"orderHint\":\"85752723360752+\","
                                                        + "\"id\":\"01gzSlKkIUSUl6DF_EilrmQAKDhh\",\"@odata.etag\":\"W/\\\"JzEtVGFzayBAQEBAQEBAQEBAQEBAQEBAWCc=\\\"\"}")));

        Map<String, Object> out = run(
                GraphAction.PLANNER_CREATE_TASK,
                "planId",
                "xqQg5FS2LkCp935s-FIFm2QAFkHM",
                "bucketId",
                "hsOf2dhOJkqyYYZEtdzDe2QAIUCR",
                "title",
                "Update client list",
                "assignees",
                "fbab97d0-4932-4511-b675-204639209557",
                "dueDateTime",
                "2026-12-31T17:00:00+01:00");

        GraphStub.SERVER.verify(
                postRequestedFor(urlEqualTo("/v1.0/planner/tasks")).withRequestBody(equalToJson("""
                        {
                          "planId": "xqQg5FS2LkCp935s-FIFm2QAFkHM",
                          "bucketId": "hsOf2dhOJkqyYYZEtdzDe2QAIUCR",
                          "title": "Update client list",
                          "dueDateTime": "2026-12-31T16:00:00Z",
                          "assignments": {
                            "fbab97d0-4932-4511-b675-204639209557": {
                              "@odata.type": "#microsoft.graph.plannerAssignment",
                              "orderHint": " !"
                            }
                          }
                        }
                        """)));
        assertThat(out)
                .containsEntry("taskId", "01gzSlKkIUSUl6DF_EilrmQAKDhh")
                .containsEntry("planId", "xqQg5FS2LkCp935s-FIFm2QAFkHM")
                .containsEntry("title", "Update client list");
        assertThat((String) out.get("etag")).startsWith("W/");
        assertThatThrownBy(() ->
                        run(GraphAction.PLANNER_CREATE_TASK, "planId", "p", "title", "t", "dueDateTime", "tomorrow"))
                .hasMessageContaining("'dueDateTime' must be an ISO-8601 date-time with offset");
    }

    // --- to do ------------------------------------------------------------------------------------

    @Test
    void todoCreatesATaskInTheUsersListAsTheDelegatedAccount() {
        // https://learn.microsoft.com/en-us/graph/api/todotasklist-post-tasks?view=graph-rest-1.0
        GraphStub.SERVER.stubFor(
                post(urlEqualTo("/v1.0/users/robot@contoso.com/todo/lists/AQMkADAwATM0MDAAMS0yMDkyLWVjMzYtM/tasks"))
                        .willReturn(aResponse()
                                .withStatus(201)
                                .withBody("{\"importance\":\"low\",\"isReminderOn\":false,\"status\":\"notStarted\","
                                        + "\"title\":\"A new task\",\"id\":\"AlMKXwbQAAAJws6wcAAAA=\","
                                        + "\"body\":{\"content\":\"\",\"contentType\":\"text\"}}")));

        Map<String, Object> out = run(
                GraphAction.TODO_CREATE_TASK,
                "account",
                "user",
                "listId",
                "AQMkADAwATM0MDAAMS0yMDkyLWVjMzYtM",
                "title",
                "A new task",
                "body",
                "Review the draft",
                "importance",
                "high",
                "dueDateTime",
                "2026-12-31");

        GraphStub.SERVER.verify(postRequestedFor(
                        urlEqualTo("/v1.0/users/robot@contoso.com/todo/lists/AQMkADAwATM0MDAAMS0yMDkyLWVjMzYtM/tasks"))
                .withRequestBody(equalToJson("""
                        {
                          "title": "A new task",
                          "body": {"content": "Review the draft", "contentType": "text"},
                          "importance": "high",
                          "dueDateTime": {"dateTime": "2026-12-31T00:00:00", "timeZone": "UTC"}
                        }
                        """)));
        assertThat(out).containsEntry("taskId", "AlMKXwbQAAAJws6wcAAAA=").containsEntry("status", "notStarted");
        assertThatThrownBy(() -> run(
                        GraphAction.TODO_CREATE_TASK,
                        "listId",
                        "l",
                        "title",
                        "t",
                        "dueDateTime",
                        "2026-12-31T17:00:00Z"))
                .hasMessageContaining("without offset");
    }

    // --- error mapping and accounts ---------------------------------------------------------------

    @Test
    void aSelectedFailureBecomesABpmnErrorAndTheOthersStayExceptions() {
        GraphStub.SERVER.stubFor(
                get(urlPathEqualTo("/v1.0/drives/d1/items/missing"))
                        .willReturn(
                                aResponse()
                                        .withStatus(404)
                                        .withBody(
                                                "{\"error\":{\"code\":\"itemNotFound\",\"message\":\"The resource could not be found.\"}}")));
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/d1/items/denied"))
                .willReturn(aResponse()
                        .withStatus(403)
                        .withBody("{\"error\":{\"code\":\"accessDenied\",\"message\":\"Access denied\"}}")));

        assertThatThrownBy(() -> run(
                        GraphAction.DRIVE_DOWNLOAD,
                        "driveId",
                        "d1",
                        "itemId",
                        "missing",
                        "bpmnErrorOn",
                        "not_found,conflict"))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("MSGRAPH_NOT_FOUND");
                    assertThat(e.getMessage()).contains("itemNotFound", "HTTP 404");
                });
        // 403 is not in the list: stays a GraphApiException (incident)
        assertThatThrownBy(() -> run(
                        GraphAction.DRIVE_DOWNLOAD,
                        "driveId",
                        "d1",
                        "itemId",
                        "denied",
                        "bpmnErrorOn",
                        List.of("NOT_FOUND")))
                .isInstanceOf(GraphApiException.class);
        // without bpmnErrorOn nothing is mapped
        assertThatThrownBy(() -> run(GraphAction.DRIVE_DOWNLOAD, "driveId", "d1", "itemId", "missing"))
                .isInstanceOf(GraphApiException.class);
        assertThatThrownBy(
                        () -> run(GraphAction.DRIVE_DOWNLOAD, "driveId", "d1", "itemId", "x", "bpmnErrorOn", "TEAPOT"))
                .hasMessageContaining("parameter 'bpmnErrorOn' has an unknown value");
    }

    @Test
    void everyBpmnErrorKindIsMappedFromItsStatus() {
        for (Object[] row : new Object[][] {
            {400, "MSGRAPH_BAD_REQUEST", "BAD_REQUEST"},
            {403, "MSGRAPH_FORBIDDEN", "FORBIDDEN"},
            {404, "MSGRAPH_NOT_FOUND", "NOT_FOUND"},
            {409, "MSGRAPH_CONFLICT", "CONFLICT"}
        }) {
            GraphStub.SERVER.stubFor(post(urlEqualTo("/v1.0/planner/tasks"))
                    .willReturn(aResponse()
                            .withStatus((Integer) row[0])
                            .withBody("{\"error\":{\"code\":\"x\",\"message\":\"m\"}}")));
            assertThatThrownBy(() ->
                            run(GraphAction.PLANNER_CREATE_TASK, "planId", "p", "title", "t", "bpmnErrorOn", row[2]))
                    .isInstanceOfSatisfying(
                            BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo(row[1]));
        }
    }

    @Test
    void anUnknownAccountFailsAndTheConnectorIdsAreComplete() {
        assertThatThrownBy(() -> run(GraphAction.DRIVE_LIST, "account", "nope"))
                .hasMessageContaining("Unknown Microsoft Graph account in parameter 'account'");
        assertThat(GraphAction.values())
                .extracting(GraphAction::id)
                .containsExactly(
                        "msgraph-mail-send",
                        "msgraph-drive-upload",
                        "msgraph-drive-download",
                        "msgraph-drive-list",
                        "msgraph-teams-post-message",
                        "msgraph-planner-create-task",
                        "msgraph-todo-create-task");
    }
}
