/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * One real OpenSSH SFTP server ({@code atmoz/sftp}, chrooted users) shared by all tests of the JVM.
 *
 * <p>User {@code demo} (password {@code demo}) owns the writable directories {@code /data}, {@code
 * /in} and {@code /archive} below its chroot. User {@code keyuser} accepts only the two keys that
 * are generated with the server's own {@code ssh-keygen} when the container starts: an
 * unencrypted and a passphrase protected ed25519 key in the OpenSSH format. The host key, its
 * fingerprint and a known_hosts file are read from the server as well, so the tests verify against
 * what OpenSSH really presents.
 */
public final class SftpContainerSupport {

    public static final String PASSWORD = "demo";
    public static final String KEY_PASSPHRASE = "correct horse";

    private static final GenericContainer<?> CONTAINER;
    private static final String PLAIN_KEY;
    private static final String ENCRYPTED_KEY;
    private static final String HOST_PUBLIC_KEYS;
    private static final String FINGERPRINT_ED25519;
    private static final String FINGERPRINT_MD5;
    private static final Path KNOWN_HOSTS;

    // atmoz/sftp:debian (Debian 13, OpenSSH 10.0p2) pinned by digest: the floating :alpine tag moved to
    // OpenSSH 10.6, whose pre-auth seccomp sandbox is fatal since 10.4, so its amd64-only image fails
    // every login when emulated on arm64 hosts (prctl(PR_SET_SECCOMP): Invalid argument [preauth])
    private static final String IMAGE =
            "atmoz/sftp@sha256:c460b4d1e358a5eb7a7be41f9f66f8dea86bc39e66f3b0747d054df18d6a33ce";

    static {
        CONTAINER = new GenericContainer<>(DockerImageName.parse(IMAGE))
                .withExposedPorts(22)
                .withCommand("demo:" + PASSWORD + ":::data,in,archive", "keyuser:unused:::data")
                .waitingFor(Wait.forLogMessage(".*Server listening on 0\\.0\\.0\\.0 port 22.*\\n", 1));
        CONTAINER.start();
        try {
            exec("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", "/tmp/plain");
            exec("ssh-keygen", "-q", "-t", "ed25519", "-N", KEY_PASSPHRASE, "-f", "/tmp/encrypted");
            exec(
                    "sh",
                    "-c",
                    "mkdir -p /home/keyuser/.ssh && cat /tmp/plain.pub /tmp/encrypted.pub > /home/keyuser/.ssh/authorized_keys"
                            + " && chown -R keyuser:users /home/keyuser/.ssh && chmod 700 /home/keyuser/.ssh"
                            + " && chmod 600 /home/keyuser/.ssh/authorized_keys");
            PLAIN_KEY = exec("cat", "/tmp/plain");
            ENCRYPTED_KEY = exec("cat", "/tmp/encrypted");
            HOST_PUBLIC_KEYS = exec("sh", "-c", "cat /etc/ssh/ssh_host_*_key.pub");
            String line = exec("ssh-keygen", "-lf", "/etc/ssh/ssh_host_ed25519_key.pub");
            FINGERPRINT_ED25519 = line.split("\\s+")[1];
            FINGERPRINT_MD5 = exec("ssh-keygen", "-E", "md5", "-lf", "/etc/ssh/ssh_host_ed25519_key.pub")
                    .split("\\s+")[1];
            KNOWN_HOSTS = Files.createTempFile("known_hosts", "");
            KNOWN_HOSTS.toFile().deleteOnExit();
            Files.writeString(KNOWN_HOSTS, knownHostsLines(HOST_PUBLIC_KEYS), StandardCharsets.UTF_8);
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("Cannot prepare the SFTP test container", e);
        }
    }

    private SftpContainerSupport() {}

