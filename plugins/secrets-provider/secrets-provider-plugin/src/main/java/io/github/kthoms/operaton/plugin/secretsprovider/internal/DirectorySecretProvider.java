/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * Reads a secret from a file below a mounted secrets directory: {@code crm/api-token} is the file
 * {@code <directory>/crm/api-token} (the layout of a Kubernetes secret volume, a Docker secret or a Vault Agent
 * template). The file must resolve, symbolic links followed, to a place inside the directory, is read as UTF-8
 * up to {@value #MAX_SECRET_BYTES} bytes, and one trailing line break ({@code \n} or {@code \r\n}) is removed.
 * Thread-safe.
 */
public final class DirectorySecretProvider implements SecretProvider {

    /** The largest secret file that is read. */
    public static final int MAX_SECRET_BYTES = 64 * 1024;

    private final Path root;
    private final Path realRoot;

    /**
     * Creates the provider.
     *
     * @param root the secrets directory; must exist
     * @throws SecretsProviderException when the directory does not exist or cannot be resolved
     */
    public DirectorySecretProvider(Path root) {
        if (!Files.isDirectory(root)) {
            throw new SecretsProviderException("directoryPath '" + root + "' is not an existing directory");
        }
        this.root = root;
        try {
            this.realRoot = root.toRealPath();
        } catch (IOException e) {
            throw new SecretsProviderException("directoryPath '" + root + "' cannot be resolved", e);
        }
    }

    @Override
    public String id() {
        return "directory";
    }

    @Override
    public Lookup lookup(SecretName name) {
        Path file = root;
        for (String segment : name.segments()) {
            file = file.resolve(segment);
        }
        // only a definite "no such file" is a missing secret; a file whose existence cannot be determined (no
        // permission on a directory) or a link that points nowhere is a failure, never a pass to the next provider
        try {
            Files.readAttributes(file, BasicFileAttributes.class);
        } catch (NoSuchFileException e) {
            // a link anywhere on the way (a directory segment or the file) that points nowhere is a failure
            Path step = root;
            for (String segment : name.segments()) {
                step = step.resolve(segment);
                if (Files.isSymbolicLink(step) && !Files.exists(step)) {
                    throw new SecretsProviderException(
                            "Secret '" + name + "': " + step + " is a symbolic link to a path that does not exist", e);
                }
            }
            return Lookup.missing("no file " + file);
        } catch (IOException e) {
            throw new SecretsProviderException("Secret '" + name + "': cannot tell whether " + file + " exists", e);
        }
        Path real;
        try {
            real = file.toRealPath();
        } catch (IOException e) {
            throw new SecretsProviderException("Secret '" + name + "': the file " + file + " cannot be resolved", e);
        }
        if (!real.startsWith(realRoot)) {
            throw new SecretsProviderException(
                    "Secret '" + name + "': the file " + file + " resolves to a place outside the secrets directory");
        }
        if (!Files.isRegularFile(real)) {
            throw new SecretsProviderException("Secret '" + name + "': " + file + " is not a regular file");
        }
        byte[] bytes;
        try (InputStream in = Files.newInputStream(real)) {
            bytes = in.readNBytes(MAX_SECRET_BYTES + 1);
        } catch (IOException e) {
            throw new SecretsProviderException("Secret '" + name + "': the file " + file + " cannot be read", e);
        }
        if (bytes.length > MAX_SECRET_BYTES) {
            throw new SecretsProviderException("Secret '" + name + "': the file " + file
                    + " is larger than the allowed " + MAX_SECRET_BYTES + " bytes");
        }
        String value = stripOneLineBreak(decode(name, file, bytes));
        if (value.isEmpty()) {
            throw new SecretsProviderException("Secret '" + name + "': the file " + file + " is empty");
        }
        return Lookup.found(value);
    }

    private static String decode(SecretName name, Path file, byte[] bytes) {
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new SecretsProviderException("Secret '" + name + "': the file " + file + " is not valid UTF-8", e);
        }
    }

    private static String stripOneLineBreak(String value) {
        if (value.endsWith("\r\n")) {
            return value.substring(0, value.length() - 2);
        }
        if (value.endsWith("\n")) {
            return value.substring(0, value.length() - 1);
        }
        return value;
    }
}
