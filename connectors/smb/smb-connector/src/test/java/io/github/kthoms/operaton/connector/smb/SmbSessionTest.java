/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.smb.SmbResults.Entry;
import io.github.kthoms.operaton.connector.smb.SmbResults.EntryType;
import io.github.kthoms.operaton.connector.smb.SmbResults.ListResult;
import io.github.kthoms.operaton.connector.smb.SmbSession.ListOptions;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The file operations against a real Samba server. */
class SmbSessionTest {

    static SmbServer server;

    @BeforeAll
    static void connect() {
        SmbContainerSupport.ensureStarted();
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setMaxDownloadBytes(64L * 1024 * 1024);
        config.setOperationTimeout(java.time.Duration.ofMinutes(3));
        server = new SmbServer("demo", config);
    }

    @AfterAll
    static void close() {
        server.close();
    }

    private static String dir() {
        return "/" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static List<String> names(SmbSession s, String dir) {
        return s.list(dir, new ListOptions(e -> true, 1, EnumSet.allOf(EntryType.class), 1000)).entries().stream()
                .map(Entry::name)
                .toList();
    }

    @Test
    void atomicUploadLeavesOnlyTheFinalFileAndCanBeRead() {
        String dir = dir();
        try (SmbSession s = server.open()) {
            var result = s.put(dir + "/orders.csv", bytes("id;qty\n1;2\n"), true, true, true);
            assertThat(result.atomic()).isTrue();
            assertThat(result.size()).isEqualTo(11);
            assertThat(names(s, dir)).containsExactly("orders.csv");
            assertThat(new String(s.get(dir + "/orders.csv", 1000, false).content(), StandardCharsets.UTF_8))
                    .isEqualTo("id;qty\n1;2\n");
        }
    }

    @Test
    void anAtomicUploadIsNeverVisibleUnderItsFinalNameBeforeItIsComplete() throws Exception {
        String dir = dir();
        byte[] content = new byte[8 * 1024 * 1024];
        new Random(1).nextBytes(content);
        try (SmbSession writer = server.open();
                SmbSession reader = server.open()) {
            writer.mkdir(dir, true);
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<?> upload = pool.submit(() -> writer.put(dir + "/big.bin", content, false, true, true));
                while (!upload.isDone()) {
                    for (Entry e : reader.list(dir, ListOptions.filesIn(10)).entries()) {
                        if (e.name().equals("big.bin")) {
                            assertThat(e.size()).isEqualTo(content.length);
                        } else {
                            assertThat(e.name()).endsWith(SmbSession.TEMP_SUFFIX);
                        }
                    }
                }
                upload.get();
            } finally {
                pool.shutdownNow();
            }
            assertThat(names(reader, dir)).containsExactly("big.bin");
        }
    }

    @Test
    void nonAtomicUploadWritesInPlace() {
        String dir = dir();
        try (SmbSession s = server.open()) {
            assertThat(s.put(dir + "/a.txt", bytes("x"), true, false, true).atomic())
                    .isFalse();
            assertThat(names(s, dir)).containsExactly("a.txt");
        }
    }

    @Test
    void overwriteOffKeepsTheExistingFile() {
        String dir = dir();
        try (SmbSession s = server.open()) {
            s.put(dir + "/a.txt", bytes("one"), true, true, true);
            assertThatThrownBy(() -> s.put(dir + "/a.txt", bytes("two"), false, true, false))
                    .hasMessageContaining("already exists");
            assertThatThrownBy(() -> s.put(dir + "/a.txt", bytes("two"), false, false, false))
                    .hasMessageContaining("already exists");
            assertThat(new String(s.get(dir + "/a.txt", 100, false).content())).isEqualTo("one");
            s.put(dir + "/a.txt", bytes("three"), false, true, true);
            assertThat(new String(s.get(dir + "/a.txt", 100, false).content())).isEqualTo("three");
            assertThat(names(s, dir)).containsExactly("a.txt");
        }
    }

    @Test
    void missingParentFailsWithoutCreateParents() {
        try (SmbSession s = server.open()) {
            assertThatThrownBy(() -> s.put(dir() + "/sub/a.txt", bytes("x"), false, true, true))
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("no such file");
        }
    }

