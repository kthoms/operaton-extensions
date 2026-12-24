/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.webdav.WebdavResults.Entry;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.EntryType;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.GetResult;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.ListResult;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.PutResult;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.TransferResult;
import io.github.kthoms.operaton.connector.webdav.WebdavSession.ListOptions;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Every operation against a real Apache httpd with mod_dav; the effect is checked inside the container. */
class WebdavSessionTest {

    private static WebdavServer server;

    @BeforeAll
    static void start() {
        WebdavContainerSupport.ensureStarted();
        server = new WebdavServer("demo", WebdavContainerSupport.demo());
    }

    @AfterAll
    static void stop() {
        server.close();
    }

    private static String dir() {
        return "/" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static WebdavSession session() {
        return server.open();
    }

    private static ListOptions all(int depth) {
        return new ListOptions(e -> true, depth, EnumSet.allOf(EntryType.class), 1000);
    }

    @Test
    void putCreatesTheFileAndReplacesItOnTheSecondCall() {
        String dir = dir();
        session().mkcol(dir, false);

        PutResult first = session().put(dir + "/a.txt", bytes("one"), false, true);
        PutResult second = session().put(dir + "/a.txt", bytes("two!"), false, true);

        assertThat(first.created()).isTrue();
        assertThat(first.size()).isEqualTo(3);
        assertThat(first.path()).isEqualTo(dir + "/a.txt");
        assertThat(second.created()).isFalse();
        assertThat(WebdavContainerSupport.read(dir + "/a.txt")).isEqualTo("two!");
    }

    @Test
    void putWithoutOverwriteFailsOnAnExistingFileAndKeepsIt() {
        String dir = dir();
        session().mkcol(dir, false);
        session().put(dir + "/a.txt", bytes("original"), false, true);

        assertThatThrownBy(() -> session().put(dir + "/a.txt", bytes("other"), false, false))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("overwrite is false")
                .extracting(e -> ((WebdavConnectorException) e).getStatusCode())
                .isEqualTo(412);
        assertThat(WebdavContainerSupport.read(dir + "/a.txt")).isEqualTo("original");
    }

    @Test
    void putIntoAMissingParentFailsWithConflictUnlessCreateParentsIsSet() {
        String dir = dir();

        assertThatThrownBy(() -> session().put(dir + "/deep/er/a.txt", bytes("x"), false, true))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("HTTP 409")
                .extracting(e -> ((WebdavConnectorException) e).getStatusCode())
                .isEqualTo(409);
        assertThat(WebdavContainerSupport.exists(dir)).isFalse();

        session().put(dir + "/deep/er/a.txt", bytes("x"), true, true);

        assertThat(WebdavContainerSupport.read(dir + "/deep/er/a.txt")).isEqualTo("x");
    }

    @Test
    void namesWithSpacesUmlautsAndPercentAreEncodedAndComeBackUnchanged() {
        String dir = dir();
        session().mkcol(dir, false);
        String name = "/Vertrag Müller 100% #1 (final).txt";

        session().put(dir + name, bytes("ü"), false, true);

        assertThat(WebdavContainerSupport.read(dir + name)).isEqualTo("ü");
        ListResult listing = session().list(dir, all(1));
        assertThat(listing.entries()).extracting(Entry::name).containsExactly("Vertrag Müller 100% #1 (final).txt");
        assertThat(new String(session().get(dir + name, 1000, false).content(), StandardCharsets.UTF_8))
                .isEqualTo("ü");
    }

    @Test
    void getReturnsTheContentAndTheMetadata() {
        String dir = dir();
        session().mkcol(dir, false);
        session().put(dir + "/a.txt", bytes("hello"), false, true);

        GetResult result = session().get(dir + "/a.txt", Long.MAX_VALUE, false);

        assertThat(result.content()).isEqualTo(bytes("hello"));
        assertThat(result.modifiedTime()).isNotNull();
        assertThat(result.etag()).isNotBlank();
        assertThat(result.deleted()).isFalse();
    }

    @Test
    void getDeletesTheFileOnlyAfterReadingIt() {
        String dir = dir();
        session().mkcol(dir, false);
        session().put(dir + "/a.txt", bytes("hello"), false, true);

        GetResult result = session().get(dir + "/a.txt", Long.MAX_VALUE, true);

        assertThat(result.deleted()).isTrue();
        assertThat(WebdavContainerSupport.exists(dir + "/a.txt")).isFalse();
    }

    @Test
    void getAtTheLimitPassesAndOneByteOverFailsWithoutDeletingTheFile() {
        String dir = dir();
        session().mkcol(dir, false);
        session().put(dir + "/ten.bin", bytes("0123456789"), false, true);

        assertThat(session().get(dir + "/ten.bin", 10, false).content()).hasSize(10);

        assertThatThrownBy(() -> session().get(dir + "/ten.bin", 9, true))
                .isInstanceOf(WebdavFileTooLargeException.class)
                .hasMessageContaining("larger than the limit");
        assertThat(WebdavContainerSupport.exists(dir + "/ten.bin"))
                .as("a refused download deletes nothing")
                .isTrue();
    }

    @Test
    void theServerWideDownloadLimitAppliesAndTheCallCanOnlyLowerIt() {
        WebdavServerConfig config = WebdavContainerSupport.demo();
        config.setMaxDownloadBytes(5);
        String dir = dir();
        try (WebdavServer small = new WebdavServer("small", config)) {
            session().mkcol(dir, false);
            session().put(dir + "/six.bin", bytes("012345"), false, true);
            session().put(dir + "/five.bin", bytes("01234"), false, true);

            assertThat(small.open()
                            .get(dir + "/five.bin", Long.MAX_VALUE, false)
                            .content())
                    .hasSize(5);
            assertThatThrownBy(() -> small.open().get(dir + "/six.bin", Long.MAX_VALUE, false))
                    .isInstanceOf(WebdavFileTooLargeException.class);
        }
    }

    @Test
    void putAtTheUploadLimitPassesAndOneByteOverFailsBeforeAnyRequest() {
        WebdavServerConfig config = WebdavContainerSupport.demo();
        config.setMaxUploadBytes(4);
        String dir = dir();
        try (WebdavServer small = new WebdavServer("small", config)) {
            session().mkcol(dir, false);
            small.open().put(dir + "/four.bin", bytes("0123"), false, true);

            assertThatThrownBy(() -> small.open().put(dir + "/five.bin", bytes("01234"), false, true))
                    .isInstanceOf(WebdavFileTooLargeException.class)
                    .hasMessageContaining("max-upload-bytes");
            assertThat(WebdavContainerSupport.exists(dir + "/five.bin")).isFalse();
        }
    }

    @Test
    void getOfAMissingFileFailsWith404AndOfACollectionIsRefused() {
        String dir = dir();
        session().mkcol(dir, false);

        assertThatThrownBy(() -> session().get(dir + "/missing.txt", 100, false))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("HTTP 404")
                .extracting(e -> ((WebdavConnectorException) e).getStatusCode())
                .isEqualTo(404);
        assertThatThrownBy(() -> session().get(dir + "/", 100, false))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("names a collection");
    }

    @Test
    void listReturnsTheDirectLevelWithMetadataAndFilters() {
        String dir = dir();
        session().mkcol(dir + "/sub", true);
        session().put(dir + "/a.csv", bytes("1"), false, true);
        session().put(dir + "/b.txt", bytes("22"), false, true);
        session().put(dir + "/sub/c.csv", bytes("333"), false, true);

        ListResult files = session().list(dir, new ListOptions(e -> true, 1, EnumSet.of(EntryType.FILE), 100));
        ListResult everything = session().list(dir + "/", all(1));
        ListResult csv = session()
                .list(dir, new ListOptions(e -> e.name().endsWith(".csv"), 2, EnumSet.of(EntryType.FILE), 100));

        assertThat(files.entries()).extracting(Entry::name).containsExactlyInAnyOrder("a.csv", "b.txt");
        assertThat(files.truncated()).isFalse();
        assertThat(everything.entries())
                .extracting(Entry::name, Entry::type)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("a.csv", EntryType.FILE),
                        org.assertj.core.groups.Tuple.tuple("b.txt", EntryType.FILE),
                        org.assertj.core.groups.Tuple.tuple("sub", EntryType.DIRECTORY));
        Entry b = files.entries().stream()
                .filter(e -> e.name().equals("b.txt"))
                .findFirst()
                .orElseThrow();
        assertThat(b.size()).isEqualTo(2);
        assertThat(b.path()).isEqualTo(dir + "/b.txt");
        assertThat(b.relativePath()).isEqualTo("b.txt");
        assertThat(b.modifiedTime()).isNotNull();
        assertThat(b.etag()).isNotBlank();
        assertThat(csv.entries()).extracting(Entry::relativePath).containsExactlyInAnyOrder("a.csv", "sub/c.csv");
    }

