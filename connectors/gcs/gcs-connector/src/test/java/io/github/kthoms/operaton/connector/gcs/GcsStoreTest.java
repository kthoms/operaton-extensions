/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.gcs.GcsResults.CopyResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.DeleteResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.GetResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.ListResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.PutResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.SignedUrlResult;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The store operations against a real object service implementation (fake-gcs-server). */
class GcsStoreTest {

    private static String bucket;
    private static GcsStoreRegistry registry;
    private static GcsStore store;

    @BeforeAll
    static void setUp() {
        FakeGcsSupport.ensureStarted();
        bucket = FakeGcsSupport.newBucket();
        GcsStoreConfig config = FakeGcsSupport.storeConfig(bucket);
        config.setMaxDownloadBytes(1024);
        registry = new GcsStoreRegistry(Map.of("main", config), "main");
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

        assertThat(put.bucket()).isEqualTo(bucket);
        assertThat(put.key()).isEqualTo("docs/a.txt");
        assertThat(put.etag()).isNotBlank();
        assertThat(put.generation()).isNotBlank().containsOnlyDigits();
        assertThat(put.lastModified())
                .isBetween(Instant.now().minusSeconds(60), Instant.now().plusSeconds(60));

        GetResult get = store.get(null, "docs/a.txt", null, null);
        assertThat(get.content()).isEqualTo(bytes("hello"));
        assertThat(get.contentType()).isEqualTo("text/plain");
        assertThat(get.contentLength()).isEqualTo(5);
        assertThat(get.etag()).isEqualTo(put.etag());
        assertThat(get.generation()).isEqualTo(put.generation());
        assertThat(get.metadata()).containsEntry("owner", "alice");
    }

    @Test
    void putReplacesAnExistingObjectAndAnOldGenerationCanStillBeReadInAVersionedBucket() {
        String versioned = FakeGcsSupport.newVersionedBucket();
        PutResult first = store.put(versioned, "replace/a.txt", bytes("first"), "text/plain", null);
        PutResult second = store.put(versioned, "replace/a.txt", bytes("second"), "text/plain", null);

        assertThat(second.generation()).isNotEqualTo(first.generation());
        assertThat(store.get(versioned, "replace/a.txt", null, null).content()).isEqualTo(bytes("second"));
        assertThat(store.get(versioned, "replace/a.txt", first.generation(), null)
                        .content())
                .isEqualTo(bytes("first"));
        assertThat(store.get(versioned, "replace/a.txt", second.generation(), null)
                        .content())
                .isEqualTo(bytes("second"));
    }

    @Test
    void putReplacesAnExistingObject() {
        store.put(null, "replace/b.txt", bytes("first"), "text/plain", null);
        PutResult second = store.put(null, "replace/b.txt", bytes("second"), "text/plain", null);

        assertThat(store.get(null, "replace/b.txt", null, null).content()).isEqualTo(bytes("second"));
        assertThat(store.get(null, "replace/b.txt", null, null).generation()).isEqualTo(second.generation());
    }

    @Test
    void aGenerationThatIsNotANumberIsRefused() {
        assertThatThrownBy(() -> store.get(null, "docs/a.txt", "abc", null))
                .isInstanceOf(GcsConnectorException.class)
                .hasMessageContaining("'generation' must be the number the service reported, was 'abc'");
    }

    @Test
    void aGenerationThatDoesNotExistIsNotFound() {
        store.put(null, "gen/a.txt", bytes("x"), null, null);

        assertThatThrownBy(() -> store.get(null, "gen/a.txt", "1", null))
                .isInstanceOf(GcsNotFoundException.class)
                .hasMessageContaining("gs://" + bucket + "/gen/a.txt (generation 1)");
    }

    @Test
    void objectNamesWithSpacesUnicodeAndSlashesRoundTrip() {
        String key = "dir with space/ü ber/日本語 #1?.txt";
        store.put(null, key, bytes("odd"), "text/plain", null);

        assertThat(store.get(null, key, null, null).content()).isEqualTo(bytes("odd"));
        assertThat(store.list(null, "dir with space/", null, null, null).objects())
                .extracting(GcsResults.ObjectSummary::key)
                .containsExactly(key);
    }

