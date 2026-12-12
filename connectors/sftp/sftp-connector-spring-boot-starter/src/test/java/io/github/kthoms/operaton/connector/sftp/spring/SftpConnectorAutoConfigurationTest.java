/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.kthoms.operaton.connector.sftp.SftpConnectorPlugin;
import io.github.kthoms.operaton.connector.sftp.SftpServerRegistry;
import io.github.kthoms.operaton.connector.sftp.delegate.SftpPutDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SftpConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.sftp.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SftpConnectorAutoConfiguration.class))
            .withBean(RuntimeService.class, () -> mock(RuntimeService.class));

    private static String[] server() {
        return new String[] {
            P + "servers.partner.host=sftp.example.org",
            P + "servers.partner.port=2222",
            P + "servers.partner.username=orders",
            P + "servers.partner.password=pw",
            P + "servers.partner.host-key-fingerprint=SHA256:nFc1IDLkUNJYCtbPpd3+B5bJY7u/7b1IeVn6MSpf6aU",
            P + "servers.partner.max-download-bytes=2048",
            P + "servers.partner.connect-timeout=PT3S"
        };
    }

    @Test
    void bindsServersAndRegistersPluginAndDelegates() {
        runner.withPropertyValues(server()).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SftpConnectorPlugin.class).hasSingleBean(SftpPutDelegate.class);
            var config = context.getBean(SftpServerRegistry.class).server(null).config();
            assertThat(config.getHost()).isEqualTo("sftp.example.org");
            assertThat(config.getPort()).isEqualTo(2222);
            assertThat(config.getMaxDownloadBytes()).isEqualTo(2048);
            assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
            assertThat(config.isStrictHostKeyChecking()).isTrue();
        });
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        runner.withPropertyValues(server())
                .run(context -> assertThat(
                                context.getBean(SftpServerRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(server())
                .withPropertyValues(P + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(SftpServerRegistry.class).stringVariableLimit())
                        .isEqualTo(4000));
        for (String value : new String[] {"0", "-1", "4001"}) {
            runner.withPropertyValues(server())
                    .withPropertyValues(P + "string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    @Test
    void buildsAndStartsTheConfiguredPollersAndStopsThem() {
        String[] props = java.util.stream.Stream.concat(
                        java.util.Arrays.stream(server()),
                        java.util.stream.Stream.of(
                                P + "inbound.orders.directory=/in",
                                P + "inbound.orders.glob=*.csv",
                                P + "inbound.orders.completion=move",
                                P + "inbound.orders.processed-directory=/archive",
                                P + "inbound.orders.process-definition-key=order-import",
                                P + "inbound.orders.poll-interval=PT1H",
                                P + "inbound.off.enabled=false"))
                .toArray(String[]::new);
        runner.withPropertyValues(props).run(context -> {
            SftpInboundPollers pollers = context.getBean(SftpInboundPollers.class);
            assertThat(pollers.getPollers()).hasSize(1);
            assertThat(pollers.isRunning()).isTrue();
            assertThat(pollers.getPollers().get(0).isRunning()).isTrue();
            var poller = pollers.getPollers().get(0);
            context.close();
            assertThat(poller.isRunning()).isFalse();
        });
    }

    @Test
    void refusesToStartWithoutServers() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No SFTP server configured"));
    }

    @Test
    void refusesToStartWithoutHostKeyVerification() {
        runner.withPropertyValues(
                        P + "servers.partner.host=h",
                        P + "servers.partner.username=u",
                        P + "servers.partner.password=pw")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("host key verification is on"));
    }

    @Test
    void refusesToStartWithAnInvalidPoller() {
        String[] props = java.util.stream.Stream.concat(
                        java.util.Arrays.stream(server()),
                        java.util.stream.Stream.of(P + "inbound.orders.directory=/in"))
                .toArray(String[]::new);
        runner.withPropertyValues(props)
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("processDefinitionKey"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(SftpConnectorPlugin.class));
    }
}
