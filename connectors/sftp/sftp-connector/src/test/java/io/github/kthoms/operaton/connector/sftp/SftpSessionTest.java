/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.sftp.SftpResults.Entry;
import io.github.kthoms.operaton.connector.sftp.SftpResults.EntryType;
import io.github.kthoms.operaton.connector.sftp.SftpResults.ListResult;
import io.github.kthoms.operaton.connector.sftp.SftpSession.ListOptions;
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

/** The file operations against a real OpenSSH server. */
class SftpSessionTest {

    static SftpServer server;

    @BeforeAll
    static void connect() {
        SftpContainerSupport.ensureStarted();
        SftpServerConfig config = SftpContainerSupport.demo();
        config.setMaxDownloadBytes(64L * 1024 * 1024);
        config.setOperationTimeout(java.time.Duration.ofMinutes(3));
        server = new SftpServer("demo", config);
    }

    @AfterAll
    static void close() {
        server.close();
    }

    private static String dir() {
        return "/data/" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static List<String> names(SftpSession s, String dir) {
        return s.list(dir, new ListOptions(e -> true, 1, EnumSet.allOf(EntryType.class), 1000)).entries().stream()
                .map(Entry::name)
                .toList();
    }

    @Test
    void atomicUploadLeavesOnlyTheFinalFileAndCanBeRead() {
        String dir = dir();
        try (SftpSession s = server.open()) {
            var result = s.put(dir + "/orders.csv", bytes("id;qty\n1;2\n"), true, true, true, null);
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
        try (SftpSession writer = server.open();
                SftpSession reader = server.open()) {
            writer.mkdir(dir, true, null);
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<?> upload = pool.submit(() -> writer.put(dir + "/big.bin", content, false, true, true, null));
                while (!upload.isDone()) {
                    for (Entry e : reader.list(dir, ListOptions.filesIn(10)).entries()) {
                        if (e.name().equals("big.bin")) {
                            assertThat(e.size()).isEqualTo(content.length);
                        } else {
                            assertThat(e.name()).endsWith(SftpSession.TEMP_SUFFIX);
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
        try (SftpSession s = server.open()) {
            assertThat(s.put(dir + "/a.txt", bytes("x"), true, false, true, null)
                            .atomic())
                    .isFalse();
            assertThat(names(s, dir)).containsExactly("a.txt");
        }
    }

    @Test
    void overwriteOffKeepsTheExistingFile() {
        String dir = dir();
        try (SftpSession s = server.open()) {
            s.put(dir + "/a.txt", bytes("one"), true, true, true, null);
            assertThatThrownBy(() -> s.put(dir + "/a.txt", bytes("two"), false, true, false, null))
                    .hasMessageContaining("already exists");
            assertThatThrownBy(() -> s.put(dir + "/a.txt", bytes("two"), false, false, false, null))
                    .hasMessageContaining("already exists");
            assertThat(new String(s.get(dir + "/a.txt", 100, false).content())).isEqualTo("one");
            s.put(dir + "/a.txt", bytes("three"), false, true, true, null);
            assertThat(new String(s.get(dir + "/a.txt", 100, false).content())).isEqualTo("three");
            assertThat(names(s, dir)).containsExactly("a.txt");
        }
    }

    @Test
    void missingParentFailsWithoutCreateParents() {
        try (SftpSession s = server.open()) {
            assertThatThrownBy(() -> s.put(dir() + "/sub/a.txt", bytes("x"), false, true, true, null))
                    .isInstanceOf(SftpConnectorException.class)
                    .hasMessageContaining("no such file");
        }
    }

    @Test
    void permissionsAreSetBeforeTheFileBecomesVisible() {
        String dir = dir();
        try (SftpSession s = server.open()) {
            s.put(dir + "/secret.txt", bytes("x"), true, true, true, 0640);
            assertThat(s.stat(dir + "/secret.txt").permissions()).isEqualTo("640");
            s.put(dir + "/plain.txt", bytes("x"), true, false, true, 0600);
            assertThat(s.stat(dir + "/plain.txt").permissions()).isEqualTo("600");
        }
    }

    @Test
    void aFailedAtomicUploadRemovesItsTempFile() {
        String dir = dir();
        try (SftpSession s = server.open()) {
            s.mkdir(dir + "/target/child", true, null);
            // the target is a non-empty directory: the final rename fails
            assertThatThrownBy(() -> s.put(dir + "/target", bytes("x"), false, true, true, null))
                    .isInstanceOf(SftpConnectorException.class);
            assertThat(names(s, dir)).containsExactly("target");
        }
    }

    @Test
    void largeFileRoundTripsIntact() throws Exception {
        String dir = dir();
        byte[] content = new byte[32 * 1024 * 1024];
        new Random(42).nextBytes(content);
        try (SftpSession s = server.open()) {
            s.put(dir + "/large.bin", content, true, true, true, null);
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
        try (SftpSession s = server.open()) {
            s.put(dir + "/two-kib.bin", new byte[2048], true, true, true, null);
            assertThatThrownBy(() -> s.get(dir + "/two-kib.bin", 1024, false))
                    .isInstanceOf(SftpFileTooLargeException.class)
                    .hasMessageContaining("download limit of 1024");
            assertThat(s.get(dir + "/two-kib.bin", 2048, false).content()).hasSize(2048);
            assertThat(s.exists(dir + "/two-kib.bin")).isTrue();
        }
        SftpServerConfig small = SftpContainerSupport.demo();
        small.setMaxDownloadBytes(1024);
        try (SftpServer limited = new SftpServer("small", small);
                SftpSession s = limited.open()) {
            // a call can lower the server limit but never raise it
            assertThatThrownBy(() -> s.get(dir + "/two-kib.bin", Long.MAX_VALUE, false))
                    .isInstanceOf(SftpFileTooLargeException.class);
        }
    }

    @Test
    void theLargestConfigurableLimitStillReadsTheFileInsteadOfAnEmptyOne() {
        String dir = dir();
        SftpServerConfig widest = SftpContainerSupport.demo();
        widest.setMaxDownloadBytes(SftpServerConfig.MAX_DOWNLOAD_BYTES_CEILING);
        try (SftpServer wide = new SftpServer("widest", widest);
                SftpSession s = wide.open()) {
            s.put(dir + "/small.txt", bytes("content"), true, true, true, null);
            assertThat(s.get(dir + "/small.txt", Long.MAX_VALUE, false).content())
                    .isEqualTo(bytes("content"));
        }
    }

    @Test
    void deleteAfterDownloadRemovesTheFileOnlyAfterReadingIt() {
        String dir = dir();
        try (SftpSession s = server.open()) {
            s.put(dir + "/once.txt", bytes("payload"), true, true, true, null);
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
        try (SftpSession s = server.open()) {
            for (String f : List.of("a.csv", "b.csv", "c.txt", "sub/d.csv", "sub/deep/e.csv")) {
                s.put(dir + "/" + f, bytes(f), true, true, true, null);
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
        try (SftpSession s = server.open()) {
            s.put(dir + "/a.txt", bytes("a"), true, true, true, null);
            s.put(dir + "/b.txt", bytes("b"), true, true, true, null);
            s.move(dir + "/a.txt", dir + "/moved/a.txt", true, false);
            assertThat(s.exists(dir + "/a.txt")).isFalse();
            assertThatThrownBy(() -> s.move(dir + "/b.txt", dir + "/moved/a.txt", false, false))
                    .hasMessageContaining("already exists");
            assertThat(s.exists(dir + "/b.txt")).isTrue();
            s.move(dir + "/b.txt", dir + "/moved/a.txt", false, true);
            assertThat(new String(s.get(dir + "/moved/a.txt", 10, false).content()))
                    .isEqualTo("b");
            assertThatThrownBy(() -> s.move(dir + "/nope", dir + "/x", false, false))
                    .isInstanceOf(SftpConnectorException.class);
        }
    }

    @Test
    void deleteHandlesFilesDirectoriesAndMissingPaths() {
        String dir = dir();
        try (SftpSession s = server.open()) {
            s.put(dir + "/tree/a/b.txt", bytes("b"), true, true, true, null);
            assertThatThrownBy(() -> s.delete(dir + "/tree", false, false)).isInstanceOf(SftpConnectorException.class);
            assertThat(s.delete(dir + "/tree/a/b.txt", false, false)).isTrue();
            s.put(dir + "/tree/a/c.txt", bytes("c"), false, true, true, null);
            assertThat(s.delete(dir + "/tree", true, false)).isTrue();
            assertThat(s.exists(dir + "/tree")).isFalse();
            assertThat(s.delete(dir + "/tree", true, true)).isFalse();
            assertThatThrownBy(() -> s.delete(dir + "/tree", true, false)).hasMessageContaining("no such file");
        }
    }

    @Test
    void mkdirIsIdempotentAndRefusesAFile() {
        String dir = dir();
        try (SftpSession s = server.open()) {
            assertThat(s.mkdir(dir + "/a/b/c", true, 0750)).isTrue();
            assertThat(s.stat(dir + "/a/b/c").permissions()).isEqualTo("750");
            assertThat(s.mkdir(dir + "/a/b/c", true, null)).isFalse();
            assertThat(s.mkdir(dir + "/a/b/c", false, null)).isFalse();
            assertThatThrownBy(() -> s.mkdir(dir + "/x/y", false, null)).isInstanceOf(SftpConnectorException.class);
            s.put(dir + "/file", bytes("x"), false, true, true, null);
            assertThatThrownBy(() -> s.mkdir(dir + "/file", true, null)).isInstanceOf(SftpConnectorException.class);
        }
    }

    @Test
    void namesWithSpacesAndUnicodeSurvive() {
        String dir = dir();
        try (SftpSession s = server.open()) {
            String path = dir + "/Bestellung März (final) #1.csv";
            s.put(path, bytes("ü"), true, true, true, null);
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
                    try (SftpSession s = server.open()) {
                        s.put(dir + "/f" + n + ".txt", bytes("v" + n), true, true, true, null);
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
}