    @Test
    void aFailedAtomicUploadRemovesItsTempFile() {
        String dir = dir();
        try (SmbSession s = server.open()) {
            s.mkdir(dir + "/target/child", true);
            // the target is a non-empty directory: the final rename fails
            assertThatThrownBy(() -> s.put(dir + "/target", bytes("x"), false, true, true))
                    .isInstanceOf(SmbConnectorException.class);
            assertThat(names(s, dir)).containsExactly("target");
        }
    }

    @Test
    void largeFileRoundTripsIntact() throws Exception {
        String dir = dir();
        byte[] content = new byte[32 * 1024 * 1024];
        new Random(42).nextBytes(content);
        try (SmbSession s = server.open()) {
            s.put(dir + "/large.bin", content, true, true, true);
            assertThat(s.stat(dir + "/large.bin").size()).isEqualTo(content.length);
            byte[] back = s.get(dir + "/large.bin", Long.MAX_VALUE, false).content();
            assertThat(MessageDigest.isEqual(
                            MessageDigest.getInstance("SHA-256").digest(back),
                            MessageDigest.getInstance("SHA-256").digest(content)))
                    .isTrue();
        }
    }

    @Test
    void downloadAboveTheLimitFailsLoudlyWithoutDownloading() {
        String dir = dir();
        try (SmbSession s = server.open()) {
            s.put(dir + "/two-kib.bin", new byte[2048], true, true, true);
            assertThatThrownBy(() -> s.get(dir + "/two-kib.bin", 1024, false))
                    .isInstanceOf(SmbFileTooLargeException.class)
                    .hasMessageContaining("download limit of 1024");
            assertThat(s.get(dir + "/two-kib.bin", 2048, false).content()).hasSize(2048);
            assertThat(s.exists(dir + "/two-kib.bin")).isTrue();
        }
        SmbServerConfig small = SmbContainerSupport.demo();
        small.setMaxDownloadBytes(1024);
        try (SmbServer limited = new SmbServer("small", small);
                SmbSession s = limited.open()) {
            // a call can lower the server limit but never raise it
            assertThatThrownBy(() -> s.get(dir + "/two-kib.bin", Long.MAX_VALUE, false))
                    .isInstanceOf(SmbFileTooLargeException.class);
        }
    }

    @Test
    void theLargestConfigurableLimitStillReadsTheFileInsteadOfAnEmptyOne() {
        String dir = dir();
        SmbServerConfig widest = SmbContainerSupport.demo();
        widest.setMaxDownloadBytes(SmbServerConfig.MAX_DOWNLOAD_BYTES_CEILING);
        try (SmbServer wide = new SmbServer("widest", widest);
                SmbSession s = wide.open()) {
            s.put(dir + "/small.txt", bytes("content"), true, true, true);
            assertThat(s.get(dir + "/small.txt", Long.MAX_VALUE, false).content())
                    .isEqualTo(bytes("content"));
        }
    }

    @Test
    void deleteAfterDownloadRemovesTheFileOnlyAfterReadingIt() {
        String dir = dir();
        try (SmbSession s = server.open()) {
            s.put(dir + "/once.txt", bytes("payload"), true, true, true);
            var result = s.get(dir + "/once.txt", 100, true);
            assertThat(result.deleted()).isTrue();
            assertThat(new String(result.content())).isEqualTo("payload");
            assertThat(s.exists(dir + "/once.txt")).isFalse();
            assertThatThrownBy(() -> s.get(dir + "/once.txt", 100, false)).hasMessageContaining("no such file");
            assertThatThrownBy(() -> s.get(dir, 100, false)).hasMessageContaining("is a directory");
        }
    }

