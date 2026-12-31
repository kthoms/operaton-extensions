/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.identityscim.internal;

/** Supplies the {@code Authorization} header of SCIM requests. Implementations are thread-safe. */
interface ScimAuthenticator {

    /**
     * Returns the header value for the next request.
     *
     * @return the value, or {@code null} to send no {@code Authorization} header
     */
    String authorizationHeader();

    /**
     * Whether a 401 may be cured by {@link #invalidate(String)} followed by a new {@link #authorizationHeader()}.
     *
     * @return {@code true} for tokens that are fetched and can expire early
     */
    boolean refreshable();

    /**
     * Forgets the credentials the server rejected, so the next {@link #authorizationHeader()} obtains fresh ones.
     * Credentials that were renewed since (another thread already replaced them) are kept.
     *
     * @param rejected the header value the rejected request carried
     */
    void invalidate(String rejected);

    /** Forgets the current credentials unconditionally (cache clear, close). */
    void clear();
}
