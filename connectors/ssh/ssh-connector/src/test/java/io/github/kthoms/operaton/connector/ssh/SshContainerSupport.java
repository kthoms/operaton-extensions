/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyPairResourceWriter;
import org.apache.sshd.common.digest.BuiltinDigests;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;

/**
 * One real OpenSSH server ({@code linuxserver/openssh-server}, with a login shell) shared by all
 * tests of the JVM, on a random host port.
 *
 * <p>User {@code demo} logs in with password {@code demo} or with one of two client keys that are
 * generated with the server's own {@code ssh-keygen} when the container starts: an unencrypted and a
 * passphrase protected ed25519 key in the OpenSSH format. The server has exactly one host key, an
 * ECDSA key generated here, so the pinned fingerprint is the key the client negotiates; the
 * fingerprint is cross-checked against the server's {@code ssh-keygen -lf}.
 */
public final class SshContainerSupport {

    public static final String IMAGE = "lscr.io/linuxserver/openssh-server:10.3_p1-r2-ls246";
    public static final String USER = "demo";
    public static final String PASSWORD = "demo";
    public static final String KEY_PASSPHRASE = "correct horse";

    private static final GenericContainer<?> CONTAINER;
    private static final String HOST_PUBLIC_KEY;
    private static final String FINGERPRINT;
    private static final String FINGERPRINT_MD5;
    private static final String PLAIN_KEY;
    private static final String ENCRYPTED_KEY;
    private static final Path KNOWN_HOSTS;

    static {
        try {
            KeyPair hostKey = ecKeyPair();
            ByteArrayOutputStream privateKey = new ByteArrayOutputStream();
            OpenSSHKeyPairResourceWriter.INSTANCE.writePrivateKey(hostKey, "test-host", null, privateKey);
            HOST_PUBLIC_KEY = PublicKeyEntry.toString(hostKey.getPublic());
            CONTAINER = new GenericContainer<>(DockerImageName.parse(IMAGE))
                    .withExposedPorts(2222)
                    .withEnv("PUID", "1000")
                    .withEnv("PGID", "1000")
                    .withEnv("USER_NAME", USER)
                    .withEnv("USER_PASSWORD", PASSWORD)
                    .withEnv("PASSWORD_ACCESS", "true")
                    // with this folder present the image generates no host keys of its own
                    .withCopyToContainer(
                            Transferable.of(privateKey.toByteArray(), 0600), "/config/ssh_host_keys/ssh_host_ecdsa_key")
                    .withCopyToContainer(
                            Transferable.of(HOST_PUBLIC_KEY + " test-host\n", 0644),
                            "/config/ssh_host_keys/ssh_host_ecdsa_key.pub")
                    .waitingFor(new WaitAllStrategy()
                            .withStrategy(Wait.forLogMessage(".*\\[ls\\.io-init\\] done\\..*\\n", 1))
                            .withStrategy(Wait.forListeningPort())
                            .withStartupTimeout(Duration.ofMinutes(3)));
            CONTAINER.start();
            FINGERPRINT = KeyUtils.getFingerPrint(hostKey.getPublic());
            FINGERPRINT_MD5 = KeyUtils.getFingerPrint(BuiltinDigests.md5, hostKey.getPublic());
            String serverFingerprint = exec("ssh-keygen", "-lf", "/config/ssh_host_keys/ssh_host_ecdsa_key.pub")
                    .split("\\s+")[1];
            if (!serverFingerprint.equals(FINGERPRINT)) {
                throw new IllegalStateException(
                        "Host key fingerprint mismatch: server " + serverFingerprint + ", test " + FINGERPRINT);
            }
            exec("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", "/tmp/plain");
            exec("ssh-keygen", "-q", "-t", "ed25519", "-N", KEY_PASSPHRASE, "-f", "/tmp/encrypted");
            exec(
                    "sh",
                    "-c",
                    "cat /tmp/plain.pub /tmp/encrypted.pub >> /config/.ssh/authorized_keys"
                            + " && chown demo /config/.ssh/authorized_keys && chmod 600 /config/.ssh/authorized_keys");
            PLAIN_KEY = exec("cat", "/tmp/plain");
            ENCRYPTED_KEY = exec("cat", "/tmp/encrypted");
            KNOWN_HOSTS = knownHostsWith(HOST_PUBLIC_KEY);
        } catch (IOException | InterruptedException | GeneralSecurityException e) {
            throw new IllegalStateException("Cannot prepare the SSH test container", e);
        }
    }

    private SshContainerSupport() {}

    private static KeyPair ecKeyPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    /** Runs a command in the container as root; fails on a non-zero exit code. */
    public static String exec(String... command) throws IOException, InterruptedException {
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
        return CONTAINER.getMappedPort(2222);
    }

    public static String plainPrivateKey() {
        return PLAIN_KEY;
    }

    public static String encryptedPrivateKey() {
        return ENCRYPTED_KEY;
    }

    /** The server's host key fingerprint as {@code ssh-keygen -lf} prints it. */
    public static String fingerprint() {
        return FINGERPRINT;
    }

    /** The same fingerprint as MD5 ({@code MD5:aa:bb:...}). */
    public static String fingerprintMd5() {
        return FINGERPRINT_MD5;
    }

    /** A known_hosts file with the server's host key under {@code [host]:port}. */
    public static Path knownHosts() {
        return KNOWN_HOSTS;
    }

    /** Writes a known_hosts file in which the server has the host key {@code publicKeyLine}. */
    public static Path knownHostsWith(String publicKeyLine) throws IOException {
        Path file = Files.createTempFile("known_hosts", "");
        file.toFile().deleteOnExit();
        Files.writeString(file, "[" + host() + "]:" + port() + " " + publicKeyLine + "\n", StandardCharsets.UTF_8);
        return file;
    }

    /** A public key line that does not belong to the server. */
    public static String foreignPublicKeyLine() {
        try {
            return PublicKeyEntry.toString(ecKeyPair().getPublic());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The fingerprint of a key that does not belong to the server. */
    public static String foreignFingerprint() {
        try {
            return KeyUtils.getFingerPrint(ecKeyPair().getPublic());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Password authentication, pinned fingerprint; generous timeouts for a busy machine. */
    public static SshServerConfig demo() {
        SshServerConfig config = new SshServerConfig();
        config.setHost(host());
        config.setPort(port());
        config.setUsername(USER);
        config.setPassword(PASSWORD);
        config.setHostKeyFingerprint(fingerprint());
        config.setConnectTimeout(Duration.ofSeconds(60));
        config.setAuthTimeout(Duration.ofSeconds(60));
        return config;
    }

    /** Public key authentication with {@code privateKey}, verified against the known_hosts file. */
    public static SshServerConfig withKey(String privateKey, String passphrase) {
        SshServerConfig config = new SshServerConfig();
        config.setHost(host());
        config.setPort(port());
        config.setUsername(USER);
        config.setPrivateKey(privateKey);
        config.setPrivateKeyPassphrase(passphrase);
        config.setKnownHosts(knownHosts().toString());
        config.setConnectTimeout(Duration.ofSeconds(60));
        config.setAuthTimeout(Duration.ofSeconds(60));
        return config;
    }
}
