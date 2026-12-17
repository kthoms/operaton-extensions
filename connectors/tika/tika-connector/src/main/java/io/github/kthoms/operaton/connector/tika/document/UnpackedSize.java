/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.document;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.apache.poi.poifs.crypt.Decryptor;
import org.apache.poi.poifs.crypt.EncryptionInfo;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;

/**
 * The budget of one call for the parts of zip based documents (Office Open XML, OpenDocument) after decompression,
 * shared by the document and every document embedded in it, however deeply: the total number of bytes inflated and
 * the total number of entries. The POI and Tika guards (the compression ratio of an entry, the nesting of the XML) do
 * not bound the absolute size: a bomb just under the ratio, or many entries each under it, inflates to gigabytes in
 * the heap of an XML DOM.
 *
 * <p>As the spreadsheet connector's {@code ScannedZip} does, the archive is read once through its local file headers,
 * every entry is inflated against the budget (sizes are counted from the bytes inflated, never from the sizes the
 * headers declare), two entries of the same name are refused, and the parser is handed <em>the checked entries</em> as
 * a new archive, never the original bytes: what is parsed is what was counted, whatever the central directory of the
 * original says, and an entry that only the central directory lists is not parsed at all. An entry stored uncompressed
 * stays stored and the order is kept, because the format detection of OpenDocument relies on both.
 *
 * <p>A password protected Office Open XML file is an OLE2 container around an encrypted zip: it is decrypted here with
 * POI (the decrypted package is bounded by the same limit) and the parser is handed the checked plain archive.
 * Not thread-safe: one instance per call, used on the parse thread.
 */
final class UnpackedSize {

    private final long limit;
    private long used;
    private int entries;

    UnpackedSize(long limit) {
        this.limit = limit;
    }

    /**
     * Inflates the archive against the budget and packs the entries again.
     *
     * @return an archive of exactly the entries that were counted
     * @throws TikaOperationException when the budget is exceeded, two entries have the same name, or the archive
     *     cannot be read
     */
    byte[] check(byte[] archive) {
        Set<String> names = new HashSet<>();
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(archive));
                ZipOutputStream out = new ZipOutputStream(packed)) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (++entries > TikaService.MAX_ZIP_ENTRIES) {
                    throw new TikaOperationException(
                            "'document' has more than %d zip entries in all (suspected zip bomb)"
                                    .formatted(TikaService.MAX_ZIP_ENTRIES));
                }
                if (!names.add(entry.getName())) {
                    throw new TikaOperationException(
                            "'document' has two zip entries of the same name, which is ambiguous: it was refused");
                }
                ZipEntry copy = new ZipEntry(entry.getName());
                if (entry.getMethod() == ZipEntry.STORED) {
                    byte[] content = inflate(in, buffer);
                    CRC32 crc = new CRC32();
                    crc.update(content);
                    copy.setMethod(ZipEntry.STORED);
                    copy.setSize(content.length);
                    copy.setCompressedSize(content.length);
                    copy.setCrc(crc.getValue());
                    out.putNextEntry(copy);
                    out.write(content);
                } else {
                    out.putNextEntry(copy);
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        spend(read);
                        out.write(buffer, 0, read);
                    }
                }
                out.closeEntry();
            }
        } catch (TikaOperationException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw TikaOperationException.libraryFailure("'document' is not a readable ZIP archive", e);
        }
        return packed.toByteArray();
    }

    private byte[] inflate(InputStream in, byte[] buffer) throws IOException {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        int read;
        while ((read = in.read(buffer)) > 0) {
            spend(read);
            content.write(buffer, 0, read);
        }
        return content.toByteArray();
    }

    /** The bytes of the budget that are left. */
    long remaining() {
        return Math.max(0, limit - used);
    }

    /** Charges bytes read (the document itself, an embedded document) to the budget. */
    void spend(long bytes) {
        used += bytes;
        if (used > limit) {
            throw new TikaOperationException(
                    ("'document' is larger than %d bytes after decompression, with every document inside it: it was"
                                    + " refused as a suspected zip bomb (max-unpacked-size)")
                            .formatted(limit));
        }
    }

    /**
     * Decrypts a password protected Office Open XML file and checks the package inside.
     *
     * @param password the password, or {@code null} to try the default one of read-only protected files
     * @return the checked, plain archive
     * @throws TikaOperationException when the password is missing or wrong, the file cannot be decrypted, or the
     *     package is over the budget
     */
    byte[] decrypt(byte[] container, String password) {
        byte[] decrypted;
        try (POIFSFileSystem fs = new POIFSFileSystem(new ByteArrayInputStream(container))) {
            EncryptionInfo info = new EncryptionInfo(fs);
            Decryptor decryptor = Decryptor.getInstance(info);
            if (!decryptor.verifyPassword(password != null ? password : Decryptor.DEFAULT_PASSWORD)) {
                throw new TikaOperationException(
                        "'document' is encrypted and the 'password' parameter is missing or wrong");
            }
            try (InputStream plain = decryptor.getDataStream(fs)) {
                decrypted = plain.readNBytes((int) Math.min(limit + 1, Integer.MAX_VALUE - 9L));
            }
        } catch (TikaOperationException e) {
            throw e;
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            throw TikaOperationException.libraryFailure("'document' cannot be decrypted", e);
        }
        if (decrypted.length > limit) {
            throw new TikaOperationException(
                    "'document' is larger than %d bytes after decryption (max-unpacked-size)".formatted(limit));
        }
        return check(decrypted);
    }
}