    @Test
    void listFiltersRecursesAndCaps() {
        String dir = dir();
        try (SmbSession s = server.open()) {
            for (String f : List.of("a.csv", "b.csv", "c.txt", "sub/d.csv", "sub/deep/e.csv")) {
                s.put(dir + "/" + f, bytes(f), true, true, true);
            }
            assertThat(s.list(dir, ListOptions.filesIn(100)).entries())
                    .extracting(Entry::name)
                    .containsExactly("a.csv", "b.csv", "c.txt");
            var csvDepth2 = s.list(
                    dir, new ListOptions(entry -> entry.name().endsWith(".csv"), 2, EnumSet.of(EntryType.FILE), 100));
            assertThat(csvDepth2.entries())
                    .extracting(Entry::relativePath)
                    .containsExactly("a.csv", "b.csv", "sub/d.csv");
            var all = s.list(dir, new ListOptions(e -> true, 10, EnumSet.of(EntryType.FILE), 100));
            assertThat(all.entries()).hasSize(5);
            var dirs = s.list(dir, new ListOptions(e -> true, 10, EnumSet.of(EntryType.DIRECTORY), 100));
            assertThat(dirs.entries()).extracting(Entry::relativePath).containsExactly("sub", "sub/deep");
            ListResult capped = s.list(dir, new ListOptions(e -> true, 10, EnumSet.of(EntryType.FILE), 2));
            assertThat(capped.entries()).hasSize(2);
            assertThat(capped.truncated()).isTrue();
            Entry first = all.entries().get(0);
            assertThat(first.size()).isEqualTo(5);
            assertThat(first.modifiedTime()).isNotNull();
            assertThat(first.type()).isEqualTo(EntryType.FILE);
            assertThatThrownBy(() -> s.list(dir + "/missing", ListOptions.filesIn(1)))
                    .hasMessageContaining("no such file");
            assertThatThrownBy(() -> s.list(dir, new ListOptions(e -> true, 0, EnumSet.of(EntryType.FILE), 1)))
                    .hasMessageContaining("depth must be");
        }
    }

    @Test
    void moveRenamesAndHonoursOverwrite() {
        String dir = dir();
        try (SmbSession s = server.open()) {
            s.put(dir + "/a.txt", bytes("a"), true, true, true);
            s.put(dir + "/b.txt", bytes("b"), true, true, true);
            s.move(dir + "/a.txt", dir + "/moved/a.txt", true, false);
            assertThat(s.exists(dir + "/a.txt")).isFalse();
            assertThatThrownBy(() -> s.move(dir + "/b.txt", dir + "/moved/a.txt", false, false))
                    .hasMessageContaining("already exists");
            assertThat(s.exists(dir + "/b.txt")).isTrue();
            s.move(dir + "/b.txt", dir + "/moved/a.txt", false, true);
            assertThat(new String(s.get(dir + "/moved/a.txt", 10, false).content()))
                    .isEqualTo("b");
            assertThatThrownBy(() -> s.move(dir + "/nope", dir + "/x", false, false))
                    .isInstanceOf(SmbConnectorException.class);
        }
    }

    @Test
    void deleteHandlesFilesDirectoriesAndMissingPaths() {
        String dir = dir();
        try (SmbSession s = server.open()) {
            s.put(dir + "/tree/a/b.txt", bytes("b"), true, true, true);
            assertThatThrownBy(() -> s.delete(dir + "/tree", false, false)).isInstanceOf(SmbConnectorException.class);
            assertThat(s.delete(dir + "/tree/a/b.txt", false, false)).isTrue();
            s.put(dir + "/tree/a/c.txt", bytes("c"), false, true, true);
            assertThat(s.delete(dir + "/tree", true, false)).isTrue();
            assertThat(s.exists(dir + "/tree")).isFalse();
            assertThat(s.delete(dir + "/tree", true, true)).isFalse();
            assertThatThrownBy(() -> s.delete(dir + "/tree", true, false)).hasMessageContaining("no such file");
        }
    }

    @Test
    void mkdirIsIdempotentAndRefusesAFile() {
        String dir = dir();
        try (SmbSession s = server.open()) {
            assertThat(s.mkdir(dir + "/a/b/c", true)).isTrue();
            assertThat(s.stat(dir + "/a/b/c").type()).isEqualTo(EntryType.DIRECTORY);
            assertThat(s.mkdir(dir + "/a/b/c", true)).isFalse();
            assertThat(s.mkdir(dir + "/a/b/c", false)).isFalse();
            assertThatThrownBy(() -> s.mkdir(dir + "/x/y", false)).isInstanceOf(SmbConnectorException.class);
            s.put(dir + "/file", bytes("x"), false, true, true);
            assertThatThrownBy(() -> s.mkdir(dir + "/file", true)).isInstanceOf(SmbConnectorException.class);
        }
    }