    private static String exec(String... command) throws IOException, InterruptedException {
        ExecResult result = CONTAINER.execInContainer(command);
        if (result.getExitCode() != 0) {
            throw new IllegalStateException(
                    "Command " + String.join(" ", command) + " failed: " + result.getStderr() + result.getStdout());
        }
        return result.getStdout();
    }

    /** Forces the class initialisation (starts the container). */
    public static void ensureStarted() {
        // the static initializer did the work
    }

    public static String host() {
        return CONTAINER.getHost();
    }

    public static int port() {
        return CONTAINER.getMappedPort(22);
    }

    /** The unencrypted OpenSSH private key of {@code keyuser}. */
    public static String plainPrivateKey() {
        return PLAIN_KEY;
    }

    /** The passphrase protected OpenSSH private key of {@code keyuser}, see {@link #KEY_PASSPHRASE}. */
    public static String encryptedPrivateKey() {
        return ENCRYPTED_KEY;
    }

    /** The server's ed25519 host key fingerprint as printed by {@code ssh-keygen -lf}. */
    public static String fingerprint() {
        return FINGERPRINT_ED25519;
    }

    /** The same fingerprint as MD5 ({@code MD5:aa:bb:...}). */
    public static String fingerprintMd5() {
        return FINGERPRINT_MD5;
    }

    /** A known_hosts file with all host keys of the server under {@code [host]:port}. */
    public static Path knownHosts() {
        return KNOWN_HOSTS;
    }

    /** Writes a known_hosts file in which the server has the host keys {@code publicKeyLines}. */
    public static Path knownHostsWith(String publicKeyLines) throws IOException {
        Path file = Files.createTempFile("known_hosts", "");
        file.toFile().deleteOnExit();
        Files.writeString(file, knownHostsLines(publicKeyLines), StandardCharsets.UTF_8);
        return file;
    }

    private static String knownHostsLines(String publicKeyLines) {
        StringBuilder known = new StringBuilder();
        for (String line : publicKeyLines.split("\n")) {
            if (!line.isBlank()) {
                known.append('[')
                        .append(host())
                        .append("]:")
                        .append(port())
                        .append(' ')
                        .append(line)
                        .append('\n');
            }
        }
        return known.toString();
    }

    /** A host public key that does not belong to the server: a freshly generated RSA key. */
    public static String foreignPublicKeyLine() {
        try {
            java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return PublicKeyEntry.toString(generator.generateKeyPair().getPublic());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The SHA-256 fingerprint of a foreign key, for mismatch tests. */
    public static String foreignFingerprint() {
        try {
            java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return KeyUtils.getFingerPrint(generator.generateKeyPair().getPublic());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** All host public key lines of the server. */
    public static List<String> hostPublicKeyLines() {
        List<String> lines = new ArrayList<>();
        for (String line : HOST_PUBLIC_KEYS.split("\n")) {
            if (!line.isBlank()) {
                lines.add(line);
            }
        }
        return lines;
    }

    /** The server configuration used by most tests: password {@code demo}, pinned fingerprint. */
    public static SftpServerConfig demo() {
        SftpServerConfig config = new SftpServerConfig();
        config.setHost(host());
        config.setPort(port());
        config.setUsername("demo");
        config.setPassword(PASSWORD);
        config.setHostKeyFingerprint(fingerprint());
        // the amd64 image runs emulated on Apple silicon and the machine may be busy
        config.setConnectTimeout(java.time.Duration.ofSeconds(60));
        config.setAuthTimeout(java.time.Duration.ofSeconds(60));
        return config;
    }

    /** A server using the key of {@code keyuser} and the known_hosts file. */
    public static SftpServerConfig keyuser(String privateKey, String passphrase) {
        SftpServerConfig config = new SftpServerConfig();
        config.setHost(host());
        config.setPort(port());
        config.setUsername("keyuser");
        config.setPrivateKey(privateKey);
        config.setPrivateKeyPassphrase(passphrase);
        config.setKnownHosts(knownHosts().toString());
        return config;
    }
}
