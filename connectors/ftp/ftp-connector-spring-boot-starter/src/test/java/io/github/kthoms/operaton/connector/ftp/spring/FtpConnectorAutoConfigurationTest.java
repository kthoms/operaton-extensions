/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.kthoms.operaton.connector.ftp.FtpConnectorPlugin;
import io.github.kthoms.operaton.connector.ftp.FtpServerConfig;
import io.github.kthoms.operaton.connector.ftp.FtpServerRegistry;
import io.github.kthoms.operaton.connector.ftp.delegate.FtpPutDelegate;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class FtpConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.ftp.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FtpConnectorAutoConfiguration.class))
            .withBean(RuntimeService.class, () -> mock(RuntimeService.class));

    private static String[] server() {
        return new String[] {
            P + "servers.partner.host=ftp.example.org",
            P + "servers.partner.port=2222",
            P + "servers.partner.username=orders",
            P + "servers.partner.password=pw",
            P + "servers.partner.max-download-bytes=2048",
            P + "servers.partner.connect-timeout=PT3S"
        };
    }

    @Test
    void bindsServersAndRegistersPluginAndDelegates() {
        runner.withPropertyValues(server()).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(FtpConnectorPlugin.class).hasSingleBean(FtpPutDelegate.class);
            var config = context.getBean(FtpServerRegistry.class).server(null).config();
            assertThat(config.getHost()).isEqualTo("ftp.example.org");
            assertThat(config.getPort()).isEqualTo(2222);
            assertThat(config.getMaxDownloadBytes()).isEqualTo(2048);
            assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
            // TLS with certificate and host name verification is the default
            assertThat(config.getSecurity()).isEqualTo(FtpServerConfig.Security.EXPLICIT_TLS);
            assertThat(config.isVerifyHostname()).isTrue();
            assertThat(config.isAllowPlainFtp()).isFalse();
            assertThat(config.isPassiveMode()).isTrue();
        });
    }

    @Test
    void bindsEveryServerProperty(@TempDir Path dir) throws Exception {
        // an empty but valid JKS trust store
        Path trustStore = dir.resolve("trust.jks");
        java.security.KeyStore keyStore = java.security.KeyStore.getInstance("JKS");
        keyStore.load(null, null);
        try (var out = Files.newOutputStream(trustStore)) {
            keyStore.store(out, "changeit".toCharArray());
        }
        runner.withPropertyValues(
                        P + "servers.partner.host=ftp.example.org",
                        P + "servers.partner.port=990",
                        P + "servers.partner.username=orders",
                        P + "servers.partner.password=pw",
                        P + "servers.partner.security=implicit-tls",
                        P + "servers.partner.trust-store=" + trustStore,
                        P + "servers.partner.trust-store-password=changeit",
                        P + "servers.partner.trust-store-type=JKS",
                        P + "servers.partner.verify-hostname=false",
                        P + "servers.partner.passive-mode=false",
                        P + "servers.partner.mlsd=false",
                        P + "servers.partner.system-key=NT",
                        P + "servers.partner.server-time-zone=Europe/Berlin",
                        P + "servers.partner.control-encoding=ISO-8859-1",
                        P + "servers.partner.connect-timeout=PT3S",
                        P + "servers.partner.operation-timeout=PT4S",
                        P + "servers.partner.call-timeout=PT20M",
                        P + "servers.partner.max-download-bytes=2048",
                        P + "servers.partner.max-list-entries=7",
                        P + "servers.partner.max-directory-entries=8")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    FtpServerConfig config = context.getBean(FtpServerRegistry.class)
                            .server("partner")
                            .config();
                    assertThat(config.getHost()).isEqualTo("ftp.example.org");
                    assertThat(config.getPort()).isEqualTo(990);
                    assertThat(config.getUsername()).isEqualTo("orders");
                    assertThat(config.getSecurity()).isEqualTo(FtpServerConfig.Security.IMPLICIT_TLS);
                    assertThat(config.getTrustStore()).isEqualTo(trustStore.toString());
                    assertThat(config.getTrustStoreType()).isEqualTo("JKS");
                    assertThat(config.isVerifyHostname()).isFalse();
                    assertThat(config.isPassiveMode()).isFalse();
                    assertThat(config.isMlsd()).isFalse();
                    assertThat(config.getSystemKey()).isEqualTo("NT");
                    assertThat(config.getServerTimeZone()).isEqualTo("Europe/Berlin");
                    assertThat(config.getControlEncoding()).isEqualTo("ISO-8859-1");
                    assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(config.getOperationTimeout()).isEqualTo(Duration.ofSeconds(4));
                    assertThat(config.getCallTimeout()).isEqualTo(Duration.ofMinutes(20));
                    assertThat(config.getMaxDownloadBytes()).isEqualTo(2048);
                    assertThat(config.getMaxListEntries()).isEqualTo(7);
                    assertThat(config.getMaxDirectoryEntries()).isEqualTo(8);
                    // the public view carries no secrets
                    assertThat(config.getPassword()).isNull();
                    assertThat(config.getTrustStorePassword()).isNull();
                });
    }

    @Test
    void bindsPlainFtpOnlyWithTheExplicitPermission() {
        runner.withPropertyValues(
                        P + "servers.local.host=localhost",
                        P + "servers.local.username=u",
                        P + "servers.local.password=pw",
                        P + "servers.local.security=none",
                        P + "servers.local.allow-plain-ftp=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    FtpServerConfig config = context.getBean(FtpServerRegistry.class)
                            .server("local")
                            .config();
                    assertThat(config.getSecurity()).isEqualTo(FtpServerConfig.Security.NONE);
                    assertThat(config.isAllowPlainFtp()).isTrue();
                    assertThat(config.effectivePort()).isEqualTo(21);
                });
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        runner.withPropertyValues(server())
                .run(context -> assertThat(
                                context.getBean(FtpServerRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(server())
                .withPropertyValues(P + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(FtpServerRegistry.class).stringVariableLimit())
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
            FtpInboundPollers pollers = context.getBean(FtpInboundPollers.class);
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
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No FTP server configured"));
    }

    @Test
    void refusesToStartWithPlainFtpUnlessAllowed() {
        runner.withPropertyValues(
                        P + "servers.partner.host=h",
                        P + "servers.partner.username=u",
                        P + "servers.partner.password=pw",
                        P + "servers.partner.security=none")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("allow-plain-ftp=true"));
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
                .run(context -> assertThat(context).doesNotHaveBean(FtpConnectorPlugin.class));
    }
}