    @Test
    void listOfAnEmptyCollectionIsEmptyButAMissingOrNonCollectionPathFails() {
        String dir = dir();
        session().mkcol(dir, false);
        session().put(dir + "/file.txt", bytes("x"), false, true);

        assertThat(session().list(dir, all(1)).entries()).hasSize(1);
        session().mkcol(dir + "/empty", false);
        assertThat(session().list(dir + "/empty", all(1)).entries()).isEmpty();
        assertThatThrownBy(() -> session().list(dir + "/missing", all(1)))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("HTTP 404");
        assertThatThrownBy(() -> session().list(dir + "/file.txt", all(1)))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("not a collection");
    }

    @Test
    void listCapAtTheLimitIsNotTruncatedAndOneMoreIsTruncated() {
        String dir = dir();
        session().mkcol(dir, false);
        for (int i = 0; i < 4; i++) {
            session().put(dir + "/f" + i + ".txt", bytes("x"), false, true);
        }

        ListResult atCap = session().list(dir, new ListOptions(e -> true, 1, EnumSet.of(EntryType.FILE), 4));
        ListResult overCap = session().list(dir, new ListOptions(e -> true, 1, EnumSet.of(EntryType.FILE), 3));

        assertThat(atCap.entries()).hasSize(4);
        assertThat(atCap.truncated()).isFalse();
        assertThat(overCap.entries()).hasSize(3);
        assertThat(overCap.truncated()).isTrue();
    }

