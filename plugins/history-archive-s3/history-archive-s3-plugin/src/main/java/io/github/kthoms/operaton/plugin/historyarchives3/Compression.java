/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

/** How an archive document is stored. The key suffix tells readers which one was used. */
public enum Compression {
    /** Plain JSON, key suffix {@code .json}. */
    NONE(".json", "application/json"),
    /** GZIP-compressed JSON, key suffix {@code .json.gz}. */
    GZIP(".json.gz", "application/gzip");

    private final String suffix;
    private final String contentType;

    Compression(String suffix, String contentType) {
        this.suffix = suffix;
        this.contentType = contentType;
    }

    /** The suffix of the object key. */
    public String suffix() {
        return suffix;
    }

    /** The content type of the stored object. */
    public String contentType() {
        return contentType;
    }
}