    @Test
    void namesWithSpacesAndUnicodeSurvive() {
        String dir = dir();
        try (SmbSession s = server.open()) {
            String path = dir + "/Bestellung März (final) #1.csv";
            s.put(path, bytes("ü"), true, true, true);
            assertThat(names(s, dir)).containsExactly("Bestellung März (final) #1.csv");
            assertThat(new String(s.get(path, 10, false).content(), StandardCharsets.UTF_8))
                    .isEqualTo("ü");
        }
    }

    @Test
    void concurrentCallsOnOneServerAreIndependent() throws Exception {
        String dir = dir();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                int n = i;
                results.add(pool.submit(() -> {
                    try (SmbSession s = server.open()) {
                        s.put(dir + "/f" + n + ".txt", bytes("v" + n), true, true, true);
                        return new String(
                                s.get(dir + "/f" + n + ".txt", 10, false).content());
                    }
                }));
            }
            for (int i = 0; i < 16; i++) {
                assertThat(results.get(i).get()).isEqualTo("v" + i);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- paths that leave the share (SEC-5) ----

    @Test
    void everyOperationRefusesAPathThatLeavesTheShare() {
        SmbContainerSupport.exec("sh", "-c", "echo top-secret > /samba/outside.txt");
        String dir = dir();
        try (SmbSession s = server.open()) {
            s.put(dir + "/inside.txt", bytes("x"), true, true, true);
            for (String hostile : List.of(
                    "/../outside.txt",
                    dir + "/../../outside.txt",
                    "..\\outside.txt",
                    "//server/data/inside.txt",
                    "C:/outside.txt",
                    dir + "/inside.txt:stream")) {
                assertRefused("stat", () -> s.stat(hostile));
                assertRefused("exists", () -> s.exists(hostile));
                assertRefused("get", () -> s.get(hostile, 1000, false));
                assertRefused("get-delete", () -> s.get(hostile, 1000, true));
                assertRefused("put", () -> s.put(hostile, bytes("x"), true, true, true));
                assertRefused("put in place", () -> s.put(hostile, bytes("x"), true, false, true));
                assertRefused("list", () -> s.list(hostile, ListOptions.filesIn(10)));
                assertRefused("move source", () -> s.move(hostile, dir + "/moved.txt", false, true));
                assertRefused("move target", () -> s.move(dir + "/inside.txt", hostile, true, true));
                assertRefused("delete", () -> s.delete(hostile, true, true));
                assertRefused("mkdir", () -> s.mkdir(hostile, true));
            }
            assertThat(names(s, dir)).containsExactly("inside.txt");
        }
        // nothing outside the share was touched, and the file outside is not reachable by its name inside
        assertThat(SmbContainerSupport.exec("cat", "/samba/outside.txt")).contains("top-secret");
        try (SmbSession s = server.open()) {
            assertThat(s.exists("/outside.txt")).isFalse();
        }
    }

    private static void assertRefused(String what, Runnable call) {
        assertThatThrownBy(call::run)
                .as(what)
                .isInstanceOf(SmbConnectorException.class)
                .hasMessageContaining("refused")
                .hasMessageContaining("cannot leave it");
    }

    @Test
    void aDeleteRemovesASymbolicLinkAndNeverItsTarget() {
        String dir = dir();
        try (SmbSession s = server.open()) {
            s.put(dir + "/target.txt", bytes("keep me"), true, true, true);
            SmbContainerSupport.exec(
                    "ln", "-s", "/samba/data" + dir + "/target.txt", "/samba/data" + dir + "/link.txt");
            assertThat(s.delete(dir + "/link.txt", false, false)).isTrue();
            assertThat(names(s, dir)).containsExactly("target.txt");
            assertThat(new String(s.get(dir + "/target.txt", 100, false).content(), StandardCharsets.UTF_8))
                    .isEqualTo("keep me");
        }
    }

    @Test
    void entriesCarryTheirDosAttributesAndAModificationTime() {
        String dir = dir();
        try (SmbSession s = server.open()) {
            s.put(dir + "/a.txt", bytes("x"), true, true, true);
            Entry file = s.stat(dir + "/a.txt");
            assertThat(file.type()).isEqualTo(EntryType.FILE);
            assertThat(file.size()).isEqualTo(1);
            assertThat(file.modifiedTime()).isNotNull();
            assertThat(file.attributes()).isNotNull().matches("([a-z]+(,[a-z]+)*)?");
            Entry directory = s.stat(dir);
            assertThat(directory.type()).isEqualTo(EntryType.DIRECTORY);
            assertThat(directory.size()).isZero();
            assertThat(s.stat("/").type()).isEqualTo(EntryType.DIRECTORY);
            assertThat(file.path()).isEqualTo(dir.substring(1) + "/a.txt");
        }
    }

    @Test
    void theRootOfTheShareCannotBeDeletedOrMoved() {
        try (SmbSession s = server.open()) {
            assertThatThrownBy(() -> s.delete("/", true, false)).hasMessageContaining("root of the share");
            assertThatThrownBy(() -> s.move("/", "/x", false, false)).hasMessageContaining("root of the share");
            assertThat(s.mkdir("/", true)).isFalse();
        }
    }

    @Test
    void aTransferThatTakesLongerThanTheOperationTimeoutFails() {
        // a clock that moves one second per reading: the deadline of 2 seconds passes while the file is read
        java.time.Clock ticking = new java.time.Clock() {
            private final java.util.concurrent.atomic.AtomicLong seconds = new java.util.concurrent.atomic.AtomicLong();

            @Override
            public java.time.ZoneId getZone() {
                return java.time.ZoneOffset.UTC;
            }

            @Override
            public java.time.Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public java.time.Instant instant() {
                return java.time.Instant.EPOCH.plusSeconds(seconds.getAndIncrement());
            }
        };
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setOperationTimeout(java.time.Duration.ofSeconds(2));
        String dir = dir();
        try (SmbSession s = server.open()) {
            s.put(dir + "/big.bin", new byte[4 * 1024 * 1024], true, true, true);
        }
        try (SmbServer slow = new SmbServer("slow", config, ticking);
                SmbSession limited = slow.open()) {
            assertThatThrownBy(() -> limited.get(dir + "/big.bin", 64L * 1024 * 1024, false))
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("Cannot get '" + dir + "/big.bin' on SMB server 'slow'")
                    .hasMessageContaining("not finished within the operation-timeout of PT2S");
        }
    }

    @Test
    void anOperationTimeoutThatIsTooShortFailsTheConnectionLoudly() {
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setOperationTimeout(java.time.Duration.ofMillis(1));
        try (SmbServer slow = new SmbServer("slow", config)) {
            assertThatThrownBy(slow::open)
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("Cannot connect to SMB server 'slow'")
                    .hasMessageContaining("Timeout");
        }
    }

    @Test
    void aPutThatMissesItsDeadlineLeavesNoTemporaryFile() {
        java.time.Clock ticking = new java.time.Clock() {
            private final java.util.concurrent.atomic.AtomicLong seconds = new java.util.concurrent.atomic.AtomicLong();

            @Override
            public java.time.ZoneId getZone() {
                return java.time.ZoneOffset.UTC;
            }

            @Override
            public java.time.Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public java.time.Instant instant() {
                return java.time.Instant.EPOCH.plusSeconds(seconds.getAndIncrement());
            }
        };
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setOperationTimeout(java.time.Duration.ofSeconds(2));
        String dir = dir();
        try (SmbServer slow = new SmbServer("slow", config, ticking);
                SmbSession limited = slow.open();
                SmbSession check = server.open()) {
            assertThatThrownBy(() -> limited.put(dir + "/big.bin", new byte[4 * 1024 * 1024], true, true, true))
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("not finished within the operation-timeout of PT2S");
            assertThat(names(check, dir))
                    .as("neither the file nor its .part file")
                    .isEmpty();
        }
    }

    @Test
    void createIfAbsentCreatesExactlyOnce() {
        String path = dir() + ".claim";
        try (SmbSession s = server.open()) {
            assertThat(s.createIfAbsent(path, bytes("node-1"))).isTrue();
            assertThat(s.createIfAbsent(path, bytes("node-2"))).isFalse();
            assertThat(new String(s.get(path, 100, false).content(), StandardCharsets.UTF_8))
                    .isEqualTo("node-1");
        }
    }
}
