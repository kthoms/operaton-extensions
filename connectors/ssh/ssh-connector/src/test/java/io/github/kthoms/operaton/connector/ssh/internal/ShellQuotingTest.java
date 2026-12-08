/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ssh.SshConnectorException;
import java.util.List;
import org.junit.jupiter.api.Test;

class ShellQuotingTest {

    @Test
    void quotesEveryArgumentAsOneWord() {
        assertThat(ShellQuoting.quote("plain")).isEqualTo("'plain'");
        assertThat(ShellQuoting.quote("")).isEqualTo("''");
        assertThat(ShellQuoting.quote("it's")).isEqualTo("'it'\\''s'");
        assertThat(ShellQuoting.quote("$(reboot); `id`")).isEqualTo("'$(reboot); `id`'");
        assertThat(ShellQuoting.commandLine("deploy", List.of("1.2.3", "a b"))).isEqualTo("deploy '1.2.3' 'a b'");
        assertThat(ShellQuoting.commandLine("uptime", List.of())).isEqualTo("uptime");
    }

    @Test
    void quotesNewlinesEmptyStringsAndLeadingDashesLiterally() {
        // a newline stays inside the quotes: one word, not a second command
        assertThat(ShellQuoting.quote("a\nb; id")).isEqualTo("'a\nb; id'");
        assertThat(ShellQuoting.quote("\r\n")).isEqualTo("'\r\n'");
        // an empty argument is still one (empty) word, not dropped
        assertThat(ShellQuoting.commandLine("cmd", List.of(""))).isEqualTo("cmd ''");
        // quoting does not stop an option: '-rf' reaches the command as -rf, hence '--' in the README
        assertThat(ShellQuoting.quote("-rf")).isEqualTo("'-rf'");
        assertThat(ShellQuoting.commandLine("rm --", List.of("-rf"))).isEqualTo("rm -- '-rf'");
    }

    @Test
    void refusesANulCharacter() {
        assertThatThrownBy(() -> ShellQuoting.quote("a\0b"))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageContaining("NUL");
        assertThatThrownBy(() -> ShellQuoting.commandLine("echo", List.of("ok", "\0")))
                .isInstanceOf(SshConnectorException.class)
                .hasMessage("An argument contains a NUL character, which no shell can pass on");
    }
}
