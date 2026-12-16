/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DirectorySecretProviderTest {

    @TempDir
    Path root;

    @TempDir
    Path outside;

    DirectorySecretProvider provider;

    @BeforeEach
    void setUp() throws IOException {
        Files.createDirectories(root.resolve("crm"));
        provider = new DirectorySecretProvider(root);
    }

    private void write(String relative, byte[] content) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.write(file, content);
    }

    private void write(String relative, String content) throws IOException {
        write(relative, content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void readsTheFileOfTheName() throws IOException {
        write("crm/api-token", "dir-token-1");
        assertThat(provider.lookup(SecretName.parse("crm/api-token")).value()).isEqualTo("dir-token-1");
    }

    @Test
    void removesOneTrailingLineBreak() throws IOException {
        write("a/lf", "v1\n");
        write("a/crlf", "v2\r\n");
        write("a/two", "v3\n\n");
        assertThat(provider.lookup(SecretName.parse("a/lf")).value()).isEqualTo("v1");
        assertThat(provider.lookup(SecretName.parse("a/crlf")).value()).isEqualTo("v2");
        assertThat(provider.lookup(SecretName.parse("a/two")).value()).isEqualTo("v3\n");
    }

    @Test
    void aMissingFileIsNotFound() {
        SecretProvider.Lookup lookup = provider.lookup(SecretName.parse("crm/nothing"));
        assertThat(lookup.isFound()).isFalse();
        assertThat(lookup.missingReason())
                .isEqualTo("no file " + root.resolve("crm").resolve("nothing"));
    }

    @Test
    void aLinkThatLeavesTheDirectoryIsRefused() throws IOException {
        Path target = outside.resolve("passwd");
        Files.writeString(target, "not-for-processes");
        Files.createSymbolicLink(root.resolve("crm/escape"), target);

        assertThatThrownBy(() -> provider.lookup(SecretName.parse("crm/escape")))
                .isInstanceOf(SecretsProviderException.class)
                .hasMessageContaining("resolves to a place outside the secrets directory")
                .hasMessageNotContaining("not-for-processes");
    }

    @Test
    void aLinkInsideTheDirectoryIsFollowed() throws IOException {
        // the layout of a Kubernetes secret volume: key -> ..data/key
        write("..data/api-token", "k8s-token");
        Files.createSymbolicLink(root.resolve("crm/api-token"), root.resolve("..data/api-token"));
        assertThat(provider.lookup(SecretName.parse("crm/api-token")).value()).isEqualTo("k8s-token");
    }

    @Test
    void aFileAtTheSizeLimitIsReadAndOneByteMoreIsRefused() throws IOException {
        write("big/ok", "x".repeat(DirectorySecretProvider.MAX_SECRET_BYTES));
        write("big/too", "x".repeat(DirectorySecretProvider.MAX_SECRET_BYTES + 1));

        assertThat(provider.lookup(SecretName.parse("big/ok")).value()).hasSize(65536);
        assertThatThrownBy(() -> provider.lookup(SecretName.parse("big/too")))
                .hasMessageContaining("is larger than the allowed 65536 bytes");
    }

    @Test
    void emptyDirectoriesAndInvalidUtf8AreRefused() throws IOException {
        write("crm/empty", "");
        write("crm/newline", "\n");
        write("crm/binary", new byte[] {(byte) 0xC3, (byte) 0x28});
        Files.createDirectories(root.resolve("crm/folder"));

        assertThatThrownBy(() -> provider.lookup(SecretName.parse("crm/empty"))).hasMessageEndingWith("is empty");
        assertThatThrownBy(() -> provider.lookup(SecretName.parse("crm/newline")))
                .hasMessageEndingWith("is empty");
        assertThatThrownBy(() -> provider.lookup(SecretName.parse("crm/binary")))
                .hasMessageEndingWith("is not valid UTF-8");
        assertThatThrownBy(() -> provider.lookup(SecretName.parse("crm/folder")))
                .hasMessageEndingWith("is not a regular file");
    }

    @Test
    void theDirectoryMustExist() {
        assertThatThrownBy(() -> new DirectorySecretProvider(root.resolve("missing")))
                .hasMessageEndingWith("is not an existing directory");
    }

    @Test
    void aDanglingLinkFailsInsteadOfPassingToTheNextProvider() throws IOException {
        Files.createSymbolicLink(root.resolve("crm/api-token"), root.resolve("crm/removed-target"));

        assertThatThrownBy(() -> provider.lookup(SecretName.parse("crm/api-token")))
                .isInstanceOf(SecretsProviderException.class)
                .hasMessageEndingWith("is a symbolic link to a path that does not exist");
    }

    @Test
    void aDanglingLinkAsADirectorySegmentFailsToo() throws IOException {
        Files.createSymbolicLink(root.resolve("erp"), root.resolve("unmounted"));

        assertThatThrownBy(() -> provider.lookup(SecretName.parse("erp/password")))
                .isInstanceOf(SecretsProviderException.class)
                .hasMessageContaining(root.resolve("erp") + " is a symbolic link to a path that does not exist");
    }

    @Test
    void aFileWhoseExistenceCannotBeDeterminedFails() throws IOException {
        assumeFalse("root".equals(System.getProperty("user.name")), "root ignores file permissions");
        Path locked = Files.createDirectories(root.resolve("locked"));
        Files.writeString(locked.resolve("key"), "hidden");
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        try {
            assertThatThrownBy(() -> provider.lookup(SecretName.parse("locked/key")))
                    .isInstanceOf(SecretsProviderException.class)
                    .hasMessageContaining("cannot tell whether");
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
        }
    }
}
