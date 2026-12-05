/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** The default {@link RefreshTokenStore}: rotated tokens live in memory and are lost on restart. Thread-safe. */
public final class InMemoryRefreshTokenStore implements RefreshTokenStore {

    private final Map<String, StoredRefreshToken> tokens = new ConcurrentHashMap<>();

    @Override
    public Optional<StoredRefreshToken> load(String account) {
        return Optional.ofNullable(tokens.get(account));
    }

    @Override
    public void save(String account, StoredRefreshToken token) {
        tokens.put(account, token);
    }
}
