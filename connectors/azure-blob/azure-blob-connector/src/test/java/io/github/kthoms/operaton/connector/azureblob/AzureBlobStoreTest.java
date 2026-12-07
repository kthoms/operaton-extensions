/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.CopyResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.DeleteResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.GetResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.ListResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.PutResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.SasResult;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The store operations against a real blob service implementation (Azurite). */
class AzureBlobStoreTest {

    private static String container;
    private static AzureBlobStoreRegistry registry;
    private static AzureBlobStore store;

    @BeforeAll
    static void setUp() {
        AzuriteSupport.ensureStarted();
        container = AzuriteSupport.newContainer();
        AzureBlobStoreConfig config = AzuriteSupport.storeConfig(container);
        config.setMaxDownloadBytes(1024);
        registry = new AzureBlobStoreRegistry(Map.of("main", config), "main");
        store = registry.store(null);
    }

    @AfterAll
    static void tearDown() {
        registry.close();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void putThenGetRoundTripsContentTypeAndMetadata() {
        PutResult put = store.put(null, "docs/a.txt", bytes("hello"), "text/plain", Map.of("owner", "alice"));

        assertThat(put.container()).isEqualTo(container);
        assertThat(put.key()).isEqualTo("docs/a.txt");
        assertThat(put.etag()).isNotBlank().doesNotContain("\"");
        assertThat(put.lastModified())
                .isBetween(Instant.now().minusSeconds(60), Instant.now().plusSeconds(60));

        GetResult get = store.get(null, "docs/a.txt", null, null);
        assertThat(get.content()).isEqualTo(bytes("hello"));
        assertThat(get.contentType()).isEqualTo("text/plain");
        assertThat(get.contentLength()).isEqualTo(5);
        assertThat(get.etag()).isEqualTo(put.etag());
        assertThat(get.metadata()).containsEntry("owner", "alice");
    }

    @Test
    void putReplacesAnExistingBlob() {
        store.put(null, "replace/a.txt", bytes("first"), "text/plain", null);
        store.put(null, "replace/a.txt", bytes("second"), "text/plain", null);

        assertThat(store.get(null, "replace/a.txt", null, null).content()).isEqualTo(bytes("second"));
    }

    @Test
    void blobNamesWithSpacesUnicodeAndSlashesRoundTrip() {
        String key = "dir with space/ü ber/日本語 #1?.txt";
        store.put(null, key, bytes("odd"), "text/plain", null);

        assertThat(store.get(null, key, null, null).content()).isEqualTo(bytes("odd"));
        assertThat(store.list(null, "dir with space/", null, null, null).blobs())
                .extracting(AzureBlobResults.BlobSummary::key)
                .containsExactly(key);
    }

    @Test
    void getFailsLoudlyAboveTheSizeLimit() {
        store.put(null, "big/object.bin", new byte[2048], "application/octet-stream", null);

        assertThatThrownBy(() -> store.get(null, "big/object.bin", null, null))
                .isInstanceOf(AzureBlobTooLargeException.class)
                .hasMessageContaining("azure-blob://" + container + "/big/object.bin")
                .hasMessageContaining("2048")
                .hasMessageContaining("1024");
        assertThat(store.get(null, "big/object.bin", null, 4096L).content()).hasSize(2048);
        assertThatThrownBy(() -> store.get(null, "big/object.bin", null, 100L))
                .isInstanceOf(AzureBlobTooLargeException.class);
    }

    @Test
    void aSizeLimitThatCannotBeHeldInMemoryIsRejectedNotWrappedAround() {
        store.put(null, "limit/object.bin", bytes("content"), "application/octet-stream", null);

        for (long limit : new long[] {
            Long.MAX_VALUE, Integer.MAX_VALUE, AzureBlobStoreConfig.MAX_DOWNLOAD_BYTES_CEILING + 1, 0, -1
        }) {
            assertThatThrownBy(() -> store.get(null, "limit/object.bin", null, limit))
                    .isInstanceOf(AzureBlobConnectorException.class)
                    .hasMessageContaining("size limit must be between 1 and");
        }
        assertThat(store.get(null, "limit/object.bin", null, AzureBlobStoreConfig.MAX_DOWNLOAD_BYTES_CEILING)
                        .content())
                .isEqualTo(bytes("content"));
        assertThat(store.get(null, "limit/object.bin", null, 7L).content()).isEqualTo(bytes("content"));
        assertThatThrownBy(() -> store.get(null, "limit/object.bin", null, 6L))
                .isInstanceOf(AzureBlobTooLargeException.class);
    }

    @Test
    void anEmptyBlobIsDownloadedAsEmpty() {
        store.put(null, "empty/blob", new byte[0], "application/octet-stream", null);

        GetResult get = store.get(null, "empty/blob", null, null);
        assertThat(get.content()).isEmpty();
        assertThat(get.contentLength()).isZero();
    }

    @Test
    void getOfAMissingBlobIsNotFound() {
        assertThatThrownBy(() -> store.get(null, "nothing/here", null, null))
                .isInstanceOf(AzureBlobNotFoundException.class)
                .hasMessageContaining("azure-blob://" + container + "/nothing/here");
    }

    @Test
    void operationsOnAMissingContainerFailWithContext() {
        assertThatThrownBy(() -> store.put("nosuchcontainer", "k", bytes("x"), null, null))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("azure-blob://nosuchcontainer/k")
                .hasMessageContaining("ContainerNotFound");
        assertThatThrownBy(() -> store.list("nosuchcontainer", null, null, null, null))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("ContainerNotFound");
    }

    @Test
    void listsByPrefixWithPagingAndDelimiter() {
        for (int i = 0; i < 5; i++) {
            store.put(null, "list/file-" + i + ".txt", bytes("x" + i), "text/plain", null);
        }
        store.put(null, "list/sub/inner.txt", bytes("inner"), "text/plain", null);
        store.put(null, "other/skipped.txt", bytes("no"), "text/plain", null);

        ListResult all = store.list(null, "list/", null, null, null);
        assertThat(all.blobs())
                .extracting(AzureBlobResults.BlobSummary::key)
                .hasSize(6)
                .allMatch(k -> k.startsWith("list/"));
        assertThat(all.truncated()).isFalse();
        assertThat(all.blobs().get(0).size()).isPositive();
        assertThat(all.blobs().get(0).contentType()).isEqualTo("text/plain");

        ListResult first = store.list(null, "list/", 4, null, null);
        assertThat(first.blobs()).hasSize(4);
        assertThat(first.truncated()).isTrue();
        assertThat(first.nextContinuationToken()).isNotBlank();
        ListResult second = store.list(null, "list/", 4, null, first.nextContinuationToken());
        assertThat(second.blobs()).hasSize(2);
        assertThat(second.truncated()).isFalse();
        assertThat(second.nextContinuationToken()).isNull();

        ListResult folders = store.list(null, "list/", null, "/", null);
        assertThat(folders.commonPrefixes()).containsExactly("list/sub/");
        assertThat(folders.blobs()).hasSize(5);
    }

    @Test
    void listRejectsAnOutOfRangeMaxKeys() {
        assertThatThrownBy(() -> store.list(null, "x", 0, null, null)).hasMessageContaining("max-keys");
        assertThatThrownBy(() -> store.list(null, "x", 5001, null, null)).hasMessageContaining("max-keys");
    }

    @Test
    void copyKeepsTheSourceAndMoveRemovesIt() {
        store.put(null, "in/a.txt", bytes("payload"), "text/plain", Map.of("k", "v"));

        CopyResult copy = store.copy(null, "in/a.txt", null, "copy/a.txt", null, false, null, null);
        assertThat(copy.moved()).isFalse();
        assertThat(copy.container()).isEqualTo(container);
        assertThat(store.get(null, "in/a.txt", null, null).content()).isEqualTo(bytes("payload"));
        GetResult copied = store.get(null, "copy/a.txt", null, null);
        assertThat(copied.content()).isEqualTo(bytes("payload"));
        assertThat(copied.contentType()).isEqualTo("text/plain");
        assertThat(copied.metadata()).containsEntry("k", "v");

        CopyResult move = store.copy(
                null, "in/a.txt", null, "archive/a.txt", null, true, "text/markdown", Map.of("state", "archived"));
        assertThat(move.moved()).isTrue();
        assertThatThrownBy(() -> store.get(null, "in/a.txt", null, null))
                .isInstanceOf(AzureBlobNotFoundException.class);
        GetResult archived = store.get(null, "archive/a.txt", null, null);
        assertThat(archived.content()).isEqualTo(bytes("payload"));
        assertThat(archived.contentType()).isEqualTo("text/markdown");
        assertThat(archived.metadata()).containsEntry("state", "archived").doesNotContainKey("k");
    }

    @Test
    void copyToAnotherContainerOfTheAccount() {
        String target = AzuriteSupport.newContainer();
        store.put(null, "across/a.txt", bytes("far"), "text/plain", null);

        CopyResult copy = store.copy(null, "across/a.txt", target, "moved/a.txt", null, false, null, null);

        assertThat(copy.container()).isEqualTo(target);
        assertThat(store.get(target, "moved/a.txt", null, null).content()).isEqualTo(bytes("far"));
    }

    @Test
    void copyOfAMissingSourceIsNotFoundAndOntoItselfIsRefused() {
        assertThatThrownBy(() -> store.copy(null, "missing/src", null, "dst", null, true, null, null))
                .isInstanceOf(AzureBlobNotFoundException.class);
        store.put(null, "same.txt", bytes("x"), null, null);
        assertThatThrownBy(() -> store.copy(null, "same.txt", null, "same.txt", null, true, null, null))
                .hasMessageContaining("onto itself");
        assertThat(store.get(null, "same.txt", null, null).content()).isEqualTo(bytes("x"));
    }

    @Test
    void deleteIsIdempotentAndReportsWhetherABlobWasDeleted() {
        store.put(null, "gone.txt", bytes("x"), null, null);

        DeleteResult first = store.delete(null, "gone.txt", null);
        assertThat(first.deleted()).isTrue();
        assertThat(first.key()).isEqualTo("gone.txt");
        assertThatThrownBy(() -> store.get(null, "gone.txt", null, null))
                .isInstanceOf(AzureBlobNotFoundException.class);
        DeleteResult second = store.delete(null, "gone.txt", null);
        assertThat(second.deleted()).isFalse();
        assertThat(second.container()).isEqualTo(container);
    }

    @Test
    void invalidMetadataNamesAreRefusedBeforeTheCall() {
        assertThatThrownBy(() -> store.put(null, "m.txt", bytes("x"), null, Map.of("submitted-by", "alice")))
                .hasMessageContaining("metadata name 'submitted-by' is invalid");
        assertThatThrownBy(() -> store.copy(null, "a", null, "b", null, false, null, Map.of("1st", "x")))
                .hasMessageContaining("metadata name '1st' is invalid");
    }

    @Test
    void sasGetUrlDownloadsAndExpiryIsReported() throws Exception {
        store.put(null, "share/report.pdf", bytes("pdf-bytes"), "application/pdf", null);

        SasResult sas = store.sas(null, "share/report.pdf", "GET", Duration.ofMinutes(5), null, "report.pdf");

        assertThat(sas.method()).isEqualTo("GET");
        assertThat(sas.userDelegation()).isFalse();
        assertThat(sas.requiredHeaders()).isEmpty();
        assertThat(sas.url()).startsWith(AzuriteSupport.endpoint() + "/" + container + "/share/report.pdf?");
        assertThat(sas.expiresAt())
                .isBetween(Instant.now().plusSeconds(240), Instant.now().plusSeconds(360));
        HttpResponse<byte[]> response =
                send(HttpRequest.newBuilder(URI.create(sas.url())).GET().build());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(bytes("pdf-bytes"));
        assertThat(response.headers().firstValue("Content-Disposition"))
                .hasValueSatisfying(v -> assertThat(v).contains("report.pdf"));
    }

    @Test
    void sasGetUrlOverridesTheResponseContentType() throws Exception {
        store.put(null, "share/data.bin", bytes("1,2,3"), "application/octet-stream", null);

        SasResult sas = store.sas(null, "share/data.bin", null, null, "text/csv", null);

        HttpResponse<byte[]> response =
                send(HttpRequest.newBuilder(URI.create(sas.url())).GET().build());
        assertThat(response.headers().firstValue("Content-Type")).hasValue("text/csv");
    }

    @Test
    void sasIsRefusedByTheServiceAfterItExpiredOrWhenTampered() throws Exception {
        store.put(null, "share/tamper.txt", bytes("secret"), "text/plain", null);
        SasResult sas = store.sas(null, "share/tamper.txt", "GET", null, null, null);
        String other = sas.url().replace("share/tamper.txt", "share/other.txt");

        assertThat(send(HttpRequest.newBuilder(URI.create(other)).GET().build()).statusCode())
                .isEqualTo(403);
        assertThat(send(HttpRequest.newBuilder(URI.create(sas.url().replace("sig=", "sig=x")))
                                .GET()
                                .build())
                        .statusCode())
                .isEqualTo(403);
    }

    @Test
    void sasPutUrlUploadsWithTheRequiredHeader() throws Exception {
        SasResult sas = store.sas(null, "upload/new.txt", "PUT", null, null, null);

        assertThat(sas.requiredHeaders()).containsEntry("x-ms-blob-type", "BlockBlob");
        HttpRequest.Builder request =
                HttpRequest.newBuilder(URI.create(sas.url())).PUT(HttpRequest.BodyPublishers.ofString("uploaded"));
        sas.requiredHeaders().forEach(request::header);
        HttpResponse<byte[]> response = send(request.build());
        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(store.get(null, "upload/new.txt", null, null).content()).isEqualTo(bytes("uploaded"));
        // the PUT SAS grants no read access
        HttpResponse<byte[]> read =
                send(HttpRequest.newBuilder(URI.create(sas.url())).GET().build());
        assertThat(read.statusCode()).isEqualTo(403);
    }

    @Test
    void sasValidatesMethodExpiryAndContentType() {
        assertThatThrownBy(() -> store.sas(null, "k", "POST", null, null, null)).hasMessageContaining("GET or PUT");
        assertThatThrownBy(() -> store.sas(null, "k", "GET", Duration.ZERO, null, null))
                .hasMessageContaining("expiry must be positive");
        assertThatThrownBy(() -> store.sas(null, "k", "PUT", null, "text/plain", null))
                .hasMessageContaining("cannot constrain the Content-Type");
        assertThatThrownBy(() -> store.sas(null, "", "GET", null, null, null))
                .hasMessageContaining("'key' is required");
    }

    @Test
    void publicEndpointIsUsedForSasUrlsOnly() {
        AzureBlobStoreConfig config = AzuriteSupport.storeConfig(container);
        config.setPublicEndpoint("https://files.example.org/" + AzuriteSupport.ACCOUNT + "/");
        AzureBlobStoreRegistry other = new AzureBlobStoreRegistry(Map.of("pub", config), null);
        try {
            SasResult sas = other.store("pub").sas(null, "k.txt", "GET", null, null, null);
            assertThat(sas.url())
                    .startsWith("https://files.example.org/" + AzuriteSupport.ACCOUNT + "/" + container + "/k.txt?");
            other.store("pub").put(null, "pub.txt", bytes("ok"), null, null);
        } finally {
            other.close();
        }
    }

    @Test
    void missingContainerOrKeyIsRefusedWithoutCallingTheService() {
        AzureBlobStoreConfig config = AzuriteSupport.storeConfig(null);
        AzureBlobStoreRegistry other = new AzureBlobStoreRegistry(Map.of("nocontainer", config), null);
        try {
            assertThatThrownBy(() -> other.store(null).put(null, "k", bytes("x"), null, null))
                    .hasMessageContaining("No container");
        } finally {
            other.close();
        }
        assertThatThrownBy(() -> store.put(null, "", bytes("x"), null, null)).hasMessageContaining("'key' is required");
    }

    @Test
    void unreachableEndpointFailsLoudly() {
        AzureBlobStoreConfig config = AzuriteSupport.storeConfig(container);
        config.setEndpoint("http://127.0.0.1:1/devstoreaccount1");
        config.setConnectTimeout(Duration.ofSeconds(2));
        AzureBlobStoreRegistry other = new AzureBlobStoreRegistry(Map.of("dead", config), null);
        try {
            assertThatThrownBy(() -> other.store(null).get(null, "k", null, null))
                    .isInstanceOf(AzureBlobConnectorException.class)
                    .hasMessageContaining("azure-blob://" + container + "/k");
        } finally {
            other.close();
        }
    }

    @Test
    void wrongAccountKeyIsAnAuthenticationFailureThatDoesNotLeakTheKey() {
        AzureBlobStoreConfig config = AzuriteSupport.storeConfig(container);
        String wrongKey = java.util.Base64.getEncoder().encodeToString(new byte[64]);
        config.setAccountKey(wrongKey);
        AzureBlobStoreRegistry other = new AzureBlobStoreRegistry(Map.of("wrong", config), null);
        try {
            assertThatThrownBy(() -> other.store(null).put(null, "k", bytes("x"), null, null))
                    .isInstanceOf(AzureBlobConnectorException.class)
                    .hasMessageMatching("(?s).*Authentication.*|.*Authorization.*")
                    .hasMessageContaining("403")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain(wrongKey));
        } finally {
            other.close();
        }
    }

