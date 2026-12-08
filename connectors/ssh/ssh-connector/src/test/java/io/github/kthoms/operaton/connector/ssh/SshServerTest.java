/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ssh.internal.ShellQuoting;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** {@link SshServer} against a real OpenSSH server: authentication, host keys, exit codes, limits. */
class SshServerTest {

    @BeforeAll
    static void container() {
        SshContainerSupport.ensureStarted();
    }

    private static SshCommandResult run(SshServerConfig config, SshCommand command) {
        try (SshServer server = new SshServer("test", config)) {
            return server.execute(command);
        }
    }

    private static SshServerConfig demo(Consumer<SshServerConfig> change) {
        SshServerConfig config = SshContainerSupport.demo();
        change.accept(config);
        return config;
    }

    @Test
    void runsACommandWithPasswordAndPinnedFingerprint() {
        SshCommandResult result = run(SshContainerSupport.demo(), SshCommand.of("echo hello; echo oops >&2; whoami"));

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).isEqualTo("hello\ndemo\n");
        assertThat(result.stderr()).isEqualTo("oops\n");
        assertThat(result.duration()).isPositive();
    }

    @Test
    void acceptsTheMd5Fingerprint() {
        SshCommandResult result =
                run(demo(c -> c.setHostKeyFingerprint(SshContainerSupport.fingerprintMd5())), SshCommand.of("true"));

        assertThat(result.exitCode()).isZero();
    }

    @Test
    void runsWithAPlainKeyAndKnownHosts() {
        SshCommandResult result =
                run(SshContainerSupport.withKey(SshContainerSupport.plainPrivateKey(), null), SshCommand.of("whoami"));

        assertThat(result.stdout()).isEqualTo("demo\n");
    }

    @Test
    void runsWithAnEncryptedKeyFromAFile() throws Exception {
        java.nio.file.Path keyFile = java.nio.file.Files.createTempFile("id_ed25519", "");
        keyFile.toFile().deleteOnExit();
        java.nio.file.Files.writeString(keyFile, SshContainerSupport.encryptedPrivateKey());

        SshCommandResult result = run(
                SshContainerSupport.withKey(keyFile.toString(), SshContainerSupport.KEY_PASSPHRASE),
                SshCommand.of("whoami"));

        assertThat(result.stdout()).isEqualTo("demo\n");
    }

    @Test
    void refusesAWrongPasswordWithoutRetrying() {
        assertThatThrownBy(() -> run(demo(c -> c.setPassword("wrong")), SshCommand.of("true")))
                .isInstanceOf(SshAuthenticationException.class)
                .hasMessageContaining("Authentication to SSH server 'test'")
                .hasMessageNotContaining("wrong");
    }

    @Test
    void refusesAHostKeyThatDoesNotMatchTheFingerprint() {
        String foreign = SshContainerSupport.foreignFingerprint();

        assertThatThrownBy(() -> run(demo(c -> c.setHostKeyFingerprint(foreign)), SshCommand.of("true")))
                .isInstanceOf(SshHostKeyException.class)
                .hasMessageContaining("does not match host-key-fingerprint")
                .hasMessageContaining(SshContainerSupport.fingerprint())
                .hasMessageContaining(foreign)
                .hasMessageNotContaining(SshContainerSupport.PASSWORD + ")");
    }

    @Test
    void refusesAHostKeyThatDiffersFromKnownHosts() throws Exception {
        String knownHosts = SshContainerSupport.knownHostsWith(SshContainerSupport.foreignPublicKeyLine())
                .toString();
        SshServerConfig config = SshContainerSupport.withKey(SshContainerSupport.plainPrivateKey(), null);
        config.setKnownHosts(knownHosts);

        assertThatThrownBy(() -> run(config, SshCommand.of("true")))
                .isInstanceOf(SshHostKeyException.class)
                .hasMessageContaining("is not trusted");
    }

    @Test
    void refusesAHostWithoutAKnownHostsEntry() throws Exception {
        java.nio.file.Path empty = java.nio.file.Files.createTempFile("known_hosts", "");
        empty.toFile().deleteOnExit();
        SshServerConfig config = SshContainerSupport.withKey(SshContainerSupport.plainPrivateKey(), null);
        config.setKnownHosts(empty.toString());

        assertThatThrownBy(() -> run(config, SshCommand.of("true")))
                .isInstanceOf(SshHostKeyException.class)
                .hasMessageContaining("has no entry there");
    }

    @Test
    void failsLoudlyWhenTheServerCannotBeReached() {
        SshServerConfig config = demo(c -> {
            c.setHost("127.0.0.1");
            c.setPort(1);
            c.setConnectTimeout(Duration.ofSeconds(2));
        });

        assertThatThrownBy(() -> run(config, SshCommand.of("true")))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageContaining("Cannot connect to SSH server 'test' (demo@127.0.0.1:1)");
    }

    @Test
    void returnsANonZeroExitCodeWithStderr() {
        SshCommandResult result = run(SshContainerSupport.demo(), SshCommand.of("echo broken >&2; exit 3"));

        assertThat(result.exitCode()).isEqualTo(3);
        assertThat(result.stderr()).isEqualTo("broken\n");
    }

    @Test
    void passesStdinAndSendsEndOfFile() {
        SshCommandResult result = run(
                SshContainerSupport.demo(),
                new SshCommand("tr a-z A-Z", "hello\nwörld\n".getBytes(StandardCharsets.UTF_8), null, null));

        assertThat(result.stdout()).isEqualTo("HELLO\nWöRLD\n");
    }

    @Test
    void aCommandThatReadsStdinGetsEndOfFileWithoutInput() {
        SshCommandResult result =
                run(SshContainerSupport.demo(), new SshCommand("cat; echo done", null, Duration.ofSeconds(30), null));

        assertThat(result.stdout()).isEqualTo("done\n");
    }

    @Test
    void quotedArgumentsReachTheCommandUnchanged() {
        List<String> arguments =
                List.of("plain", "with space", "it's", "$HOME", "; rm -rf /tmp/x", "back\\slash", "", "line\nbreak");
        SshCommandResult result =
                run(SshContainerSupport.demo(), SshCommand.of(ShellQuoting.commandLine("printf '<%s>\\n'", arguments)));

        assertThat(result.stdout())
                .isEqualTo(
                        "<plain>\n<with space>\n<it's>\n<$HOME>\n<; rm -rf /tmp/x>\n<back\\slash>\n<>\n<line\nbreak>\n");
    }

    @Test
    void aCommandThatRunsTooLongFailsAfterItsTimeout() {
        long started = System.nanoTime();

        assertThatThrownBy(() ->
                        run(SshContainerSupport.demo(), new SshCommand("sleep 60", null, Duration.ofSeconds(2), null)))
                .isInstanceOf(SshCommandTimeoutException.class)
                .hasMessageContaining("did not finish within PT2S");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(30));
    }

    @Test
    void theServerCommandTimeoutApplies() {
        SshServerConfig config = demo(c -> c.setCommandTimeout(Duration.ofSeconds(2)));

        assertThatThrownBy(() -> run(config, SshCommand.of("sleep 60"))).isInstanceOf(SshCommandTimeoutException.class);
    }

    @Test
    void aCallCannotExtendTheServerTimeoutOrOutputCap() {
        SshServerConfig config = demo(c -> {
            c.setCommandTimeout(Duration.ofSeconds(10));
            c.setMaxOutputBytes(100);
        });

        assertThatThrownBy(() -> run(config, new SshCommand("true", null, Duration.ofSeconds(11), null)))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageContaining("exceeds the command-timeout PT10S");
        assertThatThrownBy(() -> run(config, new SshCommand("true", null, null, 101)))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageContaining("exceeds the max-output-bytes 100");
        assertThatThrownBy(() -> run(config, new SshCommand("true", null, Duration.ZERO, null)))
                .hasMessageContaining("timeout must be a positive duration");
        assertThatThrownBy(() -> run(config, new SshCommand("true", null, null, 0)))
                .hasMessageContaining("maxOutputBytes must be positive");
    }

    @Test
    void outputUpToTheCapIsReturnedAndOneByteMoreFails() {
        SshServerConfig config = demo(c -> c.setMaxOutputBytes(100));

        SshCommandResult exact = run(config, SshCommand.of("head -c 100 /dev/zero | tr '\\0' x"));
        assertThat(exact.stdout()).hasSize(100);

        assertThatThrownBy(() -> run(config, SshCommand.of("head -c 101 /dev/zero | tr '\\0' x")))
                .isInstanceOfSatisfying(SshOutputTooLargeException.class, e -> {
                    assertThat(e.getStream()).isEqualTo("stdout");
                    assertThat(e.getLimit()).isEqualTo(100);
                })
                .hasMessageContaining("wrote more than 100 bytes to stdout");
        assertThatThrownBy(() -> run(config, SshCommand.of("head -c 101 /dev/zero | tr '\\0' x >&2")))
                .isInstanceOfSatisfying(
                        SshOutputTooLargeException.class,
                        e -> assertThat(e.getStream()).isEqualTo("stderr"));
    }

    @Test
    void anEndlessOutputIsStoppedAtTheCapInsteadOfRunningIntoTheTimeout() {
        SshServerConfig config = demo(c -> c.setMaxOutputBytes(1000));
        long started = System.nanoTime();

        assertThatThrownBy(() -> run(config, SshCommand.of("yes"))).isInstanceOf(SshOutputTooLargeException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(60));
    }

    @Test
    void aCommandKilledByASignalHasNoExitCodeAndFails() {
        assertThatThrownBy(() -> run(SshContainerSupport.demo(), SshCommand.of("kill -KILL $$")))
                .isInstanceOfSatisfying(
                        SshCommandFailedException.class,
                        e -> assertThat(e.getExitCode()).isNull())
                .hasMessageContaining("ended without an exit code")
                .hasMessageContaining("KILL");
    }

    @Test
    void aClosedServerRefusesCommands() {
        SshServer server = new SshServer("test", SshContainerSupport.demo());
        server.close();

        assertThatThrownBy(() -> server.execute(SshCommand.of("true")))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageContaining("is closed");
    }

    @Test
    void oneServerRunsConcurrentCommands() throws Exception {
        try (SshServer server = new SshServer("test", SshContainerSupport.demo())) {
            List<java.util.concurrent.CompletableFuture<SshCommandResult>> runs = java.util.stream.IntStream.range(0, 4)
                    .mapToObj(i -> java.util.concurrent.CompletableFuture.supplyAsync(
                            () -> server.execute(SshCommand.of("sleep 1; echo " + i))))
                    .toList();
            for (int i = 0; i < runs.size(); i++) {
                assertThat(runs.get(i).get().stdout()).isEqualTo(i + "\n");
            }
        }
    }
}
