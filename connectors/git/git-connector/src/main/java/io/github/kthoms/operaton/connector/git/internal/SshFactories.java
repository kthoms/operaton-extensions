/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.apache.sshd.client.config.hosts.KnownHostEntry;
import org.apache.sshd.common.NamedResource;
import org.apache.sshd.common.config.keys.FilePasswordProvider;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.config.keys.PublicKeyEntryResolver;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.eclipse.jgit.annotations.NonNull;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.sshd.ServerKeyDatabase;
import org.eclipse.jgit.transport.sshd.SshdSessionFactory;
import org.eclipse.jgit.transport.sshd.SshdSessionFactoryBuilder;

/**
 * The SSH side of a repository: the private key from the configuration, a server key database
 * that accepts exactly the keys of a {@code known_hosts} file or the pinned fingerprints, and a
 * session factory that uses nothing of the engine's OS user (no {@code ~/.ssh}, no agent, no
 * proxy). Not API.
 */
public final class SshFactories {

    private SshFactories() {}

    private record Known(KnownHostEntry entry, PublicKey key) {}

    /**
     * Creates the session factory of one repository: loads the key, builds the server key database.
     *
     * @throws IllegalArgumentException naming the property, never the key or its location's content
     */
    public static SshdSessionFactory create(
            Path home, String keySource, String passphrase, Path knownHosts, List<String> fingerprints) {
        List<KeyPair> keys = loadKeys(keySource, passphrase);
        return factory(home, keys, serverKeys(knownHosts, fingerprints));
    }

    /** Loads the private key from PEM text or from a file; the message never shows the key. */
    static List<KeyPair> loadKeys(String source, String passphrase) {
        byte[] data;
        try {
            if (source.startsWith("-----BEGIN")) {
                data = source.getBytes(StandardCharsets.UTF_8);
            } else {
                String file = source.startsWith("file:") ? source.substring("file:".length()) : source;
                data = Files.readAllBytes(Path.of(file));
            }
        } catch (IOException | RuntimeException e) {
            // not chained: a key parser message can quote key material or the key text
            throw new IllegalArgumentException("property 'ssh-private-key' is neither PEM text nor a readable file ("
                    + e.getClass().getSimpleName() + ")");
        }
        try {
            Iterable<KeyPair> loaded = SecurityUtils.loadKeyPairIdentities(
                    null,
                    NamedResource.ofName("git-ssh-key"),
                    new ByteArrayInputStream(data),
                    passphrase == null ? FilePasswordProvider.EMPTY : FilePasswordProvider.of(passphrase));
            List<KeyPair> keys = new ArrayList<>();
            if (loaded != null) {
                loaded.forEach(keys::add);
            }
            if (keys.isEmpty()) {
                throw new IllegalArgumentException("property 'ssh-private-key' holds no private key");
            }
            return List.copyOf(keys);
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            if (e instanceof IllegalArgumentException illegal
                    && illegal.getMessage().contains("holds no private key")) {
                throw illegal;
            }
            // not chained: a key parser message can quote key material
            throw new IllegalArgumentException("property 'ssh-private-key' is not a supported private key, or"
                    + " 'ssh-private-key-passphrase' is missing or wrong ("
                    + e.getClass().getSimpleName() + ")");
        }
    }

    /** The server keys of a repository: those of a known_hosts file, or the pinned fingerprints. */
    static ServerKeyDatabase serverKeys(Path knownHosts, List<String> fingerprints) {
        List<Known> entries = new ArrayList<>();
        if (knownHosts != null) {
            try {
                for (KnownHostEntry entry : KnownHostEntry.readKnownHostEntries(knownHosts)) {
                    if (entry.getKeyEntry() == null) {
                        continue;
                    }
                    PublicKey key = entry.getKeyEntry().resolvePublicKey(null, PublicKeyEntryResolver.IGNORING);
                    if (key != null) {
                        entries.add(new Known(entry, key));
                    }
                }
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                // not chained: the message can quote a line of the known_hosts file
                throw new IllegalArgumentException(
                        "property 'known-hosts' cannot be read as an OpenSSH known_hosts file ("
                                + e.getClass().getSimpleName() + ")");
            }
            if (entries.isEmpty()) {
                throw new IllegalArgumentException("property 'known-hosts' holds no host key");
            }
        }
        Set<String> pinned = new HashSet<>();
        fingerprints.forEach(fingerprint -> pinned.add(fingerprint.replaceAll("=+$", "")));
        return new FixedServerKeys(List.copyOf(entries), Set.copyOf(pinned));
    }

    /** A session factory that reads nothing from the engine's OS user and offers only {@code keys}. */
    static SshdSessionFactory factory(Path home, List<KeyPair> keys, ServerKeyDatabase serverKeys) {
        File homeDirectory = home.toFile();
        return new SshdSessionFactoryBuilder()
                .setHomeDirectory(homeDirectory)
                .setSshDirectory(home.resolve(".ssh").toFile())
                .setPreferredAuthentications("publickey")
                .setProxyDataFactory(null)
                .setConnectorFactory(null)
                .setDefaultIdentities(dir -> List.of())
                .setDefaultKeysProvider(dir -> keys)
                .setDefaultKnownHostsFiles(dir -> List.of())
                .setServerKeyDatabase((h, s) -> serverKeys)
                .build(null);
    }

    /** Accepts exactly the keys of the known_hosts entries that match the host, or a pinned fingerprint; never learns a key. */
    private static final class FixedServerKeys implements ServerKeyDatabase {

        private final List<Known> entries;
        private final Set<String> fingerprints;

        FixedServerKeys(List<Known> entries, Set<String> fingerprints) {
            this.entries = entries;
            this.fingerprints = fingerprints;
        }

        @Override
        public @NonNull List<PublicKey> lookup(
                @NonNull String connectAddress,
                @NonNull InetSocketAddress remoteAddress,
                @NonNull Configuration config) {
            return matching(connectAddress).keys();
        }

        @Override
        public boolean accept(
                @NonNull String connectAddress,
                @NonNull InetSocketAddress remoteAddress,
                @NonNull PublicKey serverKey,
                @NonNull Configuration config,
                CredentialsProvider provider) {
            String fingerprint = KeyUtils.getFingerPrint(serverKey);
            if (!fingerprints.isEmpty()) {
                return fingerprints.contains(fingerprint);
            }
            Matches matches = matching(connectAddress);
            if (matches.revoked().contains(fingerprint)) {
                return false;
            }
            return matches.keys().stream().anyMatch(known -> fingerprint.equals(KeyUtils.getFingerPrint(known)));
        }

        private Matches matching(String connectAddress) {
            String host = connectAddress;
            int port = 22;
            if (connectAddress.startsWith("[")) {
                int end = connectAddress.indexOf("]:");
                if (end > 0) {
                    host = connectAddress.substring(1, end);
                    port = Integer.parseInt(connectAddress.substring(end + 2));
                }
            }
            List<PublicKey> keys = new ArrayList<>();
            Set<String> revoked = new HashSet<>();
            for (Known known : entries) {
                KnownHostEntry entry = known.entry();
                if (!entry.isHostMatch(host, port)) {
                    continue;
                }
                if ("@revoked".equals(entry.getMarker())) {
                    revoked.add(KeyUtils.getFingerPrint(known.key()));
                } else if (entry.getMarker() == null) {
                    keys.add(known.key());
                }
            }
            return new Matches(Collections.unmodifiableList(keys), revoked);
        }

        private record Matches(List<PublicKey> keys, Set<String> revoked) {}
    }
}
