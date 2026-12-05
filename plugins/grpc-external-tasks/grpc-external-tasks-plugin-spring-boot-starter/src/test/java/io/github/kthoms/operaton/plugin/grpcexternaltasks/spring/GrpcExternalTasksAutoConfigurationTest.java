/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcAuthenticator;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcExternalTasksPlugin;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcExternalTasksSettings;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GrpcExternalTasksAutoConfigurationTest {

    private static final String P = "operaton.extensions.plugin.grpc-external-tasks.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GrpcExternalTasksAutoConfiguration.class))
            .withPropertyValues(P + "bearer-tokens.worker=a-token-of-at-least-16-chars");

    @Test
    void registersThePluginWithTheBoundProperties() {
        runner.withPropertyValues(
                        P + "host=0.0.0.0",
                        P + "port=9191",
                        P + "allow-insecure-transport=true",
                        P + "auto-start=false",
                        P + "tls.key-store=/etc/ssl/server.p12",
                        P + "tls.key-store-password=secret",
                        P + "tls.store-type=JKS",
                        P + "tls.ca-certificate=/etc/ssl/ca.pem",
                        P + "tls.client-auth=require",
                        P + "client-certificate-authentication=true",
                        P + "allow-without-authorization=true",
                        P + "max-inbound-message-bytes=1000000",
                        P + "max-tasks-per-request=50",
                        P + "max-pending-requests=200",
                        P + "max-pending-requests-per-stream=4",
                        P + "max-lock-duration-millis=60000",
                        P + "max-binary-variable-bytes=2000",
                        P + "poll-interval-millis=2500",
                        P + "worker-threads=3",
                        P + "shutdown-timeout-millis=5000",
                        P + "allowed-object-types=a.B,c.D")
                .run(context -> {
                    assertThat(context).hasSingleBean(GrpcExternalTasksPlugin.class);
                    GrpcExternalTasksSettings s =
                            context.getBean(GrpcExternalTasksPlugin.class).settings();
                    assertThat(s.host()).isEqualTo("0.0.0.0");
                    assertThat(s.port()).isEqualTo(9191);
                    assertThat(s.tls().keyStore()).isEqualTo("/etc/ssl/server.p12");
                    assertThat(s.tls().keyStorePassword()).isEqualTo("secret");
                    assertThat(s.tls().storeType()).isEqualTo("JKS");
                    assertThat(s.tls().caCertificate()).isEqualTo("/etc/ssl/ca.pem");
                    assertThat(s.tls().clientAuth()).isEqualTo(GrpcExternalTasksSettings.ClientAuth.REQUIRE);
                    assertThat(s.bearerTokens()).containsEntry("worker", "a-token-of-at-least-16-chars");
                    assertThat(s.clientCertificateAuthentication()).isTrue();
                    assertThat(s.allowWithoutAuthorization()).isTrue();
                    assertThat(s.maxInboundMessageBytes()).isEqualTo(1_000_000);
                    assertThat(s.maxTasksPerRequest()).isEqualTo(50);
                    assertThat(s.maxPendingRequests()).isEqualTo(200);
                    assertThat(s.maxPendingRequestsPerStream()).isEqualTo(4);
                    assertThat(s.maxLockDurationMillis()).isEqualTo(60_000);
                    assertThat(s.maxBinaryVariableBytes()).isEqualTo(2000);
                    assertThat(s.pollIntervalMillis()).isEqualTo(2500);
                    assertThat(s.workerThreads()).isEqualTo(3);
                    assertThat(s.shutdownTimeoutMillis()).isEqualTo(5000);
                    assertThat(s.allowedObjectTypes()).containsExactlyInAnyOrder("a.B", "c.D");
                    assertThat(context.getBean(GrpcExternalTasksPlugin.class).getPort())
                            .isEqualTo(-1);
                });
    }

    @Test
    void theDefaultsAreTheSafeOnes() {
        runner.run(context -> {
            GrpcExternalTasksSettings s =
                    context.getBean(GrpcExternalTasksPlugin.class).settings();
            assertThat(s.host()).isEqualTo("127.0.0.1");
            assertThat(s.port()).isEqualTo(9090);
            assertThat(s.tls().enabled()).isFalse();
            assertThat(s.allowAnonymous()).isFalse();
            assertThat(s.allowWithoutAuthorization()).isFalse();
            assertThat(s.allowInsecureTransport()).isFalse();
            assertThat(s.allowedObjectTypes()).isEmpty();
        });
    }

    @Test
    void anInvalidConfigurationFailsTheContextAtStartup() {
        runner.withPropertyValues(P + "max-pending-requests=0")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalArgumentException.class)
                        .hasRootCauseMessage("maxPendingRequests must be between 1 and 100000 but is 0"));
        runner.withPropertyValues(P + "tls.client-auth=sometimes")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining(
                                "tls.clientAuth must be none, optional or require but is 'sometimes'"));
        runner.withPropertyValues(P + "host=0.0.0.0")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseMessage(
                                "host '0.0.0.0' is not a loopback address and TLS is off: credentials and variables would"
                                        + " cross the network in clear text. Configure tls.keyStore, bind to 127.0.0.1, or set"
                                        + " allowInsecureTransport=true if TLS ends in front of the server."));
    }

    @Test
    void yourAuthenticatorBeansAreHandedToThePlugin() {
        GrpcAuthenticator mine = request -> Optional.empty();
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(GrpcExternalTasksAutoConfiguration.class))
                .withBean("mine", GrpcAuthenticator.class, () -> mine)
                .run(context -> {
                    // only the custom authenticator authenticates: the plugin accepts that configuration
                    GrpcExternalTasksPlugin plugin = context.getBean(GrpcExternalTasksPlugin.class);
                    StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
                    cfg.setAuthorizationEnabled(true);
                    plugin.preInit(cfg);
                });
    }

    @Test
    void withoutAnyAuthenticationTheEngineStartIsRefused() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(GrpcExternalTasksAutoConfiguration.class))
                .run(context -> {
                    GrpcExternalTasksPlugin plugin = context.getBean(GrpcExternalTasksPlugin.class);
                    StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
                    cfg.setAuthorizationEnabled(true);
                    org.assertj.core.api.Assertions.assertThatThrownBy(() -> plugin.preInit(cfg))
                            .isInstanceOf(IllegalStateException.class)
                            .hasMessageContaining("No way to authenticate gRPC callers");
                });
    }

    @Test
    void backsOffWhenDisabledOrForAUserDefinedPlugin() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(GrpcExternalTasksPlugin.class));
        GrpcExternalTasksPlugin own = new GrpcExternalTasksPlugin();
        runner.withBean(GrpcExternalTasksPlugin.class, () -> own)
                .run(context -> assertThat(context.getBean(GrpcExternalTasksPlugin.class))
                        .isSameAs(own));
    }
}
