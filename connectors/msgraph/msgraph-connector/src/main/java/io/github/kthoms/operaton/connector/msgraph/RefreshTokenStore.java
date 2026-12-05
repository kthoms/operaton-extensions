/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import java.util.Optional;

/**
 * Where the refresh token of a delegated account is kept between token requests. Entra ID rotates
 * the refresh token on use; the connector saves every rotated token here and reads the stored one
 * back when it starts, so a restart (or another cluster node sharing the store) continues with the
 * newest token instead of the configured one. The default is {@link InMemoryRefreshTokenStore},
 * which forgets on restart; provide an implementation backed by a secret store or database to
 * persist the rotation.
 *
 * <p>Implementations must be thread-safe, and should encrypt or otherwise protect the token: it
 * grants access as the user. A stored token is used only while its fingerprint matches the configured
 * {@code refresh-token}; a changed configured token replaces the stored entry. A failing {@link #save} fails the call that rotated the token, loudly.
 */
public interface RefreshTokenStore {

    /** The stored refresh token (with its source fingerprint) of {@code account}, or empty when nothing was saved yet. */
    Optional<StoredRefreshToken> load(String account);

    /**
     * Saves the refresh token for {@code account}, replacing the previous one. Store the fingerprint along
     * with the token and hand both back from {@link #load}.
     */
    void save(String account, StoredRefreshToken token);
}
