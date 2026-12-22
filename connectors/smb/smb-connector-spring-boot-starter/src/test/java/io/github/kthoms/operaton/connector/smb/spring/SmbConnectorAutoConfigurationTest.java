/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.smb.SmbConnectorPlugin;
import io.github.kthoms.operaton.connector.smb.SmbServerRegistry;
import io.github.kthoms.operaton.connector.smb.delegate.SmbPutDelegate;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SmbConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.smb.";

    /** A real embedded engine: the poller beans get the engine's own runtime service. */
    private static ProcessEngine engine;

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SmbConnectorAutoConfiguration.class))
            .withBean(RuntimeService.class, () -> engine.getRuntimeService());

    @BeforeAll
    static void startEngine() {
        engine = new StandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:smb-starter;DB_CLOSE_DELAY=1000")
                .setDatabaseSchemaUpdate("true")
                .setJobExecutorActivate(false)
                .buildProcessEngine();
    }

    @AfterAll
    static void stopEngine() {
        engine.close();
    }

    private static String[] server() {
        return new String[] {
            P + "servers.partner.host=127.0.0.1",
            P + "servers.partner.port=4450",
            P + "servers.partner.share=exchange",
            P + "servers.partner.domain=CORP",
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
            assertThat(context).hasSingleBean(SmbConnectorPlugin.class).hasSingleBean(SmbPutDelegate.class);
            var config = context.getBean(SmbServerRegistry.class).server(null).config();
            assertThat(config.getHost()).isEqualTo("127.0.0.1");
            assertThat(config.getPort()).isEqualTo(4450);
            assertThat(config.getShare()).isEqualTo("exchange");
            assertThat(config.getDomain()).isEqualTo("CORP");
            assertThat(config.getPassword())
                    .as("the public view hides the password")
                    .isNull();
            assertThat(config.getMaxDownloadBytes()).isEqualTo(2048);
            assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
            assertThat(config.getMinDialect()).isEqualTo("3.0");
            assertThat(config.isSigningRequired()).isTrue();
            assertThat(config.isEncryptData()).isFalse();
            assertThat(config.isAllowSmb2()).isFalse();
        });
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        runner.withPropertyValues(server())
                .run(context -> assertThat(
                                context.getBean(SmbServerRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(server())
                .withPropertyValues(P + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(SmbServerRegistry.class).stringVariableLimit())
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
                                P + "inbound.orders.claim-timeout=PT3H",
                                P + "inbound.off.enabled=false"))
                .toArray(String[]::new);
        runner.withPropertyValues(props).run(context -> {
            SmbInboundPollers pollers = context.getBean(SmbInboundPollers.class);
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
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No SMB server configured"));
    }

    @Test
    void bindsTheSecuritySettings() {
        runner.withPropertyValues(server())
                .withPropertyValues(
                        P + "servers.partner.min-dialect=3.1.1",
                        P + "servers.partner.signing-required=true",
                        P + "servers.partner.encrypt-data=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var config = context.getBean(SmbServerRegistry.class)
                            .server(null)
                            .config();
                    assertThat(config.getMinDialect()).isEqualTo("3.1.1");
                    assertThat(config.isEncryptData()).isTrue();
                });
    }

    @Test
    void refusesToStartWithInvalidServerSettings() {
        runner.withPropertyValues(P + "servers.partner.host=h", P + "servers.partner.username=u")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("share is required"));
        runner.withPropertyValues(
                        P + "servers.partner.host=h", P + "servers.partner.share=s", P + "servers.partner.username=u")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("password is required"));
        runner.withPropertyValues(server())
                .withPropertyValues(P + "servers.partner.min-dialect=2.1")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("allow-smb2=true"));
        runner.withPropertyValues(server())
                .withPropertyValues(P + "servers.partner.max-download-bytes=0")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("max-download-bytes"));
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
                .run(context -> assertThat(context).doesNotHaveBean(SmbConnectorPlugin.class));
    }
}
