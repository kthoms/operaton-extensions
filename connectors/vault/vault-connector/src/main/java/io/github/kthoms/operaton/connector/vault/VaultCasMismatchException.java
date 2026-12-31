/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import java.util.List;

/**
 * A {@code vault-kv-write} or {@code vault-kv-delete} with {@code cas} found another current version
 * of the secret than the one given: someone else changed it in between, and nothing was written or
 * deleted. Without {@code casMismatchErrorCode} it fails the job (an incident after the retries);
 * with it, the connector throws a BPMN error with that code instead.
 */
public class VaultCasMismatchException extends VaultApiException {

    private static final long serialVersionUID = 1L;

    public VaultCasMismatchException(String message, int status, List<String> errors) {
        super(message, status, errors);
    }
}
