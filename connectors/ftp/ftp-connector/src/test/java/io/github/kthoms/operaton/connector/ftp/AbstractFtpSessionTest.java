/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ftp.FtpResults.Entry;
import io.github.kthoms.operaton.connector.ftp.FtpResults.EntryType;
import io.github.kthoms.operaton.connector.ftp.FtpResults.ListResult;
import io.github.kthoms.operaton.connector.ftp.FtpSession.ListOptions;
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
import org.junit.jupiter.api.Test;

/**
 * The file operations against a real FTP server (Apache MINA FtpServer, embedded). The subclasses run them with the
 * metadata commands {@code MLSD}/{@code MLST} and with {@code LIST}, so both ways to read a directory are checked.
 */
abstract class AbstractFtpSessionTest {

    private FtpServer server;

    abstract FtpServerConfig config();

    FtpServer server() {
        if (server == null) {
            FtpServerConfig config = config();
            config.setMaxDownloadBytes(64L * 1024 * 1024);
            config.setOperationTimeout(java.time.Duration.ofMinutes(2));
            server = new FtpServer("demo", config);
        }
        return server;
    }

    @AfterAll
    void close() {
        if (server != null) {
            server.close();
        }
    }

    static String dir() {
        return "/data/" + UUID.randomUUID().toString().substring(0, 8);
    }

    static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static List<String> names(FtpSession s, String dir) {
        return s.list(dir, new ListOptions(e -> true, 1, EnumSet.allOf(EntryType.class), 1000)).entries().stream()
                .map(Entry::name)
                .toList();
    }

