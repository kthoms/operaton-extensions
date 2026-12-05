/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** The configuration is validated before the engine starts, and an insecure setup is refused. */
class PluginConfigurationTest {

    private static final String TOKEN = "a-token-of-at-least-16-chars";

    private static GrpcExternalTasksPlugin secured() {
        GrpcExternalTasksPlugin plugin = new GrpcExternalTasksPlugin();
        plugin.setBearerTokens(Map.of("worker", TOKEN));
        return plugin;
    }

    private static StandaloneInMemProcessEngineConfiguration authorized() {
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setAuthorizationEnabled(true);
        return cfg;
    }

    @Test
    void theDefaultsAreTheDocumentedOnes() {
        GrpcExternalTasksSettings s = secured().settings();

        assertThat(s.host()).isEqualTo("127.0.0.1");
        assertThat(s.port()).isEqualTo(9090);
        assertThat(s.tls().enabled()).isFalse();
        assertThat(s.maxInboundMessageBytes()).isEqualTo(4 * 1024 * 1024);
        assertThat(s.maxTasksPerRequest()).isEqualTo(100);
        assertThat(s.maxPendingRequests()).isEqualTo(1000);
        assertThat(s.maxPendingRequestsPerStream()).isEqualTo(8);
        assertThat(s.maxLockDurationMillis()).isEqualTo(86_400_000L);
        assertThat(s.maxBinaryVariableBytes()).isEqualTo(4 * 1024 * 1024);
        assertThat(s.pollIntervalMillis()).isEqualTo(5000);
        assertThat(s.workerThreads()).isEqualTo(8);
        assertThat(s.shutdownTimeoutMillis()).isEqualTo(10_000);
        assertThat(s.allowedObjectTypes()).isEmpty();
        assertThat(s.allowAnonymous() || s.allowWithoutAuthorization() || s.allowInsecureTransport())
                .isFalse();
    }

