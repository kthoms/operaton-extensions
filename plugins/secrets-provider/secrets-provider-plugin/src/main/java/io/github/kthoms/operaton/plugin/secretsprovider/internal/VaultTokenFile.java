/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Reads a Vault token from a file ({@code vaultToken=file:PATH}), for example a Vault Agent sink. */
public final class VaultTokenFile {

    /** The largest token file that is read. */
    public static final int MAX_BYTES = 64 * 1024;

    private VaultTokenFile() {}

    /**
     * Reads the token.
     *
     * @param file the token file
     * @return the token, without surrounding white space
     * @throws SecretsProviderException when the file cannot be read, is empty or too large
     */
    public static String read(Path file) {
        byte[] bytes;
        try (InputStream in = Files.newInputStream(file)) {
            bytes = in.readNBytes(MAX_BYTES + 1);
        } catch (IOException e) {
            throw new SecretsProviderException("vaultToken: the file " + file + " cannot be read", e);
        }
        if (bytes.length > MAX_BYTES) {
            throw new SecretsProviderException(
                    "vaultToken: the file " + file + " is larger than " + MAX_BYTES + " bytes");
        }
        String token = new String(bytes, StandardCharsets.UTF_8).strip();
        if (token.isEmpty()) {
            throw new SecretsProviderException("vaultToken: the file " + file + " is empty");
        }
        return token;
    }
}