    @Test
    void getFailsLoudlyAboveTheSizeLimit() {
        store.put(null, "big/object.bin", new byte[2048], "application/octet-stream", null);

        assertThatThrownBy(() -> store.get(null, "big/object.bin", null, null))
                .isInstanceOf(GcsTooLargeException.class)
                .hasMessageContaining("gs://" + bucket + "/big/object.bin")
                .hasMessageContaining("2048")
                .hasMessageContaining("1024");
        assertThat(store.get(null, "big/object.bin", null, 4096L).content()).hasSize(2048);
        assertThatThrownBy(() -> store.get(null, "big/object.bin", null, 100L))
                .isInstanceOf(GcsTooLargeException.class);
    }

    @Test
    void aSizeLimitThatCannotBeHeldInMemoryIsRejectedNotWrappedAround() {
        store.put(null, "limit/object.bin", bytes("content"), "application/octet-stream", null);

        for (long limit :
                new long[] {Long.MAX_VALUE, Integer.MAX_VALUE, GcsStoreConfig.MAX_DOWNLOAD_BYTES_CEILING + 1, 0, -1}) {
            assertThatThrownBy(() -> store.get(null, "limit/object.bin", null, limit))
                    .isInstanceOf(GcsConnectorException.class)
                    .hasMessageContaining("size limit must be between 1 and");
        }
        assertThat(store.get(null, "limit/object.bin", null, GcsStoreConfig.MAX_DOWNLOAD_BYTES_CEILING)
                        .content())
                .isEqualTo(bytes("content"));
        assertThat(store.get(null, "limit/object.bin", null, 7L).content()).isEqualTo(bytes("content"));
        assertThatThrownBy(() -> store.get(null, "limit/object.bin", null, 6L))
                .isInstanceOf(GcsTooLargeException.class);
    }

    @Test
    void anObjectLargerThanOneReadChunkIsDownloadedCompletely() {
        byte[] content = new byte[300_000];
        for (int i = 0; i < content.length; i++) {
            content[i] = (byte) (i % 251);
        }
        store.put(null, "chunks/big.bin", content, "application/octet-stream", null);

        assertThat(store.get(null, "chunks/big.bin", null, 1_000_000L).content())
                .isEqualTo(content);
    }

    @Test
    void anEmptyObjectIsDownloadedAsEmpty() {
        store.put(null, "empty/object", new byte[0], "application/octet-stream", null);

        GetResult get = store.get(null, "empty/object", null, null);
        assertThat(get.content()).isEmpty();
        assertThat(get.contentLength()).isZero();
    }

    @Test
    void getOfAMissingObjectIsNotFound() {
        assertThatThrownBy(() -> store.get(null, "nothing/here", null, null))
                .isInstanceOf(GcsNotFoundException.class)
                .hasMessageContaining("gs://" + bucket + "/nothing/here");
    }

    @Test
    void operationsOnAMissingBucketFailWithContext() {
        assertThatThrownBy(() -> store.put("nosuchbucket", "k", bytes("x"), null, null))
                .isInstanceOf(GcsConnectorException.class)
                .hasMessageContaining("gs://nosuchbucket/k")
                .hasMessageContaining("404");
        assertThatThrownBy(() -> store.list("nosuchbucket", null, null, null, null))
                .isInstanceOf(GcsNotFoundException.class)
                .hasMessageContaining("bucket nosuchbucket does not exist");
        assertThatThrownBy(() -> store.delete("nosuchbucket", "k", null))
                .isInstanceOf(GcsNotFoundException.class)
                .hasMessageContaining("bucket nosuchbucket does not exist");
    }

    @Test
    void listsByPrefixAndGroupsByDelimiter() {
        for (int i = 0; i < 5; i++) {
            store.put(null, "list/file-" + i + ".txt", bytes("x" + i), "text/plain", null);
        }
        store.put(null, "list/sub/inner.txt", bytes("inner"), "text/plain", null);
        store.put(null, "other/skipped.txt", bytes("no"), "text/plain", null);

        ListResult all = store.list(null, "list/", null, null, null);
        assertThat(all.objects())
                .extracting(GcsResults.ObjectSummary::key)
                .hasSize(6)
                .allMatch(k -> k.startsWith("list/"));
        assertThat(all.truncated()).isFalse();
        assertThat(all.nextContinuationToken()).isNull();
        GcsResults.ObjectSummary first = all.objects().get(0);
        assertThat(first.size()).isPositive();
        assertThat(first.contentType()).isEqualTo("text/plain");
        assertThat(first.etag()).isNotBlank();
        assertThat(first.storageClass()).isEqualTo("STANDARD");
        assertThat(first.lastModified()).isNotNull();

        ListResult folders = store.list(null, "list/", null, "/", null);
        assertThat(folders.commonPrefixes()).containsExactly("list/sub/");
        assertThat(folders.objects()).hasSize(5);
    }

