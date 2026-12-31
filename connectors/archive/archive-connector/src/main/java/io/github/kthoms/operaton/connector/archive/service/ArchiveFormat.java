/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

import java.util.Arrays;
import java.util.Locale;

/** The archive formats, the value of the {@code format} parameter. */
public enum ArchiveFormat {
    /** A ZIP archive (deflated entries). */
    ZIP("archive.zip", "application/zip"),
    /** An uncompressed POSIX tar archive. */
    TAR("archive.tar", "application/x-tar"),
    /** A tar archive compressed with gzip. */
    TAR_GZ("archive.tar.gz", "application/gzip"),
    /** One file compressed with gzip, no archive structure. */
    GZIP("archive.gz", "application/gzip");

    private final String defaultFileName;
    private final String mimeType;

    ArchiveFormat(String defaultFileName, String mimeType) {
        this.defaultFileName = defaultFileName;
        this.mimeType = mimeType;
    }

    /** The file name of a created archive when the call names none. */
    public String defaultFileName() {
        return defaultFileName;
    }

    /** The mime type of a created archive. */
    public String mimeType() {
        return mimeType;
    }

    /**
     * Parses a format name, case-insensitively, with {@code -} and {@code .} accepted for {@code _} and {@code TGZ}
     * for {@link #TAR_GZ}.
     *
     * @throws ArchiveConnectorException for an unknown name
     */
    public static ArchiveFormat parse(String name) {
        String normalized =
                name.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace('.', '_');
        if (normalized.equals("TGZ")) {
            return TAR_GZ;
        }
        for (ArchiveFormat format : values()) {
            if (format.name().equals(normalized)) {
                return format;
            }
        }
        throw new ArchiveConnectorException("Unknown archive format; known: %s".formatted(Arrays.toString(values())));
    }
}
