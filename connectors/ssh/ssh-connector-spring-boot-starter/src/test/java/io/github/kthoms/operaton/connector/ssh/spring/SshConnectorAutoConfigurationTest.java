/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.ssh.SshConnectorPlugin;
import io.github.kthoms.operaton.connector.ssh.SshServerRegistry;
import io.github.kthoms.operaton.connector.ssh.delegate.SshExecDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SshConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.ssh.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SshConnectorAutoConfiguration.class));

    private static String[] server() {
        return new String[] {
            P + "servers.web.host=web-01.example",
            P + "servers.web.port=2222",
            P + "servers.web.username=deployer",
            P + "servers.web.password=pw",
            P + "servers.web.host-key-fingerprint=SHA256:nFc1IDLkUNJYCtbPpd3+B5bJY7u/7b1IeVn6MSpf6aU",
            P + "servers.web.command-timeout=PT30M",
            P + "string-variable-limit=4000",
            P + "servers.web.max-output-bytes=2500",
            P + "servers.web.connect-timeout=PT3S",
            P + "servers.web.heartbeat-interval=PT20S",
            P + "servers.web.heartbeat-max-missed=5"
        };
    }

    @Test
    void bindsServersAndRegistersPluginAndDelegate() {
        runner.withPropertyValues(server()).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SshConnectorPlugin.class).hasSingleBean(SshExecDelegate.class);
            assertThat(context).hasBean("sshExecDelegate");
            var settings = context.getBean(SshServerRegistry.class).server(null).settings();
            assertThat(settings.host()).isEqualTo("web-01.example");
            assertThat(settings.port()).isEqualTo(2222);
            assertThat(settings.passwordAuthentication()).isTrue();
            assertThat(settings.commandTimeout()).isEqualTo(Duration.ofMinutes(30));
            assertThat(settings.maxOutputBytes()).isEqualTo(2500);
            assertThat(settings.stringVariableLimit()).isEqualTo(4000);
            assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(3));
            assertThat(settings.heartbeatInterval()).isEqualTo(Duration.ofSeconds(20));
            assertThat(settings.heartbeatMaxMissed()).isEqualTo(5);
        });
    }

    @Test
    void refusesToStartWithoutServers() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No SSH server configured"));
    }

    @Test
    void refusesToStartWithoutHostKeyVerification() {
        runner.withPropertyValues(P + "servers.web.host=h", P + "servers.web.username=u", P + "servers.web.password=pw")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("host key verification is mandatory"));
    }

    @Test
    void refusesToStartWithAnOutputCapAbove1MiB() {
        runner.withPropertyValues(server())
                .withPropertyValues(P + "servers.web.max-output-bytes=1048577")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("max-output-bytes must be between 1 and 1048576"));
    }

    @Test
    void theStringVariableLimitDefaultsTo2000AndTheOutputCapTo64KiBIndependentlyOfIt() {
        String[] defaults = java.util.Arrays.stream(server())
                .filter(p -> !p.contains("max-output-bytes") && !p.contains("string-variable-limit"))
                .toArray(String[]::new);
        runner.withPropertyValues(defaults).run(context -> {
            var settings = context.getBean(SshServerRegistry.class).server(null).settings();
            assertThat(settings.stringVariableLimit()).isEqualTo(2000);
            assertThat(settings.maxOutputBytes()).isEqualTo(65536);
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aStringVariableLimitOutsideOneTo4000StopsTheApplication(int limit) {
        String[] defaults = java.util.Arrays.stream(server())
                .filter(p -> !p.contains("string-variable-limit"))
                .toArray(String[]::new);
        runner.withPropertyValues(defaults)
                .withPropertyValues(P + "string-variable-limit=" + limit)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(SshConnectorPlugin.class));
    }
}