    @Test
    void aListingNeverHoldsMoreThanMaxKeys() {
        for (int i = 0; i < 6; i++) {
            store.put(null, "many/o" + i, bytes("x"), null, null);
        }

        assertThat(store.list(null, "many/", 4, null, null).objects()).hasSize(4);
    }

    /**
     * fake-gcs-server has no paging (it caps the page and sends no {@code nextPageToken}); the paging contract is
     * tested against a stub that behaves like the JSON API: the call passes {@code maxResults}, {@code prefix},
     * {@code delimiter} and {@code pageToken}, and the token of the answer is returned.
     */
    @Test
    void pagingPassesTheTokenAndReturnsTheNextOne() throws Exception {
        try (JsonApiStub stub = new JsonApiStub(request -> new JsonApiStub.Answer(
                200,
                request.contains("pageToken=token-2")
                        ? "{\"kind\":\"storage#objects\",\"items\":[{\"name\":\"logs/c\",\"bucket\":\"paged\","
                                + "\"size\":\"3\",\"generation\":\"3\"}]}"
                        : "{\"kind\":\"storage#objects\",\"nextPageToken\":\"token-2\","
                                + "\"prefixes\":[\"logs/sub/\"],\"items\":[{\"name\":\"logs/a\","
                                + "\"bucket\":\"paged\",\"size\":\"1\",\"generation\":\"1\"},{\"name\":\"logs/b\","
                                + "\"bucket\":\"paged\",\"size\":\"2\",\"generation\":\"2\"}]}"))) {
            GcsStoreConfig config = FakeGcsSupport.storeConfig("paged");
            config.setEndpoint(stub.endpoint());
            try (GcsStoreRegistry paged = new GcsStoreRegistry(Map.of("paged", config), null)) {
                ListResult first = paged.store(null).list(null, "logs/", 2, "/", null);

                assertThat(first.objects())
                        .extracting(GcsResults.ObjectSummary::key)
                        .containsExactly("logs/a", "logs/b");
                assertThat(first.commonPrefixes()).containsExactly("logs/sub/");
                assertThat(first.truncated()).isTrue();
                assertThat(first.nextContinuationToken()).isEqualTo("token-2");
                assertThat(stub.requests().get(0))
                        .contains("prefix=logs/", "maxResults=2", "delimiter=/")
                        .doesNotContain("pageToken");

                ListResult second = paged.store(null).list(null, "logs/", 2, "/", first.nextContinuationToken());

                assertThat(second.objects())
                        .extracting(GcsResults.ObjectSummary::key)
                        .containsExactly("logs/c");
                assertThat(second.truncated()).isFalse();
                assertThat(second.nextContinuationToken()).isNull();
                assertThat(stub.requests().get(1)).contains("pageToken=token-2");
            }
        }
    }

    @Test
    void listRejectsAnOutOfRangeMaxKeys() {
        assertThatThrownBy(() -> store.list(null, "x", 0, null, null)).hasMessageContaining("max-keys");
        assertThatThrownBy(() -> store.list(null, "x", 1001, null, null)).hasMessageContaining("max-keys");
    }

    @Test
    void copyKeepsTheSourceAndMoveRemovesIt() {
        store.put(null, "in/a.txt", bytes("payload"), "text/plain", Map.of("k", "v"));

        CopyResult copy = store.copy(null, "in/a.txt", null, "copy/a.txt", null, false, null, null);
        assertThat(copy.moved()).isFalse();
        assertThat(copy.bucket()).isEqualTo(bucket);
        assertThat(copy.generation()).isNotBlank();
        assertThat(store.get(null, "in/a.txt", null, null).content()).isEqualTo(bytes("payload"));
        GetResult copied = store.get(null, "copy/a.txt", null, null);
        assertThat(copied.content()).isEqualTo(bytes("payload"));
        assertThat(copied.contentType()).isEqualTo("text/plain");
        assertThat(copied.metadata()).containsEntry("k", "v");

        CopyResult move = store.copy(
                null, "in/a.txt", null, "archive/a.txt", null, true, "text/markdown", Map.of("state", "archived"));
        assertThat(move.moved()).isTrue();
        assertThatThrownBy(() -> store.get(null, "in/a.txt", null, null)).isInstanceOf(GcsNotFoundException.class);
        GetResult archived = store.get(null, "archive/a.txt", null, null);
        assertThat(archived.content()).isEqualTo(bytes("payload"));
        assertThat(archived.contentType()).isEqualTo("text/markdown");
        assertThat(archived.metadata()).containsEntry("state", "archived").doesNotContainKey("k");
    }

