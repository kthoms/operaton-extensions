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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Cascades and hostile inputs of {@link SshServer} against the real OpenSSH server: the connection
 * dropped under a running command, a timeout while stdin is still being written, a key the server
 * does not know, hostile arguments that must arrive literally.
 */
class SshServerAdversarialTest {

    @BeforeAll
    static void container() {
        SshContainerSupport.ensureStarted();
    }

    private static SshCommandResult run(SshServerConfig config, SshCommand command) {
        try (SshServer server = new SshServer("test", config)) {
            return server.execute(command);
        }
    }

    @Test
    void aConnectionDroppedUnderARunningCommandFailsLoudlyInsteadOfHanging() throws Exception {
        // The container is shared by every test class of the JVM, and commands abandoned on a timeout
        // (sleep 60) keep running there: only a process with a marker unique to this run identifies
        // this test's command, and only the sshd processes above it are this test's session.
        String sleep = "sleep " + ThreadLocalRandom.current().nextInt(100_000_000, 1_000_000_000);
        CompletableFuture<SshCommandResult> run = CompletableFuture.supplyAsync(() -> run(
                SshContainerSupport.demo(),
                new SshCommand("echo started; " + sleep, null, Duration.ofSeconds(100), null)));
        try {
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (SshContainerSupport.exec("sh", "-c", "pgrep -u demo -x -f '" + sleep + "' || true")
                    .isBlank()) {
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("the command never started on the server");
                }
                Thread.sleep(200);
            }
            // kill the sshd-session processes (monitor and session child) above this command; exit
            // code 4 (exec fails) when there is none, so the kill provably hit this session
            String killed = SshContainerSupport.exec(
                    "sh",
                    "-c",
                    "p=$(pgrep -u demo -x -f '" + sleep + "') || exit 3; s=''; while [ \"$p\" -gt 1 ]; do"
                            + " case \"$(tr '\\0' ' ' < /proc/$p/cmdline)\" in sshd-session*) s=\"$s $p\";; esac;"
                            + " p=$(awk '/^PPid:/{print $2}' /proc/$p/status); done;"
                            + " [ -n \"$s\" ] || exit 4; kill -KILL $s && echo $s");
            assertThat(killed.strip()).matches("\\d+(\\s+\\d+)*");
            long killedAt = System.nanoTime();

            // well below the command timeout of 100 s: the drop itself fails the call, not the timeout
            assertThatThrownBy(() -> run.get(30, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isInstanceOf(SshConnectorException.class)
                    .isNotInstanceOf(SshCommandTimeoutException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - killedAt)).isLessThan(Duration.ofSeconds(30));
        } finally {
            SshContainerSupport.exec("sh", "-c", "pkill -KILL -u demo -x -f '" + sleep + "' || true");
        }
    }

    @Test
    void aTimeoutWhileALargeStdinIsStillBeingWrittenStillFiresInTime() {
        byte[] stdin = new byte[32 * 1024 * 1024];
        long started = System.nanoTime();

        assertThatThrownBy(() ->
                        run(SshContainerSupport.demo(), new SshCommand("sleep 60", stdin, Duration.ofSeconds(3), null)))
                .isInstanceOf(SshCommandTimeoutException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(30));
    }

    @Test
    void aLargeStdinIsDeliveredCompletely() {
        byte[] stdin = "0123456789abcdef\n".repeat(200_000).getBytes(StandardCharsets.UTF_8);

        SshCommandResult result =
                run(SshContainerSupport.demo(), new SshCommand("wc -c", stdin, Duration.ofSeconds(60), null));

        assertThat(result.stdout().strip()).isEqualTo(String.valueOf(stdin.length));
    }

    @Test
    void aBackgroundProcessHoldingTheChannelOpenEndsInTheTimeoutNotInAHang() {
        long started = System.nanoTime();

        assertThatThrownBy(() -> run(
                        SshContainerSupport.demo(),
                        new SshCommand("(sleep 120 &) ; echo hi", null, Duration.ofSeconds(3), null)))
                .isInstanceOf(SshCommandTimeoutException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(30));
    }

    @Test
    void aKeyTheServerDoesNotKnowIsAnAuthenticationFailure() throws Exception {
        SshContainerSupport.exec("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", "/tmp/unauthorized");
        String key = SshContainerSupport.exec("cat", "/tmp/unauthorized");

        assertThatThrownBy(() -> run(SshContainerSupport.withKey(key, null), SshCommand.of("true")))
                .isInstanceOf(SshAuthenticationException.class)
                .hasMessageNotContaining("BEGIN");
    }

    @Test
    void anUnknownUserIsAnAuthenticationFailure() {
        SshServerConfig config = SshContainerSupport.demo();
        config.setUsername("nobody-here");

        assertThatThrownBy(() -> run(config, SshCommand.of("true"))).isInstanceOf(SshAuthenticationException.class);
    }

    @Test
    void invalidUtf8OutputDoesNotCrashTheCall() {
        SshCommandResult result = run(SshContainerSupport.demo(), SshCommand.of("printf 'a\\377\\376b'"));

        assertThat(result.exitCode()).isZero();
        assertThat(result.stdout()).startsWith("a").endsWith("b");
    }

    @Test
    void hostileArgumentsArriveLiterallyAndNothingIsExecuted() throws Exception {
        SshContainerSupport.exec("sh", "-c", "rm -f /tmp/pwned /tmp/pwned2 /tmp/pwned3; echo keep > /tmp/canary");
        List<String> hostile = List.of(
                "$(touch /tmp/pwned)",
                "`touch /tmp/pwned2`",
                "'; rm -rf /tmp/canary; touch /tmp/pwned3 #'",
                "\"; rm -rf /tmp/canary; \"",
                "a\nb\r\nc",
                "-n",
                "*",
                "~",
                "${IFS}x",
                "--",
                "\ttab");
        SshCommandResult result =
                run(SshContainerSupport.demo(), SshCommand.of(ShellQuoting.commandLine("printf '<%s>\\n'", hostile)));

        StringBuilder expected = new StringBuilder();
        hostile.forEach(h -> expected.append('<').append(h).append(">\n"));
        assertThat(result.stdout()).isEqualTo(expected.toString());
        // none of the hostile strings ran: no marker file, the canary still exists
        SshContainerSupport.exec(
                "sh",
                "-c",
                "test ! -e /tmp/pwned && test ! -e /tmp/pwned2 && test ! -e /tmp/pwned3 && test -e /tmp/canary");
    }
}