    @Test
    void theServerWideListCapAppliesEvenWhenTheCallAsksForMore() {
        WebdavServerConfig config = WebdavContainerSupport.demo();
        config.setMaxListEntries(2);
        String dir = dir();
        session().mkcol(dir, false);
        for (int i = 0; i < 3; i++) {
            session().put(dir + "/f" + i + ".txt", bytes("x"), false, true);
        }
        try (WebdavServer small = new WebdavServer("small", config)) {
            ListResult result = small.open()
                    .list(dir, new ListOptions(e -> true, 1, EnumSet.of(EntryType.FILE), Integer.MAX_VALUE));

            assertThat(result.entries()).hasSize(2);
            assertThat(result.truncated()).isTrue();
        }
    }

    @Test
    void listDepthIsBoundedByTheCallAndByMaxListDepth() {
        String dir = dir();
        session().mkcol(dir + "/a/b/c", true);
        session().put(dir + "/a/b/c/deep.txt", bytes("x"), false, true);
        WebdavServerConfig config = WebdavContainerSupport.demo();
        config.setMaxListDepth(2);

        ListOptions files = new ListOptions(e -> true, 3, EnumSet.of(EntryType.FILE), 100);
        assertThat(session().list(dir, files).entries()).isEmpty();
        assertThat(session()
                        .list(dir, new ListOptions(e -> true, 4, EnumSet.of(EntryType.FILE), 100))
                        .entries())
                .extracting(Entry::relativePath)
                .containsExactly("a/b/c/deep.txt");
        try (WebdavServer limited = new WebdavServer("limited", config)) {
            assertThatThrownBy(() -> limited.open()
                            .list(dir, new ListOptions(e -> true, 3, EnumSet.allOf(EntryType.class), 100)))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("'depth' must be between 1 and 2 (max-list-depth)");
        }
    }

