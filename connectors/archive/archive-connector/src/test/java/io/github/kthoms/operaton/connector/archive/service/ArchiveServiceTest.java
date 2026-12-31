/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

import static io.github.kthoms.operaton.connector.archive.Fixtures.manyFiles;
import static io.github.kthoms.operaton.connector.archive.Fixtures.random;
import static io.github.kthoms.operaton.connector.archive.Fixtures.text;
import static io.github.kthoms.operaton.connector.archive.Fixtures.zeros;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.archive.Fixtures;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Reading and writing every format, and every refusal, on the service with real archives. */
class ArchiveServiceTest {

    private final ArchiveService service = new ArchiveService(ArchiveSettings.defaults());

    @AfterEach
    void close() {
        service.close();
    }

    private static ArchiveService with(
            long maxArchiveBytes, int maxEntries, long maxEntryBytes, long maxTotalBytes, int maxRatio) {
        return new ArchiveService(
                new ArchiveSettings(maxArchiveBytes, maxEntries, maxEntryBytes, maxTotalBytes, maxRatio, 30_000, 4));
    }

    @ParameterizedTest
    @EnumSource(
            value = ArchiveFormat.class,
            names = {"ZIP", "TAR", "TAR_GZ"})
    void aCreatedArchiveIsDetectedListedAndExtractedWithTheSameContent(ArchiveFormat format) {
        byte[] invoice = random(200_000, 1);
        List<NamedContent> files = List.of(
                new NamedContent("invoice.pdf", invoice),
                new NamedContent("./docs//terms.txt", text("Terms and conditions")),
                new NamedContent("docs/Übersicht.txt", text("ä ö ü")));

        CreatedArchive created = service.create(format, files);
        assertThat(created.entryCount()).isEqualTo(3);

        Listing listing = service.list(created.bytes(), null, "data");
        assertThat(listing.format()).isEqualTo(format);
        assertThat(listing.entries())
                .extracting(ArchiveEntry::name, ArchiveEntry::directory, ArchiveEntry::size)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("invoice.pdf", false, 200_000L),
                        org.assertj.core.groups.Tuple.tuple("docs/terms.txt", false, 20L),
                        org.assertj.core.groups.Tuple.tuple("docs/Übersicht.txt", false, 8L));
        assertThat(listing.entries())
                .allSatisfy(entry -> assertThat(entry.lastModified()).isNotNull());
        assertThat(listing.files()).isEmpty();
        assertThat(listing.totalSize()).isEqualTo(200_028L);
        assertThat(listing.fileCount()).isEqualTo(3);