    @Test
    void atomicUploadLeavesOnlyTheFinalFileAndCanBeRead() {
        String dir = dir();
        try (FtpSession s = server().open()) {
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
        byte[] content = new byte[4 * 1024 * 1024];
        new Random(1).nextBytes(content);
        try (FtpSession writer = server().open();
                FtpSession reader = server().open()) {
            writer.mkdir(dir, true);
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<?> upload = pool.submit(() -> writer.put(dir + "/big.bin", content, false, true, true));
                while (!upload.isDone()) {
                    for (Entry e : reader.list(dir, ListOptions.filesIn(10)).entries()) {
                        if (e.name().equals("big.bin")) {
                            assertThat(e.size()).isEqualTo(content.length);
                        } else {
                            assertThat(e.name()).endsWith(FtpSession.TEMP_SUFFIX);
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
        try (FtpSession s = server().open()) {
            assertThat(s.put(dir + "/a.txt", bytes("x"), true, false, true).atomic())
                    .isFalse();
            assertThat(names(s, dir)).containsExactly("a.txt");
        }
    }

    @Test
    void overwriteOffKeepsTheExistingFile() {
        String dir = dir();
        try (FtpSession s = server().open()) {
            s.put(dir + "/a.txt", bytes("one"), true, true, true);
            assertThatThrownBy(() -> s.put(dir + "/a.txt", bytes("two"), false, true, false))
                    .hasMessageContaining("already exists");
            assertThatThrownBy(() -> s.put(dir + "/a.txt", bytes("two"), false, false, false))
                    .hasMessageContaining("already exists");
            assertThat(new String(s.get(dir + "/a.txt", 100, false).content())).isEqualTo("one");
            s.put(dir + "/a.txt", bytes("three"), false, true, true);
            assertThat(new String(s.get(dir + "/a.txt", 100, false).content())).isEqualTo("three");
            s.put(dir + "/a.txt", bytes("four"), false, false, true);
            assertThat(new String(s.get(dir + "/a.txt", 100, false).content())).isEqualTo("four");
            assertThat(names(s, dir)).containsExactly("a.txt");
        }
    }

    @Test
    void missingParentFailsWithoutCreateParents() {
        try (FtpSession s = server().open()) {
            assertThatThrownBy(() -> s.put(dir() + "/sub/a.txt", bytes("x"), false, true, true))
                    .isInstanceOf(FtpConnectorException.class)
                    .hasMessageMatching(".*\\(reply 55\\d: .*\\)");
        }
    }

    @Test
    void aFailedAtomicUploadRemovesItsTempFile() {
        String dir = dir();
        try (FtpSession s = server().open()) {
            s.mkdir(dir + "/target/child", true);
            // the target is a non-empty directory: the file cannot take its place
            assertThatThrownBy(() -> s.put(dir + "/target", bytes("x"), false, true, true))
                    .isInstanceOf(FtpConnectorException.class);
            assertThat(names(s, dir)).containsExactly("target");
        }
    }

    @Test
    void largeFileRoundTripsIntact() throws Exception {
        String dir = dir();
        byte[] content = new byte[16 * 1024 * 1024];
        new Random(42).nextBytes(content);
        try (FtpSession s = server().open()) {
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
        try (FtpSession s = server().open()) {
            s.put(dir + "/two-kib.bin", new byte[2048], true, true, true);
            assertThatThrownBy(() -> s.get(dir + "/two-kib.bin", 1024, false))
                    .isInstanceOf(FtpFileTooLargeException.class)
                    .hasMessageContaining("download limit of 1024");
            assertThat(s.get(dir + "/two-kib.bin", 2048, false).content()).hasSize(2048);
            assertThat(s.exists(dir + "/two-kib.bin")).isTrue();
        }
        FtpServerConfig small = config();
        small.setMaxDownloadBytes(1024);
        try (FtpServer limited = new FtpServer("small", small);
                FtpSession s = limited.open()) {
            // a call can lower the server limit but never raise it
            assertThatThrownBy(() -> s.get(dir + "/two-kib.bin", Long.MAX_VALUE, false))
                    .isInstanceOf(FtpFileTooLargeException.class);
        }
    }

    @Test
    void theLargestConfigurableLimitStillReadsTheFileInsteadOfAnEmptyOne() {
        String dir = dir();
        FtpServerConfig widest = config();
        widest.setMaxDownloadBytes(FtpServerConfig.MAX_DOWNLOAD_BYTES_CEILING);
        try (FtpServer wide = new FtpServer("widest", widest);
                FtpSession s = wide.open()) {
            s.put(dir + "/small.txt", bytes("content"), true, true, true);
            assertThat(s.get(dir + "/small.txt", Long.MAX_VALUE, false).content())
                    .isEqualTo(bytes("content"));
        }
    }

    @Test
    void deleteAfterDownloadRemovesTheFileOnlyAfterReadingIt() {
        String dir = dir();
        try (FtpSession s = server().open()) {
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
        try (FtpSession s = server().open()) {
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
        try (FtpSession s = server().open()) {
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
                    .isInstanceOf(FtpConnectorException.class);
        }
    }

    @Test
    void deleteHandlesFilesDirectoriesAndMissingPaths() {
        String dir = dir();
        try (FtpSession s = server().open()) {
            s.put(dir + "/tree/a/b.txt", bytes("b"), true, true, true);
            assertThatThrownBy(() -> s.delete(dir + "/tree", false, false)).isInstanceOf(FtpConnectorException.class);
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
        try (FtpSession s = server().open()) {
            assertThat(s.mkdir(dir + "/a/b/c", true)).isTrue();
            assertThat(s.stat(dir + "/a/b/c").type()).isEqualTo(EntryType.DIRECTORY);
            assertThat(s.mkdir(dir + "/a/b/c", true)).isFalse();
            assertThat(s.mkdir(dir + "/a/b/c", false)).isFalse();
            assertThatThrownBy(() -> s.mkdir(dir + "/x/y", false)).isInstanceOf(FtpConnectorException.class);
            s.put(dir + "/file", bytes("x"), false, true, true);
            assertThatThrownBy(() -> s.mkdir(dir + "/file", true)).isInstanceOf(FtpConnectorException.class);
        }
    }

    @Test
    void namesWithSpacesAndUnicodeSurvive() {
        String dir = dir();
        try (FtpSession s = server().open()) {
            String path = dir + "/Bestellung März (final) #1.csv";
            s.put(path, bytes("ü"), true, true, true);
            assertThat(names(s, dir)).containsExactly("Bestellung März (final) #1.csv");
            assertThat(new String(s.get(path, 10, false).content(), StandardCharsets.UTF_8))
                    .isEqualTo("ü");
        }
    }

    @Test
    void aDirectoryNamedLikeAnOptionIsListedAsADirectory() {
        String dir = dir();
        try (FtpSession s = server().open()) {
            s.put(dir + "/-la/a.txt", bytes("a"), true, true, true);
            assertThat(names(s, dir + "/-la")).containsExactly("a.txt");
            assertThat(s.exists(dir + "/-la/a.txt")).isTrue();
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
                    try (FtpSession s = server().open()) {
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
}