    @Test
    void mkcolCreatesNestedCollectionsAndReportsAnExistingOneAsNotCreated() {
        String dir = dir();

        assertThat(session().mkcol(dir + "/a/b", true)).isTrue();
        assertThat(session().mkcol(dir + "/a/b", true)).isFalse();

        assertThat(WebdavContainerSupport.isDirectory(dir + "/a/b")).isTrue();
        assertThatThrownBy(() -> session().mkcol(dir + "/x/y", false))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("HTTP 409");
    }

    @Test
    void mkcolOnAFileFailsLoudly() {
        String dir = dir();
        session().mkcol(dir, false);
        session().put(dir + "/file", bytes("x"), false, true);

        assertThatThrownBy(() -> session().mkcol(dir + "/file", true))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("not a collection");
    }

    @Test
    void moveRenamesAndRefusesToOverwriteByDefault() {
        String dir = dir();
        session().mkcol(dir, false);
        session().put(dir + "/a.txt", bytes("a"), false, true);
        session().put(dir + "/b.txt", bytes("b"), false, true);

        TransferResult moved = session().move(dir + "/a.txt", dir + "/c.txt", false, false);

        assertThat(moved.created()).isTrue();
        assertThat(moved.source()).isEqualTo(dir + "/a.txt");
        assertThat(moved.target()).isEqualTo(dir + "/c.txt");
        assertThat(WebdavContainerSupport.exists(dir + "/a.txt")).isFalse();
        assertThat(WebdavContainerSupport.read(dir + "/c.txt")).isEqualTo("a");
        assertThatThrownBy(() -> session().move(dir + "/c.txt", dir + "/b.txt", false, false))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("HTTP 412");
        assertThat(WebdavContainerSupport.read(dir + "/b.txt")).isEqualTo("b");

        TransferResult replaced = session().move(dir + "/c.txt", dir + "/b.txt", false, true);

        assertThat(replaced.created()).isFalse();
        assertThat(WebdavContainerSupport.read(dir + "/b.txt")).isEqualTo("a");
    }

    @Test
    void moveCreatesMissingParentsOnlyWhenAsked() {
        String dir = dir();
        session().mkcol(dir, false);
        session().put(dir + "/a.txt", bytes("a"), false, true);

        // Apache mod_dav answers a MOVE into a missing parent with 500 (RFC 4918 asks for 409); either way it fails
        assertThatThrownBy(() -> session().move(dir + "/a.txt", dir + "/new/dir/a.txt", false, false))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("HTTP 500");
        assertThat(WebdavContainerSupport.exists(dir + "/a.txt")).isTrue();

        session().move(dir + "/a.txt", dir + "/new/dir/a.txt", true, false);

        assertThat(WebdavContainerSupport.read(dir + "/new/dir/a.txt")).isEqualTo("a");
    }

    @Test
    void copyKeepsTheSourceAndCopiesACollectionWithItsContent() {
        String dir = dir();
        session().mkcol(dir + "/src", true);
        session().put(dir + "/src/a.txt", bytes("a"), false, true);

        TransferResult copied = session().copy(dir + "/src/a.txt", dir + "/copy.txt", false, false);
        session().copy(dir + "/src", dir + "/dst", false, false);

        assertThat(copied.created()).isTrue();
        assertThat(WebdavContainerSupport.read(dir + "/src/a.txt")).isEqualTo("a");
        assertThat(WebdavContainerSupport.read(dir + "/copy.txt")).isEqualTo("a");
        assertThat(WebdavContainerSupport.read(dir + "/dst/a.txt")).isEqualTo("a");
        assertThatThrownBy(() -> session().copy(dir + "/src/a.txt", dir + "/copy.txt", false, false))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("HTTP 412");
    }

    @Test
    void moveOfAMissingSourceFailsWith404() {
        String dir = dir();
        session().mkcol(dir, false);

        assertThatThrownBy(() -> session().move(dir + "/none", dir + "/other", false, false))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("HTTP 404");
    }

