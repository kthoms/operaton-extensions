/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.apache.sshd.common.NamedFactory;
import org.apache.sshd.common.cipher.BuiltinCiphers;
import org.apache.sshd.common.cipher.Cipher;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.common.signature.BuiltinSignatures;
import org.apache.sshd.common.signature.Signature;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What the client uses besides its configuration: nothing of the engine OS user's {@code ~/.ssh},
 * and no CBC cipher or SHA-1 signature.
 */
class SshServerIsolationTest {

    @BeforeAll
    static void container() {
        SshContainerSupport.ensureStarted();
    }

    /** Runs {@link UserSshConfigProbe} in a new JVM whose {@code user.home} is {@code home}. */
    private static String probe(Path home, String password) throws IOException, InterruptedException {
        Path output = Files.createTempFile(home, "probe", ".log");
        String java = ProcessHandle.current().info().command().orElseThrow();
        List<String> command = new ArrayList<>(List.of(
                java,
                "-Duser.home=" + home,
                "-cp",
                System.getProperty("java.class.path"),
                UserSshConfigProbe.class.getName(),
                SshContainerSupport.host(),
                String.valueOf(SshContainerSupport.port()),
                SshContainerSupport.USER,
                password,
                SshContainerSupport.fingerprint()));
        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(output.toFile())
                .start();
        if (!process.waitFor(3, TimeUnit.MINUTES)) {
            process.destroyForcibly();
            throw new AssertionError("the probe JVM did not finish within 3 minutes: " + Files.readString(output));
        }
        String log = Files.readString(output, StandardCharsets.UTF_8);
        return log.lines()
                .filter(line -> line.startsWith("RESULT "))
                .findFirst()
                .orElseThrow(() -> new AssertionError("the probe printed no result: " + log));
    }

    private static Path sshConfig(Path home, String content) throws IOException {
        Path ssh = Files.createDirectories(home.resolve(".ssh"));
        Path config = ssh.resolve("config");
        Files.writeString(config, content, StandardCharsets.UTF_8);
        return ssh;
    }

    @Test
    void hostNamePortAndUserOfTheUsersSshConfigAreIgnored(@TempDir Path home) throws Exception {
        sshConfig(home, "Host *\n  HostName unreachable.invalid\n  Port 1\n  User nobody\n");

        assertThat(probe(home, SshContainerSupport.PASSWORD)).isEqualTo("RESULT OK " + SshContainerSupport.USER);
    }

    @Test
    void anIdentityFileOfTheUsersSshConfigIsNeverOffered(@TempDir Path home) throws Exception {
        // the key is authorised on the server: if it were offered, the wrong password would not matter
        Path ssh = home.resolve(".ssh");
        Files.createDirectories(ssh);
        Path identity = ssh.resolve("authorised_key");
        Files.writeString(identity, SshContainerSupport.plainPrivateKey(), StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(identity, PosixFilePermissions.fromString("rw-------"));
        Files.writeString(ssh.resolve("id_ed25519"), SshContainerSupport.plainPrivateKey(), StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(ssh.resolve("id_ed25519"), PosixFilePermissions.fromString("rw-------"));
        sshConfig(home, "Host *\n  IdentityFile " + identity + "\n");

        assertThat(probe(home, "not-the-password")).isEqualTo("RESULT FAIL SshAuthenticationException");
    }

    private static KeyPair ecKey() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static KeyPair rsaKey() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    /**
     * Connects to an in-process MINA server that accepts every password but offers only what {@code
     * restrict} leaves; the connection must fail in the algorithm negotiation.
     */
    private static void assertRefusedInNegotiation(KeyPair hostKey, Consumer<org.apache.sshd.server.SshServer> restrict)
            throws IOException {
        org.apache.sshd.server.SshServer server = org.apache.sshd.server.SshServer.setUpDefaultServer();
        server.setHost("127.0.0.1");
        server.setPort(0);
        server.setKeyPairProvider(KeyPairProvider.wrap(hostKey));
        server.setPasswordAuthenticator((user, password, session) -> true);
        restrict.accept(server);
        server.start();
        try {
            SshServerConfig config = new SshServerConfig();
            config.setHost("127.0.0.1");
            config.setPort(server.getPort());
            config.setUsername("u");
            config.setPassword("p");
            config.setHostKeyFingerprint(KeyUtils.getFingerPrint(hostKey.getPublic()));
            config.setConnectTimeout(Duration.ofSeconds(20));
            config.setAuthTimeout(Duration.ofSeconds(20));
            // a client that negotiated would hang in an exec the server cannot run: bound it
            config.setCommandTimeout(Duration.ofSeconds(20));
            try (SshServer client = new SshServer("legacy", config)) {
                assertThatThrownBy(() -> client.execute(SshCommand.of("true")))
                        .isInstanceOf(SshConnectorException.class)
                        .hasStackTraceContaining("Unable to negotiate");
            }
        } finally {
            server.stop(true);
        }
    }

    @Test
    void aClientLeftWithOnlyCbcCiphersOrSha1SignaturesIsAConnectorError() {
        org.apache.sshd.client.SshClient cbcOnly = org.apache.sshd.client.SshClient.setUpDefaultClient();
        cbcOnly.setCipherFactories(List.of(BuiltinCiphers.aes128cbc, BuiltinCiphers.aes256cbc));
        assertThatThrownBy(() -> SshServer.restrictAlgorithms(cbcOnly))
                .isExactlyInstanceOf(SshConnectorException.class)
                .hasMessageStartingWith(
                        "The SSH library offers no cipher or signature algorithm besides CBC and SHA-1");

        org.apache.sshd.client.SshClient sha1Only = org.apache.sshd.client.SshClient.setUpDefaultClient();
        sha1Only.setSignatureFactories(List.of(BuiltinSignatures.rsa));
        assertThatThrownBy(() -> SshServer.restrictAlgorithms(sha1Only))
                .isExactlyInstanceOf(SshConnectorException.class)
                .hasMessageContaining("refuses those");
    }

    @Test
    void aServerThatOffersOnlyCbcCiphersIsRefused() throws Exception {
        List<NamedFactory<Cipher>> cbc =
                List.of(BuiltinCiphers.aes128cbc, BuiltinCiphers.aes192cbc, BuiltinCiphers.aes256cbc);

        assertRefusedInNegotiation(ecKey(), server -> server.setCipherFactories(cbc));
    }

    @Test
    void aServerThatSignsOnlyWithSha1SshRsaIsRefused() throws Exception {
        List<NamedFactory<Signature>> sha1 = List.of(BuiltinSignatures.rsa);

        assertRefusedInNegotiation(rsaKey(), server -> server.setSignatureFactories(sha1));
    }
}
