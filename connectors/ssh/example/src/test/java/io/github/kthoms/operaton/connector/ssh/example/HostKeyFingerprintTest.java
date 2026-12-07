/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.example;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.junit.jupiter.api.Test;

/**
 * The fingerprint pinned in {@code application.yaml} belongs to the throwaway host key in {@code
 * ssh/}: a regenerated key without an updated pin fails here, not with a host key error at runtime.
 */
class HostKeyFingerprintTest {

    private static final Pattern PINNED = Pattern.compile("host-key-fingerprint:\\s*(SHA256:\\S+)");

    @Test
    void thePinnedFingerprintMatchesTheCommittedHostKey() throws Exception {
        String yaml = Files.readString(Path.of("src/main/resources/application.yaml"), StandardCharsets.UTF_8);
        Matcher pinned = PINNED.matcher(yaml);
        assertThat(pinned.find())
                .as("application.yaml pins a SHA256 fingerprint")
                .isTrue();

        List<String> lines = Files.readAllLines(Path.of("ssh/ssh_host_ed25519_key.pub"), StandardCharsets.UTF_8);
        assertThat(lines).hasSize(1);
        PublicKey hostKey = PublicKeyEntry.parsePublicKeyEntry(lines.get(0)).resolvePublicKey(null, null, null);

        assertThat(KeyUtils.getKeyType(hostKey)).isEqualTo("ssh-ed25519");
        assertThat(pinned.group(1)).isEqualTo(KeyUtils.getFingerPrint(hostKey));
    }
}