    @Test
    void deleteRemovesAFileAndReportsMissingPathsAccordingToIgnoreMissing() {
        String dir = dir();
        session().mkcol(dir, false);
        session().put(dir + "/a.txt", bytes("a"), false, true);

        assertThat(session().delete(dir + "/a.txt", false, false)).isTrue();

        assertThat(WebdavContainerSupport.exists(dir + "/a.txt")).isFalse();
        assertThat(session().delete(dir + "/a.txt", false, true)).isFalse();
        assertThatThrownBy(() -> session().delete(dir + "/a.txt", false, false))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("HTTP 404");
    }

    @Test
    void deleteOfACollectionNeedsRecursiveAndThenRemovesEverythingBelow() {
        String dir = dir();
        session().mkcol(dir + "/sub", true);
        session().put(dir + "/sub/a.txt", bytes("a"), false, true);

        assertThatThrownBy(() -> session().delete(dir, false, false))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("set recursive=true");
        assertThat(WebdavContainerSupport.exists(dir + "/sub/a.txt")).isTrue();

        assertThat(session().delete(dir, true, false)).isTrue();

        assertThat(WebdavContainerSupport.exists(dir)).isFalse();
        assertThatThrownBy(() -> session().delete("/", true, false))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("base collection itself");
    }

    @Test
    void statAndExistsDescribeFilesAndCollections() {
        String dir = dir();
        session().mkcol(dir, false);
        session().put(dir + "/a.txt", bytes("abc"), false, true);

        assertThat(session().stat(dir + "/a.txt").size()).isEqualTo(3);
        assertThat(session().stat(dir).type()).isEqualTo(EntryType.DIRECTORY);
        assertThat(session().exists(dir + "/none")).isFalse();
        assertThat(session().exists("/")).isTrue();
        assertThat(List.of(session().stat(dir).name())).containsExactly(dir.substring(1));
    }

    @Test
    void aBearerTokenAuthenticatesAndAWrongOneIsRefused() {
        WebdavServerConfig wrong = WebdavContainerSupport.token();
        wrong.setBearerToken("wrong-token");
        try (WebdavServer ok = new WebdavServer("token", WebdavContainerSupport.token());
                WebdavServer bad = new WebdavServer("bad", wrong)) {
            String dir = dir();

            ok.open().mkcol(dir, false);
            ok.open().put(dir + "/a.txt", bytes("t"), false, true);

            assertThat(ok.open().get(dir + "/a.txt", 100, false).content()).isEqualTo(bytes("t"));
            assertThatThrownBy(() -> bad.open().mkcol(dir() + "x", false))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("HTTP 403")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("wrong-token"));
        }
    }

    @Test
    void wrongBasicCredentialsFailWith401AndNeverShowThePassword() {
        WebdavServerConfig config = WebdavContainerSupport.demo();
        config.setPassword("not-the-password-123");
        try (WebdavServer bad = new WebdavServer("bad", config)) {
            assertThatThrownBy(() -> bad.open().mkcol(dir(), false))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("HTTP 401")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("not-the-password-123"));
        }
    }

    @Test
    void anUnreachableServerFailsWithoutAHang() {
        WebdavServerConfig config = WebdavContainerSupport.demo();
        config.setBaseUrl("http://127.0.0.1:1/dav/");
        config.setConnectTimeout(Duration.ofSeconds(2));
        config.setRequestTimeout(Duration.ofSeconds(3));
        try (WebdavServer down = new WebdavServer("down", config)) {
            assertThatThrownBy(() -> down.open().mkcol(dir(), false))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("the request failed");
        }
    }

    @Test
    void aClosedServerRefusesNewSessions() {
        WebdavServer closed = new WebdavServer("closed", WebdavContainerSupport.demo());
        closed.close();

        assertThatThrownBy(closed::open)
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("closed");
    }

    @Test
    void moveWithCreateParentsOfAMissingSourceFailsWithoutLeavingParentCollectionsBehind() {
        String dir = dir();
        session().mkcol(dir, false);

        assertThatThrownBy(() -> session().move(dir + "/none", dir + "/new/deep/target", true, false))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("HTTP 404");

        assertThat(WebdavContainerSupport.exists(dir + "/new")).isFalse();
    }
}