    /** Every numeric limit refuses zero, negative and absurd values; the table is the class guard. */
    @Test
    void everyNumericLimitRefusesInvalidValues() {
        Map<String, Consumer<GrpcExternalTasksPlugin>> invalid = new LinkedHashMap<>();
        for (int bad : new int[] {0, -1, Integer.MIN_VALUE}) {
            invalid.put("port " + bad, p -> p.setPort(bad < 0 ? bad : 70000));
            invalid.put("maxInboundMessageBytes " + bad, p -> p.setMaxInboundMessageBytes(bad));
            invalid.put("maxTasksPerRequest " + bad, p -> p.setMaxTasksPerRequest(bad));
            invalid.put("maxPendingRequests " + bad, p -> p.setMaxPendingRequests(bad));
            invalid.put("maxPendingRequestsPerStream " + bad, p -> p.setMaxPendingRequestsPerStream(bad));
            invalid.put("maxLockDurationMillis " + bad, p -> p.setMaxLockDurationMillis(bad));
            invalid.put("maxBinaryVariableBytes " + bad, p -> p.setMaxBinaryVariableBytes(bad));
            invalid.put("workerThreads " + bad, p -> p.setWorkerThreads(bad));
            invalid.put("shutdownTimeoutMillis " + bad, p -> p.setShutdownTimeoutMillis(bad));
        }
        invalid.put("pollIntervalMillis 99", p -> p.setPollIntervalMillis(99));
        invalid.put("pollIntervalMillis -1", p -> p.setPollIntervalMillis(-1));
        invalid.put("maxTasksPerRequest huge", p -> p.setMaxTasksPerRequest(GrpcExternalTasksSettings.MAX_COUNT + 1));
        invalid.put("workerThreads huge", p -> p.setWorkerThreads(GrpcExternalTasksSettings.MAX_COUNT + 1));
        invalid.put("per stream above total", p -> {
            p.setMaxPendingRequests(5);
            p.setMaxPendingRequestsPerStream(6);
        });
        invalid.put("blank host", p -> p.setHost(" "));
        for (Map.Entry<String, Consumer<GrpcExternalTasksPlugin>> entry : invalid.entrySet()) {
            GrpcExternalTasksPlugin plugin = secured();
            entry.getValue().accept(plugin);
            assertThatThrownBy(plugin::settings).as(entry.getKey()).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> plugin.preInit(authorized()))
                    .as("preInit " + entry.getKey())
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void bearerTokensMustBeLongDistinctAndBelongToANamedUser() {
        GrpcExternalTasksPlugin shortToken = new GrpcExternalTasksPlugin();
        shortToken.setBearerTokens(Map.of("worker", "short"));
        assertThatThrownBy(shortToken::settings)
                .hasMessageContaining("worker")
                .hasMessageContaining("at least 16")
                .hasMessageNotContaining("short\"");
        GrpcExternalTasksPlugin shared = new GrpcExternalTasksPlugin();
        shared.setBearerTokens(Map.of("a", TOKEN, "b", TOKEN));
        assertThatThrownBy(shared::settings).hasMessageContaining("share one bearer token");
        GrpcExternalTasksPlugin padded = new GrpcExternalTasksPlugin();
        padded.setBearerTokens(Map.of("worker", " " + TOKEN));
        assertThatThrownBy(padded::settings).hasMessageContaining("starts or ends with whitespace");
        GrpcExternalTasksPlugin blankUser = new GrpcExternalTasksPlugin();
        blankUser.setBearerTokens(Map.of(" ", TOKEN));
        assertThatThrownBy(blankUser::settings).hasMessageContaining("blank user");
    }

    @Test
    void theSettingsNeverPrintTheirSecrets() {
        GrpcExternalTasksPlugin plugin = secured();
        plugin.setTlsKeyStore("/etc/ssl/server.p12");
        plugin.setTlsKeyStorePassword("super-secret-password");

        String text = plugin.settings().toString();

        assertThat(text).contains("worker").doesNotContain(TOKEN).doesNotContain("super-secret-password");
    }

    @Test
    void tlsSettingsAreConsistent() {
        GrpcExternalTasksPlugin trustWithoutKey = secured();
        trustWithoutKey.setTlsCaCertificate("ca.pem");
        assertThatThrownBy(trustWithoutKey::settings).hasMessageContaining("need tls.keyStore");

        GrpcExternalTasksPlugin requireWithoutTrust = secured();
        requireWithoutTrust.setTlsKeyStore("server.p12");
        requireWithoutTrust.setTlsClientAuth("require");
        assertThatThrownBy(requireWithoutTrust::settings)
                .hasMessageContaining("tls.trustStore or tls.caCertificate")
                .hasMessageContaining("public CA");

        GrpcExternalTasksPlugin both = secured();
        both.setTlsKeyStore("server.p12");
        both.setTlsCaCertificate("ca.pem");
        both.setTlsTrustStore("trust.p12");
        assertThatThrownBy(both::settings).hasMessageContaining("either trustStore or caCertificate");

        GrpcExternalTasksPlugin certAuthWithoutMtls = secured();
        certAuthWithoutMtls.setTlsKeyStore("server.p12");
        certAuthWithoutMtls.setClientCertificateAuthentication(true);
        assertThatThrownBy(certAuthWithoutMtls::settings).hasMessageContaining("tls.clientAuth");

        assertThatThrownBy(() -> secured().setTlsClientAuth("always"))
                .hasMessageContaining("none, optional or require");
        assertThat(GrpcExternalTasksSettings.ClientAuth.parse(" Optional "))
                .isEqualTo(GrpcExternalTasksSettings.ClientAuth.OPTIONAL);
    }

    @Test
    void plaintextOnAnotherThanALoopbackAddressNeedsTheExplicitOptIn() {
        GrpcExternalTasksPlugin plugin = secured();
        plugin.setHost("0.0.0.0");
        assertThatThrownBy(plugin::settings)
                .hasMessageContaining("not a loopback address")
                .hasMessageContaining("allowInsecureTransport");

        plugin.setAllowInsecureTransport(true);
        assertThat(plugin.settings().host()).isEqualTo("0.0.0.0");

        GrpcExternalTasksPlugin withTls = secured();
        withTls.setHost("0.0.0.0");
        withTls.setTlsKeyStore("server.p12");
        assertThat(withTls.settings().tls().enabled()).isTrue();
    }

    @Test
    void theEngineIsRefusedWithoutAnyWayToAuthenticateCallers() {
        GrpcExternalTasksPlugin plugin = new GrpcExternalTasksPlugin();

        assertThatThrownBy(() -> plugin.preInit(authorized()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No way to authenticate gRPC callers");

        plugin.setAllowAnonymous(true);
        plugin.preInit(authorized());

        GrpcExternalTasksPlugin custom = new GrpcExternalTasksPlugin();
        custom.setAuthenticators(java.util.List.of(request -> java.util.Optional.empty()));
        custom.preInit(authorized());

        GrpcExternalTasksPlugin certificates = new GrpcExternalTasksPlugin();
        certificates.setTlsKeyStore("server.p12");
        certificates.setTlsCaCertificate("ca.pem");
        certificates.setTlsClientAuth("require");
        certificates.setClientCertificateAuthentication(true);
        certificates.preInit(authorized());
    }

    @Test
    void theEngineIsRefusedWithoutAuthorizationUnlessTheOptInIsSet() {
        StandaloneInMemProcessEngineConfiguration noAuthorization = new StandaloneInMemProcessEngineConfiguration();
        noAuthorization.setProcessEngineName("no-authorization");
        GrpcExternalTasksPlugin plugin = secured();

        assertThatThrownBy(() -> plugin.preInit(noAuthorization))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'no-authorization' has authorization disabled")
                .hasMessageContaining("allow-without-authorization");

        plugin.setAllowWithoutAuthorization(true);
        plugin.preInit(noAuthorization);
    }

    @Test
    void thePluginServesOneEngineAndRefusesUseBeforeTheEngineIsBuilt() {
        GrpcExternalTasksPlugin plugin = secured();
        assertThat(plugin.getPort()).isEqualTo(-1);
        assertThatThrownBy(plugin::serviceDefinition).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(plugin::engine).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(plugin::pendingRequests).isInstanceOf(IllegalStateException.class);
        plugin.close(); // closing an unused plugin is harmless

        try (TestEngine first = TestEngine.start()) {
            StandaloneInMemProcessEngineConfiguration second = authorized();
            second.setProcessEngineName("second-" + java.util.UUID.randomUUID());
            second.setJdbcUrl("jdbc:h2:mem:second-" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
            second.setJobExecutorActivate(false);
            second.getProcessEnginePlugins().add(first.plugin);
            assertThatThrownBy(second::buildProcessEngine)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("more than one engine");
        }
    }

    @Test
    void autoStartFalseLetsTheHostStartTheServerItself() {
        try (TestEngine env = TestEngine.start(p -> p.setPort(0))) {
            assertThat(env.plugin.getPort()).isEqualTo(-1);

            env.plugin.start();

            assertThat(env.plugin.getPort()).isPositive();
            assertThatThrownBy(env.plugin::start)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("already started");
        }
    }

    @Test
    void aClosedPluginCannotBeStartedAgain() {
        try (TestEngine env = TestEngine.start(p -> p.setPort(0))) {
            env.plugin.close();

            assertThatThrownBy(env.plugin::start)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("closed and cannot be started again");
            assertThat(env.plugin.getPort()).isEqualTo(-1);
        }
    }
}