    @Test
    void copyKeepsWhatIsNotOverriddenOfTheSource() {
        store.put(null, "keep/a.txt", bytes("payload"), "text/plain", Map.of("k", "v"));

        store.copy(null, "keep/a.txt", null, "keep/type.txt", null, false, "text/markdown", null);
        GetResult onlyType = store.get(null, "keep/type.txt", null, null);
        assertThat(onlyType.contentType()).isEqualTo("text/markdown");
        assertThat(onlyType.metadata()).containsEntry("k", "v");

        store.copy(null, "keep/a.txt", null, "keep/meta.txt", null, false, null, Map.of("n", "m"));
        GetResult onlyMetadata = store.get(null, "keep/meta.txt", null, null);
        assertThat(onlyMetadata.contentType()).isEqualTo("text/plain");
        assertThat(onlyMetadata.metadata()).containsEntry("n", "m").doesNotContainKey("k");
    }

    private static final String SOURCE_OBJECT = "{\"name\":\"k.txt\",\"bucket\":\"src\",\"generation\":\"5\","
            + "\"contentType\":\"text/plain\",\"size\":\"1\",\"metadata\":{\"a\":\"b\"}}";
    private static final String REWRITE_DONE = "{\"kind\":\"storage#rewriteResponse\",\"totalBytesRewritten\":\"1\","
            + "\"objectSize\":\"1\",\"done\":true,\"resource\":{\"name\":\"k2.txt\",\"bucket\":\"dst\","
            + "\"generation\":\"7\",\"etag\":\"e\"}}";

    private static JsonApiStub.Answer moveAnswer(String request, int deleteStatus) {
        if (request.startsWith("GET /storage/v1/b/src/o/k.txt")) {
            return new JsonApiStub.Answer(200, SOURCE_OBJECT);
        }
        if (request.startsWith("POST /storage/v1/b/src/o/k.txt/rewriteTo/b/dst/o/k2.txt")) {
            return new JsonApiStub.Answer(200, REWRITE_DONE);
        }
        if (request.startsWith("DELETE ")) {
            return new JsonApiStub.Answer(
                    deleteStatus, "{\"error\":{\"code\":" + deleteStatus + ",\"message\":\"stub says no\"}}");
        }
        return new JsonApiStub.Answer(500, "{}");
    }

    private static GcsStoreRegistry stubbed(JsonApiStub stub) {
        GcsStoreConfig config = FakeGcsSupport.storeConfig("src");
        config.setEndpoint(stub.endpoint());
        return new GcsStoreRegistry(Map.of("stub", config), null);
    }

    /** The emulator cannot be made to refuse a delete, so a stub answers the delete of the move with 403. */
    @Test
    void aMoveWhoseSourceCannotBeDeletedFailsLoudlyAndSaysTheTargetExists() throws Exception {
        try (JsonApiStub stub = new JsonApiStub(request -> moveAnswer(request, 403));
                GcsStoreRegistry other = stubbed(stub)) {
            assertThatThrownBy(() -> other.store(null).copy(null, "k.txt", "dst", "k2.txt", null, true, null, null))
                    .isInstanceOf(GcsConnectorException.class)
                    .hasMessageContaining("Cannot move gs://src/k.txt to gs://dst/k2.txt")
                    .hasMessageContaining("the copy succeeded")
                    .hasMessageContaining("the source could not be deleted")
                    .hasMessageContaining("HTTP 403");
            assertThat(stub.requests()).anyMatch(r -> r.startsWith("POST ") && r.contains("/rewriteTo/b/dst/o/k2.txt"));
        }
    }

    @Test
    void aMoveDeletesOnlyTheGenerationThatWasCopied() throws Exception {
        try (JsonApiStub stub = new JsonApiStub(request -> moveAnswer(request, 204));
                GcsStoreRegistry other = stubbed(stub)) {
            CopyResult result = other.store(null).copy(null, "k.txt", "dst", "k2.txt", null, true, null, null);

            assertThat(result.moved()).isTrue();
            assertThat(stub.requests())
                    .filteredOn(r -> r.startsWith("POST "))
                    .allMatch(r -> r.contains("sourceGeneration=5"));
            assertThat(stub.requests())
                    .filteredOn(r -> r.startsWith("DELETE "))
                    .singleElement()
                    .satisfies(
                            r -> assertThat(r).contains("ifGenerationMatch=5").doesNotContain("?generation"));
        }
    }

