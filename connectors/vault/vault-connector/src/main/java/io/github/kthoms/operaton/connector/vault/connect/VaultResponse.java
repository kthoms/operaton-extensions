/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault.connect;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * The response of a {@code vault-*} connector: only non-secret results (ciphertext, signature, HMAC,
 * versions, validity), documented in the README. Decrypted values and KV data never pass through it.
 */
public final class VaultResponse extends AbstractConnectorResponse {

    private final Map<String, Object> result;

    VaultResponse(Map<String, Object> result) {
        this.result = result;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(result);
    }
}