        Listing extracted = service.extract(created.bytes(), format, "data");
        assertThat(extracted.files()).hasSize(3);
        assertThat(extracted.files().get(0).content()).isEqualTo(invoice);
        assertThat(extracted.files().get(1).content()).isEqualTo(text("Terms and conditions"));
        assertThat(extracted.files().get(2).content()).isEqualTo(text("ä ö ü"));
    }

    @Test
    void gzipRoundTripKeepsTheFileNameInTheHeader() {
        CreatedArchive created =
                service.create(ArchiveFormat.GZIP, List.of(new NamedContent("reports/q4.csv", text("a;b\n1;2\n"))));

        Listing listing = service.extract(created.bytes(), null, "fallback");

        assertThat(listing.format()).isEqualTo(ArchiveFormat.GZIP);
        assertThat(listing.files()).singleElement().satisfies(file -> {
            assertThat(file.entry().name()).isEqualTo("q4.csv");
            assertThat(file.content()).isEqualTo(text("a;b\n1;2\n"));
        });
    }

    @Test
    void aGzipFileWithoutANameTakesTheFallbackNameAndANameThatIsNoLatin1IsLeftOut() {
        Listing unnamed = service.extract(Fixtures.gzip(null, text("x")), ArchiveFormat.GZIP, "upload.csv");
        assertThat(unnamed.entries()).extracting(ArchiveEntry::name).containsExactly("upload.csv");

        CreatedArchive created =
                service.create(ArchiveFormat.GZIP, List.of(new NamedContent("报告.txt", text("report"))));
        Listing listing = service.extract(created.bytes(), null, "fallback.txt");
        assertThat(listing.entries()).extracting(ArchiveEntry::name).containsExactly("fallback.txt");
    }

    @Test
    void aGzipHeaderNameIsCheckedLikeAnyEntryPath() {
        assertThatThrownBy(() -> service.extract(Fixtures.gzip("../evil.sh", text("x")), null, "data"))
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessage("Entry 1 has a path with a '..' segment: parent-directory segments are refused (zip slip)");
    }

    @Test
    void directoriesAreListedTheRootDirectoryIsNot() {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("./", new byte[0]);
        entries.put("docs/", new byte[0]);
        entries.put("docs/a.txt", text("a"));
        Listing listing = service.extract(Fixtures.zip(entries), null, "data");

        assertThat(listing.entries())
                .extracting(ArchiveEntry::name, ArchiveEntry::directory)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("docs", true),
                        org.assertj.core.groups.Tuple.tuple("docs/a.txt", false));
        assertThat(listing.files()).extracting(f -> f.entry().name()).containsExactly("docs/a.txt");
        assertThat(listing.fileCount()).isEqualTo(1);
    }

    @Test
    void anEmptyZipHasNoEntries() {
        Listing listing = service.list(Fixtures.zip(Map.of()), null, "data");
        assertThat(listing.entries()).isEmpty();
        assertThat(listing.totalSize()).isZero();
    }

    @Test
    void anUnknownSignatureFailsWithoutAFormatAndGarbageFailsWithAFormat() {
        assertThatThrownBy(() -> service.list(text("just some text, no archive at all"), null, "data"))
                .hasMessage(
                        "The archive format cannot be detected (no ZIP, gzip or POSIX tar signature): pass 'format'");
        assertThatThrownBy(() -> service.list(random(4096, 9), ArchiveFormat.TAR_GZ, "data"))
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessageStartingWith("The archive cannot be read as TAR_GZ (")
                .hasCauseInstanceOf(ArchiveConnectorException.LibraryFailure.class);
    }

    @Test
    void aTruncatedArchiveFailsAndTheCauseKeepsNoLibraryMessage() {
        byte[] zip = Fixtures.zip("a.txt", random(50_000, 3));
        byte[] truncated = java.util.Arrays.copyOf(zip, zip.length / 2);

        assertThatThrownBy(() -> service.extract(truncated, ArchiveFormat.ZIP, "data"))
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessage("The ZIP archive has no end of central directory record (truncated or not a ZIP archive)");
        byte[] tarGz = Fixtures.tarGz(Map.of("a.txt", random(50_000, 3)));
        byte[] truncatedTarGz = java.util.Arrays.copyOf(tarGz, tarGz.length / 2);
        assertThatThrownBy(() -> service.extract(truncatedTarGz, ArchiveFormat.TAR_GZ, "data"))
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessageStartingWith("The archive cannot be read as TAR_GZ (")
                .satisfies(e -> {
                    assertThat(e.getCause()).isInstanceOf(ArchiveConnectorException.LibraryFailure.class);
                    assertThat(e.getCause().getCause()).isNull();
                    assertThat(e.getCause().getMessage()).startsWith("java.").doesNotContain("a.txt");
                });
    }

    // ---- zip slip, links, special files, encryption

    @Test
    void zipSlipIsRefusedInZipAndTar() {
        assertThatThrownBy(() -> service.extract(Fixtures.zip("../../evil.sh", text("x")), null, "data"))
                .hasMessage(
                        "Entry 1 (central directory) has a path with a '..' segment: parent-directory segments are refused (zip slip)");
        assertThatThrownBy(() -> service.extract(Fixtures.zip("/etc/cron.d/evil", text("x")), null, "data"))
                .hasMessage("Entry 1 (central directory) has an absolute path: absolute paths are refused (zip slip)");
        Map<String, byte[]> tar = new LinkedHashMap<>();
        tar.put("ok.txt", text("fine"));
        tar.put("/etc/passwd", text("x"));
        assertThatThrownBy(() -> service.extract(Fixtures.tar(tar), null, "data"))
                .hasMessage("Entry 2 has an absolute path: absolute paths are refused (zip slip)");
        assertThatThrownBy(() -> service.list(Fixtures.tarGz(Map.of("a/../../evil", text("x"))), null, "data"))
                .hasMessage("Entry 1 has a path with a '..' segment: parent-directory segments are refused (zip slip)");
    }

    @Test
    void creatingAnArchiveRefusesTheSamePaths() {
        assertThatThrownBy(() -> service.create(ArchiveFormat.ZIP, List.of(new NamedContent("../evil", text("x")))))
                .hasMessage("File 1 has a path with a '..' segment: parent-directory segments are refused (zip slip)");
        assertThatThrownBy(() -> service.create(
                        ArchiveFormat.TAR,
                        List.of(new NamedContent("a.txt", text("1")), new NamedContent("./a.txt", text("2")))))
                .hasMessage("File 2 has the same path as an earlier entry (compared ignoring case and"
                        + " Unicode normalization): duplicate paths are refused");
    }

    @Test
    void duplicateEntriesInAnArchiveAreRefused() {
        Map<String, byte[]> tar = new LinkedHashMap<>();
        tar.put("a.txt", text("1"));
        tar.put("./a.txt", text("2"));
        assertThatThrownBy(() -> service.extract(Fixtures.tar(tar), null, "data"))
                .hasMessage("Entry 2 has the same path as an earlier entry (compared ignoring case and"
                        + " Unicode normalization): duplicate paths are refused");
    }

    @Test
    void symbolicLinksHardLinksAndSpecialFilesAreRefused() {
        assertThatThrownBy(() -> service.extract(Fixtures.zipWithSymlink("link", "/etc/passwd"), null, "data"))
                .hasMessage("Entry 1 is a symbolic link: links are refused");
        assertThatThrownBy(() ->
                        service.extract(Fixtures.tarWithSpecialEntry("link", TarConstants.LF_SYMLINK), null, "data"))
                .hasMessage("Entry 1 is a symbolic link: links are refused");
        assertThatThrownBy(() -> service.list(Fixtures.tarWithSpecialEntry("hard", TarConstants.LF_LINK), null, "data"))
                .hasMessage("Entry 1 is a hard link: links are refused");
        assertThatThrownBy(() -> service.list(Fixtures.tarWithSpecialEntry("dev", TarConstants.LF_CHR), null, "data"))
                .hasMessage("Entry 1 is a device, FIFO or other special file: only files and directories are accepted");
        assertThatThrownBy(() -> service.list(Fixtures.tarWithSpecialEntry("fifo", TarConstants.LF_FIFO), null, "data"))
                .hasMessage("Entry 1 is a device, FIFO or other special file: only files and directories are accepted");
    }

    @Test
    void encryptedZipEntriesAreRefusedBeforeTheirDataIsRead() {
        assertThatThrownBy(() -> service.extract(Fixtures.zipWithEncryptionFlag(), null, "data"))
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessage("Entry 1 is encrypted: encrypted archives are refused");
    }

    // ---- security review: tar header bombs, central directory consistency, memory

    @Test
    void aPaxHeaderBombInATarGzIsRefusedBeforeItIsExpanded() {
        byte[] bomb = Fixtures.tarGzWithPaxHeader(8 * 1024 * 1024);
        assertThat(bomb.length).isLessThan(100_000);
        assertThatThrownBy(() -> service.list(bomb, null, "data"))
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessage("Entry 1 has more than 1048576 bytes of tar header records (PAX or GNU long name): refused"
                        + " as a possible decompression bomb");
    }

    @Test
    void aLongNameBombInATarGzIsRefusedBeforeItIsExpanded() {
        byte[] bomb = Fixtures.tarGzWithLongName(8 * 1024 * 1024);
        assertThat(bomb.length).isLessThan(100_000);
        assertThatThrownBy(() -> service.extract(bomb, ArchiveFormat.TAR_GZ, "data"))
                .hasMessage("Entry 1 has more than 1048576 bytes of tar header records (PAX or GNU long name): refused"
                        + " as a possible decompression bomb");
    }

    @Test
    void tarHeaderRecordsCountAgainstMaxTotalSizeBeyondTheirAllowance() {
        // 100 KiB of PAX header: below the per-entry cap, above max-total-size plus the header allowance
        try (ArchiveService limited = with(1_000_000, 10, 1000, 1000, 100)) {
            assertThatThrownBy(() -> limited.list(Fixtures.tarGzWithPaxHeader(100 * 1024), null, "data"))
                    .hasMessage("The archive expands to more than 1000 bytes (max-total-size)");
        }
        // a PAX header within the allowance is accepted
        try (ArchiveService limited = with(1_000_000, 10, 1000, 1000, 100)) {
            Listing listing = limited.extract(Fixtures.tarGzWithPaxHeader(1000), null, "data");
            assertThat(listing.files())
                    .singleElement()
                    .satisfies(f -> assertThat(f.content()).isEqualTo(text("small")));
        }
    }

    @Test
    void aCentralDirectoryNameIsCheckedAndComparedWithTheLocalHeader() {
        assertThatThrownBy(() -> service.extract(
                        Fixtures.zipWithPatchedCentralDirectory("safe.txt", "../x.txt", null, null), null, "data"))
                .hasMessage("Entry 1 (central directory) has a path with a '..' segment: parent-directory segments are"
                        + " refused (zip slip)");
        assertThatThrownBy(() -> service.extract(
                        Fixtures.zipWithPatchedCentralDirectory("safe.txt", "else.txt", null, null), null, "data"))
                .hasMessage("Entry 1 differs between its local header and the central directory (name or compression"
                        + " method): such archives are refused");
        assertThatThrownBy(() ->
                        service.list(Fixtures.zipWithPatchedCentralDirectory("safe.txt", null, 0, null), null, "data"))
                .hasMessage("Entry 1 differs between its local header and the central directory (name or compression"
                        + " method): such archives are refused");
        assertThatThrownBy(() ->
                        service.list(Fixtures.zipWithPatchedCentralDirectory("safe.txt", null, null, 5L), null, "data"))
                .hasMessage("Entry 1 differs between its local header and the central directory (size): such archives"
                        + " are refused");
        // the unpatched archive is accepted
        assertThat(service.extract(Fixtures.zipWithPatchedCentralDirectory("safe.txt", null, null, null), null, "data")
                        .files())
                .singleElement()
                .satisfies(f -> assertThat(f.content()).isEqualTo(text("safe content")));
    }

    @Test
    void aCentralDirectoryCrcThatDiffersFromTheEntryIsRefused() {
        byte[] good = Fixtures.zip("safe.txt", text("safe content"));
        // the unpatched archive is accepted (the fixture's real CRC is read back from the archive)
        assertThat(service.list(good, null, "data").entries()).hasSize(1);
        for (long crc : new long[] {0L, 1L, 0xffffffffL}) {
            byte[] patched = Fixtures.zipWithPatchedCentralCrc(crc);
            assertThatThrownBy(() -> service.list(patched, null, "data"))
                    .hasMessage("Entry 1 differs between its local header and the central directory (CRC-32): such"
                            + " archives are refused");
            assertThatThrownBy(() -> service.extract(patched, null, "data"))
                    .hasMessage("Entry 1 differs between its local header and the central directory (CRC-32): such"
                            + " archives are refused");
        }
    }

    @Test
    void aFalseCentralDirectorySizeIsRefusedAndBoundsTheBuffer() {
        try (ArchiveService limited = with(1_000_000, 10, 1000, 2000, 100)) {
            assertThatThrownBy(() -> limited.extract(
                            Fixtures.zipWithPatchedCentralDirectory("safe.txt", null, null, 0x7ffffff0L), null, "data"))
                    .hasMessage("Entry 1 differs between its local header and the central directory (size): such"
                            + " archives are refused");
        }
        assertThat(ArchiveReader.initialCapacity(-1, 1000, 1000)).isEqualTo(8192);
        assertThat(ArchiveReader.initialCapacity(0, 1000, 1000)).isZero();
        assertThat(ArchiveReader.initialCapacity(500, 1000, 1000)).isEqualTo(500);
        assertThat(ArchiveReader.initialCapacity(0x7ffffff0L, 1000, 5000)).isEqualTo(1000);
        assertThat(ArchiveReader.initialCapacity(0x7ffffff0L, 5000, 300)).isEqualTo(300);
        assertThat(ArchiveReader.initialCapacity(10, 5000, -7)).isZero();
        assertThat(ArchiveReader.initialCapacity(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE))
                .isEqualTo(Integer.MAX_VALUE - 8);
    }

    @Test
    void aStoredEntryWithADataDescriptorIsRefused() {
        assertThatThrownBy(() -> service.list(Fixtures.zipStoredWithDataDescriptorFlag(), null, "data"))
                .hasMessage("Entry 1 is stored uncompressed with a data descriptor: such entries are refused (their end"
                        + " can only be guessed)");
    }

    @Test
    void aZip64OffsetThatOverflowsIsAnInconsistentArchive() {
        assertThatThrownBy(() -> service.list(Fixtures.zip64WithOverflowingOffset(), ArchiveFormat.ZIP, "data"))
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessage("The ZIP archive's central directory is inconsistent with its end record or its entries");
    }

    @Test
    void entriesThatCollideOnACaseInsensitiveFileSystemAreRefused() {
        Map<String, byte[]> tar = new LinkedHashMap<>();
        tar.put("Report.txt", text("1"));
        tar.put("report.TXT", text("2"));
        assertThatThrownBy(() -> service.extract(Fixtures.tar(tar), null, "data"))
                .hasMessageStartingWith("Entry 2 has the same path as an earlier entry (compared ignoring case");
    }

    @Test
    void anEntryHiddenFromTheCentralDirectoryIsRefused() {
        assertThatThrownBy(() -> service.extract(Fixtures.zipWithHiddenEntry(), null, "data"))
                .hasMessage("The ZIP archive's central directory is inconsistent with its end record or its entries");
        assertThatThrownBy(() -> service.list(Fixtures.zipWithPrefix(), null, "data"))
                .hasMessage("The ZIP archive's central directory is inconsistent with its end record or its entries");
        assertThatThrownBy(() -> service.list(new byte[] {'P', 'K', 3, 4, 0, 0}, null, "data"))
                .hasMessage("The ZIP archive has no end of central directory record (truncated or not a ZIP archive)");
    }

    @Test
    void maxEntriesIsCheckedOnTheCentralDirectoryBeforeAnyEntryIsExpanded() {
        try (ArchiveService limited = with(1_000_000, 5, 1000, 100_000, 100)) {
            // the first entry alone would break max-entry-size: the count fails first
            Map<String, byte[]> files = new LinkedHashMap<>();
            files.put("big.bin", random(5000, 1));
            files.putAll(manyFiles(5));
            assertThatThrownBy(() -> limited.list(Fixtures.zip(files), null, "data"))
                    .hasMessage("The archive has more than 5 entries (max-entries)");
        }
    }

    @Test
    void anUnsupportedCompressionMethodIsRefusedByName() {
        // 99: the AES method marker, without the encryption flag
        assertThatThrownBy(() -> service.extract(Fixtures.zipWithMethod(99), null, "data"))
                .hasMessage("Entry 1 uses the unsupported compression method AES_ENCRYPTED");
    }

    // ---- limits: boundary, one over

    @Test
    void maxArchiveSizeIsTheLargestAcceptedArchive() {
        byte[] zip = Fixtures.zip("a.txt", text("a"));
        try (ArchiveService exact = with(zip.length, 10, 1000, 1000, 100);
                ArchiveService below = with(zip.length - 1, 10, 1000, 1000, 100)) {
            assertThat(exact.list(zip, null, "data").entries()).hasSize(1);
            assertThatThrownBy(() -> below.list(zip, null, "data"))
                    .hasMessage("The archive is %d bytes, more than the limit of %d (max-archive-size)"
                            .formatted(zip.length, zip.length - 1));
        }
    }

    @ParameterizedTest
    @EnumSource(ArchiveFormat.class)
    void maxArchiveSizeBoundsTheCreatedArchiveToo(ArchiveFormat format) {
        List<NamedContent> files = List.of(new NamedContent("a.txt", random(500, 7)));
        int size = service.create(format, files).bytes().length;
        try (ArchiveService exact = with(size, 10, 1000, 1000, 100);
                ArchiveService below = with(size - 1, 10, 1000, 1000, 100)) {
            assertThat(exact.create(format, files).bytes()).hasSize(size);
            assertThatThrownBy(() -> below.create(format, files))
                    .isInstanceOf(ArchiveConnectorException.class)
                    .hasMessage("The created archive is more than the limit of %d bytes (max-archive-size)"
                            .formatted(size - 1));
            // the size does not vary between calls (the entry times are whole seconds)
            for (int i = 0; i < 5; i++) {
                assertThat(exact.create(format, files).bytes()).hasSize(size);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = ArchiveFormat.class,
            names = {"ZIP", "TAR", "TAR_GZ"})
    void maxEntriesIsTheLargestEntryCount(ArchiveFormat format) {
        try (ArchiveService limited = with(1_000_000, 5, 1000, 100_000, 100)) {
            byte[] five = service.create(format, named(manyFiles(5))).bytes();
            byte[] six = service.create(format, named(manyFiles(6))).bytes();
            assertThat(limited.extract(five, null, "data").files()).hasSize(5);
            assertThatThrownBy(() -> limited.extract(six, null, "data"))
                    .hasMessage("The archive has more than 5 entries (max-entries)");
            assertThatThrownBy(() -> limited.create(format, named(manyFiles(6))))
                    .hasMessage("Creating an archive of 6 files is more than the limit of 5 (max-entries)");
        }
    }

    @Test
    void maxEntrySizeCountsTheExpandedBytesNotTheHeader() {
        try (ArchiveService limited = with(1_000_000, 10, 1000, 100_000, 1000)) {
            assertThat(limited.extract(Fixtures.zip("a.bin", random(1000, 1)), null, "data")
                            .files())
                    .hasSize(1);
            assertThatThrownBy(() -> limited.extract(Fixtures.zip("a.bin", random(1001, 1)), null, "data"))
                    .hasMessage("Entry 1 expands to more than 1000 bytes (max-entry-size)");
            assertThatThrownBy(() -> limited.create(ArchiveFormat.ZIP, List.of(new NamedContent("a", random(1001, 1)))))
                    .hasMessage("File 1 is 1001 bytes, more than the limit of 1000 (max-entry-size)");
        }
    }

    @Test
    void maxTotalSizeBoundsAllEntriesTogether() {
        Map<String, byte[]> twoOfThousand = new LinkedHashMap<>();
        twoOfThousand.put("a.bin", random(1000, 1));
        twoOfThousand.put("b.bin", random(1000, 2));
        try (ArchiveService exact = with(1_000_000, 10, 1000, 2000, 1000);
                ArchiveService below = with(1_000_000, 10, 1000, 1999, 1000)) {
            byte[] tar = Fixtures.tar(twoOfThousand);
            assertThat(exact.extract(tar, null, "data").totalSize()).isEqualTo(2000);
            assertThatThrownBy(() -> below.extract(tar, null, "data"))
                    .hasMessage("The archive expands to more than 1999 bytes (max-total-size)");
            assertThatThrownBy(() -> below.create(ArchiveFormat.TAR, named(twoOfThousand)))
                    .hasMessage("The files total more than 1999 bytes (max-total-size)");
        }
    }

    @Test
    void aZipBombIsRefusedByTheCompressionRatio() {
        // 20 MB of zeros deflate to about 20 KB: a ratio of about 1000
        byte[] bomb = Fixtures.zip("bomb.bin", zeros(20_000_000));
        assertThat(bomb.length).isLessThan(100_000);

        assertThatThrownBy(() -> service.list(bomb, null, "data"))
                .hasMessage("The archive expands to more than 100 times its compressed size (max-compression-ratio):"
                        + " a possible decompression bomb");
    }

    @Test
    void aGzipAndATarGzBombAreRefusedByTheCompressionRatio() {
        assertThatThrownBy(() -> service.extract(Fixtures.gzip("bomb.bin", zeros(20_000_000)), null, "data"))
                .hasMessageContaining("(max-compression-ratio)");
        assertThatThrownBy(() -> service.extract(Fixtures.tarGz(Map.of("bomb.bin", zeros(20_000_000))), null, "data"))
                .hasMessageContaining("(max-compression-ratio)");
    }

    @Test
    void theRatioIsCheckedOnlyAboveOneMebibyteAndAHigherRatioAcceptsTheSameArchive() {
        // 1 MiB of zeros compresses far beyond 100:1 but stays at the threshold: accepted
        byte[] small = Fixtures.zip("blank.bin", zeros((int) ArchiveSettings.RATIO_CHECK_MIN_BYTES));
        assertThat(service.extract(small, null, "data").totalSize()).isEqualTo(ArchiveSettings.RATIO_CHECK_MIN_BYTES);

        byte[] bomb = Fixtures.zip("bomb.bin", zeros(5_000_000));
        try (ArchiveService lenient = with(50_000_000, 10, 50_000_000, 50_000_000, 10_000)) {
            assertThat(lenient.extract(bomb, null, "data").totalSize()).isEqualTo(5_000_000);
        }
    }

    @Test
    void aBombIsStoppedByMaxTotalSizeEvenWithoutARatioLimit() {
        try (ArchiveService noRatio = with(50_000_000, 10, 50_000_000, 2_000_000, Integer.MAX_VALUE)) {
            assertThatThrownBy(() -> noRatio.list(Fixtures.zip("bomb.bin", zeros(20_000_000)), null, "data"))
                    .hasMessage("The archive expands to more than 2000000 bytes (max-total-size)");
        }
    }

    @Test
    void gzipCompressesExactlyOneFileAndCreatingNeedsAFile() {
        assertThatThrownBy(() -> service.create(ArchiveFormat.GZIP, named(manyFiles(2))))
                .hasMessage("GZIP compresses exactly one file, got 2: use TAR_GZ for several");
        assertThatThrownBy(() -> service.create(ArchiveFormat.ZIP, List.of()))
                .hasMessage("Creating an archive needs at least one file");
    }

    @Test
    void invalidSettingsNameTheProperty() {
        assertThatThrownBy(() -> new ArchiveSettings(0, 1, 1, 1, 1, 1, 1))
                .hasMessage("max-archive-size of the archive connector must be at least 1, got 0");
        assertThatThrownBy(() -> new ArchiveSettings(1, 1, 1, 1, 0, 1, 1))
                .hasMessage("max-compression-ratio of the archive connector must be at least 1, got 0");
        assertThatThrownBy(() -> new ArchiveSettings(1, 1, 1, 1, 1, -5, 1))
                .hasMessage("parse-timeout of the archive connector must be at least 1, got -5");
    }

    @Test
    void maxConcurrentParsesIsBoundedTo1000AndTheLargestValueStillCloses() {
        try (ArchiveService largest =
                new ArchiveService(new ArchiveSettings(1000, 10, 1000, 1000, 100, 30_000, 1000))) {
            assertThat(largest.availableSlots()).isEqualTo(1000);
            assertThat(largest.list(Fixtures.zip("a.txt", text("a")), null, "data")
                            .fileCount())
                    .isEqualTo(1);
            largest.close();
            assertThatThrownBy(() -> largest.list(Fixtures.zip("a.txt", text("a")), null, "data"))
                    .hasMessage("The archive service is closed");
        }
        assertThatThrownBy(() -> new ArchiveSettings(1, 1, 1, 1, 1, 1, 1001))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("max-concurrent-parses of the archive connector must be at most 1000, got 1001");
        assertThatThrownBy(() -> new ArchiveSettings(1, 1, 1, 1, 1, 1, Integer.MAX_VALUE))
                .hasMessage("max-concurrent-parses of the archive connector must be at most 1000, got "
                        + Integer.MAX_VALUE);
    }

    @Test
    void theLargestLimitsDoNotOverflow() {
        try (ArchiveService unbounded = new ArchiveService(new ArchiveSettings(
                Long.MAX_VALUE,
                Integer.MAX_VALUE,
                Long.MAX_VALUE,
                Long.MAX_VALUE,
                Integer.MAX_VALUE,
                Long.MAX_VALUE,
                1))) {
            byte[] zip = Fixtures.zip("blank.txt", zeros(3 * 1024 * 1024));
            Listing listing = unbounded.extract(zip, null, "data");
            assertThat(listing.totalSize()).isEqualTo(3L * 1024 * 1024);
            assertThat(unbounded
                            .create(ArchiveFormat.TAR, List.of(new NamedContent("a", text("a"))))
                            .entryCount())
                    .isEqualTo(1);
        }
    }

    @Test
    void aClosedServiceRefusesEveryOperation() {
        byte[] zip = Fixtures.zip("a.txt", text("a"));
        service.close();
        service.close();
        assertThatThrownBy(() -> service.list(zip, null, "data")).hasMessage("The archive service is closed");
        assertThatThrownBy(() -> service.extract(zip, null, "data")).hasMessage("The archive service is closed");
        assertThatThrownBy(() -> service.create(ArchiveFormat.ZIP, List.of(new NamedContent("a", text("a")))))
                .hasMessage("The archive service is closed");
    }

    static List<NamedContent> named(Map<String, byte[]> files) {
        return files.entrySet().stream()
                .map(entry -> new NamedContent(entry.getKey(), entry.getValue()))
                .toList();
    }

    @Test
    void aSecondArchiveHiddenBehindTheFirstEndRecordIsRefused() {
        assertThatThrownBy(() -> service.extract(Fixtures.zipSmuggled(), null, "data"))
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessageContaining("inconsistent");
        assertThatThrownBy(() -> service.list(Fixtures.zipSmuggled(), null, "data"))
                .isInstanceOf(ArchiveConnectorException.class);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {0, 3, 5, 19})
    void aLinkIsRefusedWhicheverHostMadeTheZip(int host) {
        assertThatThrownBy(() -> service.list(Fixtures.zipWithAttributes("l", host, 0xa1ffL << 16), null, "data"))
                .hasMessage("Entry 1 is a symbolic link: links are refused");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs = {0x1000, 0x2000, 0x6000, 0xc000})
    void aZipDeviceFifoOrSocketIsRefused(long type) {
        assertThatThrownBy(() -> service.list(Fixtures.zipWithAttributes("d", 3, (type | 0x1a4) << 16), null, "data"))
                .hasMessage("Entry 1 is a device, FIFO or other special file: only files and directories are accepted");
    }

    @Test
    void aRegularFileAndADirectoryWithUnixAttributesAreAccepted() {
        assertThat(service.list(Fixtures.zipWithAttributes("f", 3, (0x8000L | 0x1a4) << 16), null, "data")
                        .entries())
                .hasSize(1);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void aValidZip64ArchiveIsListedAndExtracted(boolean seekable) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("a.txt", text("alpha"));
        entries.put("dir/b.bin", random(5000, 7));
        Listing listing = service.extract(Fixtures.zip64(entries, seekable), null, "data");
        assertThat(listing.entries()).extracting(ArchiveEntry::name).containsExactly("a.txt", "dir/b.bin");
        assertThat(listing.files()).hasSize(2);
        assertThat(listing.files().get(0).content()).isEqualTo(text("alpha"));
        assertThat(listing.files().get(1).content()).isEqualTo(random(5000, 7));
        assertThat(service.list(Fixtures.zip64(entries, seekable), null, "data").totalSize())
                .isEqualTo(5005);
    }
}