    @Test
    void aMoveWhoseSourceIsGoneOrReplacedAfterTheCopyFailsInsteadOfReportingMoved() throws Exception {
        try (JsonApiStub stub = new JsonApiStub(request -> moveAnswer(request, 404));
                GcsStoreRegistry other = stubbed(stub)) {
            assertThatThrownBy(() -> other.store(null).copy(null, "k.txt", "dst", "k2.txt", null, true, null, null))
                    .isInstanceOf(GcsNotFoundException.class)
                    .hasMessageContaining("the copy succeeded")
                    .hasMessageContaining("generation 5 of the source no longer exists");
        }
        try (JsonApiStub stub = new JsonApiStub(request -> moveAnswer(request, 412));
                GcsStoreRegistry other = stubbed(stub)) {
            assertThatThrownBy(() -> other.store(null).copy(null, "k.txt", "dst", "k2.txt", null, true, null, null))
                    .hasMessageContaining("the copy succeeded")
                    .hasMessageContaining("HTTP 412");
        }
    }

    @Test
    void aDeleteInABucketThatCannotBeCheckedReportsItAndWarns() throws Exception {
        try (JsonApiStub stub = new JsonApiStub(request -> request.startsWith("DELETE ")
                        ? new JsonApiStub.Answer(404, "{\"error\":{\"code\":404,\"message\":\"No such object\"}}")
                        : new JsonApiStub.Answer(403, "{\"error\":{\"code\":403,\"message\":\"no buckets.get\"}}"));
                GcsStoreRegistry other = stubbed(stub)) {
            ch.qos.logback.classic.Logger logger =
                    (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(GcsStore.class);
            ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                    new ch.qos.logback.core.read.ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            try {
                DeleteResult result = other.store(null).delete(null, "k.txt", null);

                assertThat(result.deleted()).isFalse();
                assertThat(result.bucketVerified()).isFalse();
                assertThat(appender.list)
                        .anyMatch(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN
                                && e.getFormattedMessage().contains("not known whether bucket src exists"));
            } finally {
                logger.detachAppender(appender);
            }
        }
    }

    @Test
    void deleteReportsABucketThatWasVerified() {
        assertThat(store.delete(null, "never-existed.txt", null).bucketVerified())
                .isTrue();
        store.put(null, "verified.txt", bytes("x"), null, null);
        assertThat(store.delete(null, "verified.txt", null).bucketVerified()).isTrue();
    }

    @Test
    void closingTheRegistryClosesTheClientsAndRefusesFurtherUse() {
        GcsStoreRegistry other = new GcsStoreRegistry(Map.of("c", FakeGcsSupport.storeConfig(bucket)), null);
        other.store(null).put(null, "close.txt", bytes("x"), null, null);
        other.close();
        assertThatThrownBy(() -> other.store(null)).hasMessageContaining("closed");
    }

    @Test
    void copyToAnotherBucketOfTheProject() {
        String target = FakeGcsSupport.newBucket();
        store.put(null, "across/a.txt", bytes("far"), "text/plain", null);

        CopyResult copy = store.copy(null, "across/a.txt", target, "moved/a.txt", null, false, null, null);

        assertThat(copy.bucket()).isEqualTo(target);
        assertThat(store.get(target, "moved/a.txt", null, null).content()).isEqualTo(bytes("far"));
    }

    @Test
    void copyOfAGenerationCopiesThatVersion() {
        String versioned = FakeGcsSupport.newVersionedBucket();
        PutResult first = store.put(versioned, "versions/a.txt", bytes("v1"), "text/plain", null);
        store.put(versioned, "versions/a.txt", bytes("v2"), "text/plain", null);

        store.copy(versioned, "versions/a.txt", null, "versions/copy.txt", first.generation(), false, null, null);

        assertThat(store.get(versioned, "versions/copy.txt", null, null).content())
                .isEqualTo(bytes("v1"));
    }

    @Test
    void copyOfAMissingSourceIsNotFoundAndOntoItselfIsRefused() {
        assertThatThrownBy(() -> store.copy(null, "missing/src", null, "dst", null, true, null, null))
                .isInstanceOf(GcsNotFoundException.class);
        store.put(null, "same.txt", bytes("x"), null, null);
        assertThatThrownBy(() -> store.copy(null, "same.txt", null, "same.txt", null, true, null, null))
                .hasMessageContaining("onto itself");
        assertThat(store.get(null, "same.txt", null, null).content()).isEqualTo(bytes("x"));
    }

    @Test
    void deleteIsIdempotentAndReportsWhetherAnObjectWasDeleted() {
        store.put(null, "gone.txt", bytes("x"), null, null);

        DeleteResult first = store.delete(null, "gone.txt", null);
        assertThat(first.deleted()).isTrue();
        assertThat(first.key()).isEqualTo("gone.txt");
        assertThatThrownBy(() -> store.get(null, "gone.txt", null, null)).isInstanceOf(GcsNotFoundException.class);
        DeleteResult second = store.delete(null, "gone.txt", null);
        assertThat(second.deleted()).isFalse();
        assertThat(second.bucket()).isEqualTo(bucket);
    }

    /** fake-gcs-server drops the live version when it is asked to delete an older generation, so a stub shows the request. */
    @Test
    void deleteOfOneGenerationSendsThatGeneration() throws Exception {
        try (JsonApiStub stub = new JsonApiStub(request -> new JsonApiStub.Answer(204, ""))) {
            GcsStoreConfig config = FakeGcsSupport.storeConfig("gens");
            config.setEndpoint(stub.endpoint());
            try (GcsStoreRegistry other = new GcsStoreRegistry(Map.of("gens", config), null)) {
                DeleteResult deleted = other.store(null).delete(null, "gens/a.txt", "1234");

                assertThat(deleted.deleted()).isTrue();
                assertThat(deleted.generation()).isEqualTo("1234");
                assertThat(stub.requests()).hasSize(1);
                assertThat(stub.requests().get(0))
                        .startsWith("DELETE /storage/v1/b/gens/o/gens%2Fa.txt?")
                        .contains("generation=1234");
            }
        }
    }

    @Test
    void aBlankMetadataNameIsRefusedBeforeTheCall() {
        assertThatThrownBy(() -> store.put(null, "m.txt", bytes("x"), null, Map.of(" ", "alice")))
                .hasMessageContaining("a metadata name must not be blank");
        assertThatThrownBy(() -> store.copy(null, "a", null, "b", null, false, null, Map.of("", "x")))
                .hasMessageContaining("a metadata name must not be blank");
    }

    @Test
    void signedGetUrlIsVerifiableAndTheEmulatorServesIt() throws Exception {
        store.put(null, "share/report.pdf", bytes("pdf-bytes"), "application/pdf", null);

        SignedUrlResult signed =
                store.signedUrl(null, "share/report.pdf", "GET", Duration.ofMinutes(5), null, "report.pdf");

        assertThat(signed.method()).isEqualTo("GET");
        assertThat(signed.signedBy()).isEqualTo(FakeGcsSupport.SIGNER_EMAIL);
        assertThat(signed.requiredHeaders()).isEmpty();
        assertThat(signed.url()).startsWith(FakeGcsSupport.endpoint() + "/" + bucket + "/share/report.pdf?");
        Map<String, String> query = SignedUrlVerifier.query(signed.url());
        assertThat(query)
                .containsEntry("X-Goog-Algorithm", "GOOG4-RSA-SHA256")
                .containsEntry("X-Goog-Expires", "300")
                .containsEntry("X-Goog-SignedHeaders", "host")
                .containsEntry("response-content-disposition", "attachment; filename=\"report.pdf\"");
        assertThat(query.get("X-Goog-Credential")).startsWith(FakeGcsSupport.SIGNER_EMAIL + "/");
        assertThat(signed.expiresAt())
                .isBetween(Instant.now().plusSeconds(240), Instant.now().plusSeconds(360));
        assertThat(SignedUrlVerifier.verify("GET", signed.url(), Map.of(), FakeGcsSupport.signingPublicKey()))
                .as("the signature verifies with the public key of the signer")
                .isTrue();
        HttpResponse<byte[]> response =
                send(HttpRequest.newBuilder(URI.create(signed.url())).GET().build());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(bytes("pdf-bytes"));
    }

    @Test
    void aSignedUrlThatWasTamperedWithDoesNotVerify() {
        SignedUrlResult signed = store.signedUrl(null, "share/tamper.txt", "GET", null, null, null);
        java.security.PublicKey key = FakeGcsSupport.signingPublicKey();

        assertThat(SignedUrlVerifier.verify("GET", signed.url(), Map.of(), key)).isTrue();
        assertThat(SignedUrlVerifier.verify(
                        "GET", signed.url().replace("share/tamper.txt", "share/other.txt"), Map.of(), key))
                .isFalse();
        assertThat(SignedUrlVerifier.verify("PUT", signed.url(), Map.of(), key)).isFalse();
        assertThat(SignedUrlVerifier.verify(
                        "GET", signed.url().replace("X-Goog-Expires=900", "X-Goog-Expires=9000"), Map.of(), key))
                .isFalse();
    }

    @Test
    void signedGetUrlCarriesTheResponseContentTypeOverrideInTheSignature() {
        SignedUrlResult signed = store.signedUrl(null, "share/data.bin", null, null, "text/csv", null);

        assertThat(SignedUrlVerifier.query(signed.url())).containsEntry("response-content-type", "text/csv");
        assertThat(SignedUrlVerifier.verify("GET", signed.url(), Map.of(), FakeGcsSupport.signingPublicKey()))
                .isTrue();
    }

    @Test
    void theDefaultExpiryAndTheLongestExpiryAreApplied() {
        assertThat(SignedUrlVerifier.query(store.signedUrl(null, "k", "GET", null, null, null)
                                .url())
                        .get("X-Goog-Expires"))
                .isEqualTo("900");
        assertThat(SignedUrlVerifier.query(store.signedUrl(null, "k", "GET", Duration.ofDays(7), null, null)
                                .url())
                        .get("X-Goog-Expires"))
                .isEqualTo("604800");
    }

    @Test
    void signedPutUrlUploadsWithTheRequiredContentTypeHeader() throws Exception {
        SignedUrlResult signed = store.signedUrl(null, "upload/new.txt", "PUT", null, "text/plain", null);

        assertThat(signed.method()).isEqualTo("PUT");
        assertThat(signed.requiredHeaders()).containsExactly(Map.entry("Content-Type", "text/plain"));
        assertThat(SignedUrlVerifier.query(signed.url())).containsEntry("X-Goog-SignedHeaders", "content-type;host");
        assertThat(SignedUrlVerifier.verify(
                        "PUT", signed.url(), signed.requiredHeaders(), FakeGcsSupport.signingPublicKey()))
                .isTrue();
        assertThat(SignedUrlVerifier.verify(
                        "PUT", signed.url(), Map.of("Content-Type", "text/html"), FakeGcsSupport.signingPublicKey()))
                .as("another Content-Type is not what was signed")
                .isFalse();
        HttpRequest.Builder request =
                HttpRequest.newBuilder(URI.create(signed.url())).PUT(HttpRequest.BodyPublishers.ofString("uploaded"));
        signed.requiredHeaders().forEach(request::header);
        HttpResponse<byte[]> response = send(request.build());
        assertThat(response.statusCode()).isIn(200, 201);
        assertThat(store.get(null, "upload/new.txt", null, null).content()).isEqualTo(bytes("uploaded"));
    }

    @Test
    void signedPutUrlWithoutContentTypeNeedsNoHeader() {
        SignedUrlResult signed = store.signedUrl(null, "upload/any.bin", "PUT", null, null, null);

        assertThat(signed.requiredHeaders()).isEmpty();
        assertThat(SignedUrlVerifier.verify("PUT", signed.url(), Map.of(), FakeGcsSupport.signingPublicKey()))
                .isTrue();
    }

    @Test
    void signedUrlValidatesMethodExpiryAndFileName() {
        assertThatThrownBy(() -> store.signedUrl(null, "k", "POST", null, null, null))
                .hasMessageContaining("GET or PUT");
        assertThatThrownBy(() -> store.signedUrl(null, "k", "GET", Duration.ZERO, null, null))
                .hasMessageContaining("expiry must be at least one second");
        assertThatThrownBy(() ->
                        store.signedUrl(null, "k", "GET", Duration.ofDays(7).plusSeconds(1), null, null))
                .hasMessageContaining("lives at most 7 days");
        assertThatThrownBy(() -> store.signedUrl(null, "k", "PUT", null, null, "a.txt"))
                .hasMessageContaining("'fileName' only applies to GET");
        assertThatThrownBy(() -> store.signedUrl(null, "", "GET", null, null, null))
                .hasMessageContaining("'key' is required");
        assertThatThrownBy(() -> store.signedUrl(null, "k", "GET", null, null, "a\r\nX: y"))
                .hasMessageContaining("control characters");
    }

    @Test
    void publicEndpointIsUsedForSignedUrlsOnly() {
        GcsStoreConfig config = FakeGcsSupport.storeConfig(bucket);
        config.setPublicEndpoint("https://files.example.org/");
        GcsStoreRegistry other = new GcsStoreRegistry(Map.of("pub", config), null);
        try {
            SignedUrlResult signed = other.store("pub").signedUrl(null, "k.txt", "GET", null, null, null);
            assertThat(signed.url()).startsWith("https://files.example.org/" + bucket + "/k.txt?");
            assertThat(SignedUrlVerifier.verify("GET", signed.url(), Map.of(), FakeGcsSupport.signingPublicKey()))
                    .isTrue();
            other.store("pub").put(null, "pub.txt", bytes("ok"), null, null);
        } finally {
            other.close();
        }
    }

    @Test
    void storeWithoutACapableSignerRefusesSignedUrlsButWorksOtherwise() {
        GcsStoreConfig config = FakeGcsSupport.storeConfig(bucket);
        config.setSigningCredentialsJson(null);
        GcsStoreRegistry other = new GcsStoreRegistry(Map.of("nosigner", config), null);
        try {
            assertThatThrownBy(() -> other.store(null).signedUrl(null, "k", "GET", null, null, null))
                    .isInstanceOf(GcsConnectorException.class)
                    .hasMessageContaining("Google Cloud Storage store 'nosigner' has no credentials (anonymous)")
                    .hasMessageContaining("cannot sign");
            other.store(null).put(null, "nosigner.txt", bytes("ok"), null, null);
        } finally {
            other.close();
        }
    }

    @Test
    void theStoresOwnServiceAccountKeySignsWhenNoSigningCredentialsAreSet() {
        GcsStoreConfig config = FakeGcsSupport.storeConfig(bucket);
        config.setAnonymous(false);
        config.setSigningCredentialsJson(null);
        config.setCredentialsJson(FakeGcsSupport.signingKeyJson());
        GcsStoreRegistry other = new GcsStoreRegistry(Map.of("keyed", config), null);
        try {
            // signing is local: it needs no call to the service and no token
            SignedUrlResult signed = other.store(null).signedUrl(null, "k.txt", "GET", null, null, null);
            assertThat(signed.signedBy()).isEqualTo(FakeGcsSupport.SIGNER_EMAIL);
            assertThat(SignedUrlVerifier.verify("GET", signed.url(), Map.of(), FakeGcsSupport.signingPublicKey()))
                    .isTrue();
        } finally {
            other.close();
        }
    }

    @Test
    void missingBucketOrKeyIsRefusedWithoutCallingTheService() {
        GcsStoreConfig config = FakeGcsSupport.storeConfig(null);
        GcsStoreRegistry other = new GcsStoreRegistry(Map.of("nobucket", config), null);
        try {
            assertThatThrownBy(() -> other.store(null).put(null, "k", bytes("x"), null, null))
                    .hasMessageContaining("No bucket");
        } finally {
            other.close();
        }
        assertThatThrownBy(() -> store.put(null, "", bytes("x"), null, null)).hasMessageContaining("'key' is required");
    }

    @Test
    void unreachableEndpointFailsLoudly() {
        GcsStoreConfig config = FakeGcsSupport.storeConfig(bucket);
        config.setEndpoint("http://127.0.0.1:1");
        config.setConnectTimeout(Duration.ofSeconds(2));
        GcsStoreRegistry other = new GcsStoreRegistry(Map.of("dead", config), null);
        try {
            assertThatThrownBy(() -> other.store(null).get(null, "k", null, null))
                    .isInstanceOf(GcsConnectorException.class)
                    .hasMessageContaining("gs://" + bucket + "/k");
        } finally {
            other.close();
        }
    }

    @Test
    void putActionRefusesFilesOfTheEngineHostAndStoresNothing() throws IOException {
        Path hostFile = Files.createTempFile("host-secret", ".txt");
        try {
            Files.writeString(hostFile, "secret");
            for (Object content : new Object[] {hostFile, hostFile.toFile()}) {
                assertThatThrownBy(() -> io.github.kthoms.operaton.connector.gcs.internal.GcsAction.PUT.execute(
                                registry, Map.of("key", "host/file.txt", "content", content)))
                        .isInstanceOf(GcsConnectorException.class)
                        .hasMessageContaining("must not be a File or Path");
            }
            assertThat(store.list(null, "host/", null, null, null).objects()).isEmpty();
        } finally {
            Files.delete(hostFile);
        }
    }

    private static HttpResponse<byte[]> send(HttpRequest request) throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofByteArray());
    }
}
