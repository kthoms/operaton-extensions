/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import java.util.HashSet;
import java.util.Set;

/** The operations of the connector; each is one connector id {@code vault-<operation>}. */
public enum VaultOperation {
    /** Transit encrypt: plaintext to ciphertext. */
    ENCRYPT("encrypt", false, "key", "plaintext", "encoding", "context", "keyVersion"),
    /** Transit decrypt: ciphertext to a transient variable. */
    DECRYPT("decrypt", false, "key", "ciphertext", "encoding", "context", "resultVariable"),
    /** Transit rewrap: ciphertext to ciphertext under the latest (or the given) key version. */
    REWRAP("rewrap", false, "key", "ciphertext", "context", "keyVersion"),
    /** Transit sign: input to signature. */
    SIGN("sign", false, "key", "input", "encoding", "hashAlgorithm", "signatureAlgorithm", "context", "keyVersion"),
    /** Transit verify: input and signature or HMAC to valid or not. */
    VERIFY(
            "verify",
            false,
            "key",
            "input",
            "encoding",
            "signature",
            "hmac",
            "hashAlgorithm",
            "signatureAlgorithm",
            "context"),
    /** Transit HMAC: input to HMAC. */
    HMAC("hmac", false, "key", "input", "encoding", "hashAlgorithm", "keyVersion"),
    /** KV version 2 read into a transient variable. */
    KV_READ("kv-read", false, "path", "version", "field", "resultVariable"),
    /** KV version 2 write, optionally check-and-set. */
    KV_WRITE("kv-write", true, "path", "data", "cas", "casMismatchErrorCode"),
    /** KV version 2 soft delete of the latest, the given or the checked version. */
    KV_DELETE("kv-delete", true, "path", "cas", "versions", "casMismatchErrorCode");

    private final String name;
    private final boolean changesVault;
    private final Set<String> inputs;

    VaultOperation(String name, boolean changesVault, String... inputs) {
        this.name = name;
        this.changesVault = changesVault;
        Set<String> all = new HashSet<>(Set.of(inputs));
        all.add("connection");
        this.inputs = Set.copyOf(all);
    }

    /** The operation name, for example {@code kv-read}. */
    public String operationName() {
        return name;
    }

    /** The connector id, for example {@code vault-kv-read}. */
    public String connectorId() {
        return "vault-" + name;
    }

    /** Whether the operation changes data in Vault (a retry may repeat it). */
    public boolean changesVault() {
        return changesVault;
    }

    /** The inputs the operation accepts, {@code connection} included. */
    public Set<String> inputs() {
        return inputs;
    }
}
