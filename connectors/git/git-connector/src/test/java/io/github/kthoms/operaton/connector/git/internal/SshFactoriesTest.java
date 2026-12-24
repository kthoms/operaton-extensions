/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The private key formats the README names, generated with the system's {@code ssh-keygen}. */
class SshFactoriesTest {

    @TempDir
    Path tmp;

    private Path generate(String type, String bits, String passphrase) throws Exception {
        Path key = tmp.resolve("id_" + type + bits + (passphrase.isEmpty() ? "" : "_enc"));
        List<String> command = new java.util.ArrayList<>(
                List.of("ssh-keygen", "-q", "-t", type, "-N", passphrase, "-f", key.toString()));
        if (!bits.isEmpty()) {
            command.addAll(List.of("-b", bits));
        }
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        assertThat(process.waitFor()).as(output).isZero();
        return key;
    }

    @ParameterizedTest
    @ValueSource(strings = {"rsa:3072", "ecdsa:256", "ed25519:"})
    void openSshKeysOfEveryTypeLoadFromAFileAndFromPemText(String spec) throws Exception {
        String[] parts = spec.split(":", -1);
        Path key = generate(parts[0], parts[1], "");
        assertThat(SshFactories.loadKeys(key.toString(), null)).hasSize(1);
        assertThat(SshFactories.loadKeys("file:" + key, null)).hasSize(1);
        assertThat(SshFactories.loadKeys(Files.readString(key), null)).hasSize(1);
    }

    @Test
    void anEncryptedKeyNeedsItsPassphraseAndTheMessageNeverShowsIt() throws Exception {
        Path key = generate("ed25519", "", "correct-horse-battery");
        assertThat(SshFactories.loadKeys(key.toString(), "correct-horse-battery"))
                .hasSize(1);
        assertThatThrownBy(() -> SshFactories.loadKeys(key.toString(), "wrong-passphrase-value"))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain("wrong-passphrase-value")
                        .doesNotContain("BEGIN"));
        assertThatThrownBy(() -> SshFactories.loadKeys(key.toString(), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void textThatIsNotAKeyIsRefusedWithoutBeingShown() throws IOException {
        Path file = Files.writeString(tmp.resolve("not-a-key"), "HOSTILE-not-a-key");
        assertThatThrownBy(() -> SshFactories.loadKeys(file.toString(), null))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e ->
                        assertThat(e.getMessage()).doesNotContain("HOSTILE").doesNotContain(tmp.toString()));
        assertThatThrownBy(() -> SshFactories.loadKeys("/does/not/exist/HOSTILE", null))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("HOSTILE"));
    }
}
