/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import java.util.Arrays;
import java.util.Locale;

/** When a write ({@code solr-add}, {@code solr-atomic-update}, {@code solr-delete}) becomes visible to search. */
public enum CommitPolicy {
    /** No commit is requested: the write becomes visible with Solr's own auto (soft) commit. */
    NONE,
    /** Solr commits within the configured time ({@code commitWithin}); the default. */
    WITHIN,
    /** A soft commit with the request: visible to search when the call returns, not yet flushed to disk. */
    SOFT,
    /** A hard commit with the request: visible to search and durable when the call returns; the most expensive. */
    HARD;

    /**
     * The policy for a configuration or input value ({@code none}, {@code within}, {@code soft}, {@code hard}, case
     * ignored).
     *
     * @throws SolrConnectorException for any other value
     */
    public static CommitPolicy parse(Object value) {
        if (value instanceof CommitPolicy policy) {
            return policy;
        }
        String text = String.valueOf(value).trim().toUpperCase(Locale.ROOT);
        try {
            return valueOf(text);
        } catch (IllegalArgumentException e) {
            throw new SolrConnectorException(
                    "Unknown commit policy '" + value + "'; supported: "
                            + Arrays.toString(values()).toLowerCase(Locale.ROOT),
                    e);
        }
    }
}