    @Test
    void putActionRefusesFilesOfTheEngineHostAndStoresNothing() throws IOException {
        java.nio.file.Path hostFile = java.nio.file.Files.createTempFile("host-secret", ".txt");
        try {
            java.nio.file.Files.writeString(hostFile, "secret");
            for (Object content : new Object[] {hostFile, hostFile.toFile()}) {
                assertThatThrownBy(() ->
                                io.github.kthoms.operaton.connector.azureblob.internal.AzureBlobAction.PUT.execute(
                                        registry, Map.of("key", "host/file.txt", "content", content)))
                        .isInstanceOf(AzureBlobConnectorException.class)
                        .hasMessageContaining("must not be a File or Path");
            }
            assertThat(store.list(null, "host/", null, null, null).blobs()).isEmpty();
        } finally {
            java.nio.file.Files.delete(hostFile);
        }
    }

    @Test
    void aMoveWhoseSourceCannotBeDeletedSaysSoAndKeepsBothBlobs() {
        com.azure.storage.blob.sas.BlobContainerSasPermission noDelete =
                new com.azure.storage.blob.sas.BlobContainerSasPermission()
                        .setReadPermission(true)
                        .setCreatePermission(true)
                        .setWritePermission(true)
                        .setListPermission(true);
        String token = AzuriteSupport.adminContainer(container)
                .generateSas(new com.azure.storage.blob.sas.BlobServiceSasSignatureValues(
                        java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC).plusHours(1), noDelete));
        AzureBlobStoreConfig config = AzuriteSupport.storeConfig(container);
        config.setAccountName(null);
        config.setAccountKey(null);
        config.setSasToken(token);
        store.put(null, "halfmove/src.txt", bytes("data"), "text/plain", null);
        AzureBlobStoreRegistry limited = new AzureBlobStoreRegistry(Map.of("limited", config), null);
        try {
            assertThatThrownBy(() -> limited.store(null)
                            .copy(null, "halfmove/src.txt", null, "halfmove/dst.txt", null, true, null, null))
                    .isInstanceOf(AzureBlobConnectorException.class)
                    .hasMessageContaining("the copy succeeded")
                    .hasMessageContaining("source could not be deleted")
                    .hasMessageContaining("403");
            assertThat(store.get(null, "halfmove/src.txt", null, null).content())
                    .isEqualTo(bytes("data"));
            assertThat(store.get(null, "halfmove/dst.txt", null, null).content())
                    .isEqualTo(bytes("data"));
        } finally {
            limited.close();
        }
    }

    @Test
    void sasFileNameWithControlCharactersIsRefused() {
        assertThatThrownBy(() -> store.sas(null, "k", "GET", null, null, "a\r\nX: y"))
                .hasMessageContaining("control characters");
    }

    private static HttpResponse<byte[]> send(HttpRequest request) throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofByteArray());
    }
}
