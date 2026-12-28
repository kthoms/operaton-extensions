/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.kthoms.operaton.connector.webdav.WebdavPlugin;
import io.github.kthoms.operaton.connector.webdav.WebdavServerConfig;
import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavCopyDelegate;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavDeleteDelegate;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavGetDelegate;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavListDelegate;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavMkcolDelegate;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavMoveDelegate;
import io.github.kthoms.operaton.connector.webdav.delegate.WebdavPutDelegate;
import io.github.kthoms.operaton.connector.webdav.inbound.WebdavInboundPoller;
import java.time.Duration;
import java.util.Arrays;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Property binding, the switch, the conditional beans, the pollers and the plugin in a real engine (TEST-11).
 * Add a binding assertion for every property you add to {@link WebdavProperties}.
 */
class WebdavAutoConfigurationTest {

    private static final String P = WebdavProperties.PREFIX + ".";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WebdavAutoConfiguration.class))
            .withBean(RuntimeService.class, () -> mock(RuntimeService.class));

    private static String[] server() {
        return new String[] {
            P + "servers.partner.base-url=https://dav.example.org/remote.php/dav/files/orders/",
            P + "servers.partner.username=orders",
            P + "servers.partner.password=pw-for-tests",
            P + "servers.partner.max-download-bytes=2048",
            P + "servers.partner.max-upload-bytes=4096",
            P + "servers.partner.max-response-bytes=65536",
            P + "servers.partner.max-list-entries=77",
            P + "servers.partner.max-list-depth=4",
            P + "servers.partner.max-xml-depth=40",
            P + "servers.partner.max-redirects=1",
            P + "servers.partner.connect-timeout=PT3S",
            P + "servers.partner.request-timeout=PT20S",
            P + "servers.partner.max-call-duration=PT2M"
        };
    }

    @Test
    void bindsServersAndRegistersPluginAndEveryDelegate() {
        runner.withPropertyValues(server()).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context)
                    .hasSingleBean(WebdavPlugin.class)
                    .hasSingleBean(WebdavPutDelegate.class)
                    .hasSingleBean(WebdavGetDelegate.class)
                    .hasSingleBean(WebdavListDelegate.class)
                    .hasSingleBean(WebdavMkcolDelegate.class)
                    .hasSingleBean(WebdavMoveDelegate.class)
                    .hasSingleBean(WebdavCopyDelegate.class)
                    .hasSingleBean(WebdavDeleteDelegate.class);
            WebdavServerConfig config =
                    context.getBean(WebdavServerRegistry.class).server(null).config();
            assertThat(config.getBaseUrl()).isEqualTo("https://dav.example.org/remote.php/dav/files/orders/");
            assertThat(config.getUsername()).isEqualTo("orders");
            assertThat(config.getMaxDownloadBytes()).isEqualTo(2048);
            assertThat(config.getMaxUploadBytes()).isEqualTo(4096);
            assertThat(config.getMaxResponseBytes()).isEqualTo(65536);
            assertThat(config.getMaxListEntries()).isEqualTo(77);
            assertThat(config.getMaxListDepth()).isEqualTo(4);
            assertThat(config.getMaxXmlDepth()).isEqualTo(40);
            assertThat(config.getMaxRedirects()).isEqualTo(1);
            assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
            assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(20));
            assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofMinutes(2));
            assertThat(config.isAllowInsecureHttp()).isFalse();
        });
    }

    @Test
    void aBearerTokenServerAndAnExplicitDefaultServerAreBound() {
        runner.withPropertyValues(
                        P + "default-server=b",
                        P + "servers.a.base-url=https://a.example.org/dav/",
                        P + "servers.a.username=u",
                        P + "servers.a.password=pw",
                        P + "servers.b.base-url=http://dav.internal.example/dav/",
                        P + "servers.b.allow-insecure-http=true",
                        P + "servers.b.bearer-token=token-for-tests")
                .run(context -> {
                    WebdavServerConfig config = context.getBean(WebdavServerRegistry.class)
                            .server(null)
                            .config();
                    assertThat(config.getBaseUrl()).isEqualTo("http://dav.internal.example/dav/");
                    assertThat(config.isAllowInsecureHttp()).isTrue();
                });
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        runner.withPropertyValues(server())
                .run(context -> assertThat(
                                context.getBean(WebdavServerRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(server())
                .withPropertyValues(P + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(WebdavServerRegistry.class).stringVariableLimit())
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
        String[] props = Stream.concat(
                        Arrays.stream(server()),
                        Stream.of(
                                P + "inbound.orders.directory=/in",
                                P + "inbound.orders.glob=*.csv",
                                P + "inbound.orders.completion=move",
                                P + "inbound.orders.processed-directory=/archive",
                                P + "inbound.orders.process-definition-key=order-import",
                                P + "inbound.orders.poll-interval=PT1H",
                                P + "inbound.orders.stable-polls=3",
                                P + "inbound.orders.max-attempts=5",
                                P + "inbound.orders.batch-size=7",
                                P + "inbound.off.enabled=false"))
                .toArray(String[]::new);
        runner.withPropertyValues(props).run(context -> {
            WebdavInboundPollers pollers = context.getBean(WebdavInboundPollers.class);
            assertThat(pollers.getPollers()).hasSize(1);
            assertThat(pollers.isRunning()).isTrue();
            WebdavInboundPoller poller = pollers.getPollers().get(0);
            assertThat(poller.isRunning()).isTrue();
            context.close();
            assertThat(poller.isRunning()).isFalse();
        });
    }

    @Test
    void refusesToStartWithoutServers() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No WebDAV server configured"));
    }

    @Test
    void refusesToStartWithPlainHttpToAnExternalHostOrWithoutCredentials() {
        runner.withPropertyValues(
                        P + "servers.p.base-url=http://dav.example.org/dav/",
                        P + "servers.p.username=u",
                        P + "servers.p.password=pw")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("allow-insecure-http=true")
                        .satisfies(e -> assertThat(stack(e)).doesNotContain("pw")));
        runner.withPropertyValues(P + "servers.p.base-url=https://dav.example.org/dav/")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("set username and password, or bearer-token"));
    }

    private static String stack(Throwable e) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            text.append(t.getMessage()).append('\n');
        }
        return text.toString().replace("pw-for-tests", "");
    }

    @Test
    void refusesToStartWithAnInvalidPoller() {
        String[] props = Stream.concat(Arrays.stream(server()), Stream.of(P + "inbound.orders.directory=/in"))
                .toArray(String[]::new);
        runner.withPropertyValues(props)
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("processDefinitionKey"));
    }

    @Test
    void refusesToStartWithAPollerDepthAboveTheServersMaxListDepth() {
        String[] servers = Arrays.stream(server())
                .filter(property -> !property.contains("max-list-depth"))
                .toArray(String[]::new);
        String[] props = Stream.concat(
                        Arrays.stream(servers),
                        Stream.of(
                                P + "inbound.orders.directory=/in",
                                P + "inbound.orders.process-definition-key=order-import",
                                P + "inbound.orders.completion=delete",
                                P + "inbound.orders.depth=6"))
                .toArray(String[]::new);
        runner.withPropertyValues(props)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("'depth' must be at most max-list-depth (5) of server 'partner'"));
    }

    @Test
    void refusesToStartWithAProcessedDirectoryThatIsTheWatchedDirectoryOrAboveIt() {
        for (String directory : new String[] {"/in", "/"}) {
            String[] props = Stream.concat(
                            Arrays.stream(server()),
                            Stream.of(
                                    P + "inbound.orders.directory=/in",
                                    P + "inbound.orders.process-definition-key=order-import",
                                    P + "inbound.orders.completion=move",
                                    P + "inbound.orders.processed-directory=" + directory))
                    .toArray(String[]::new);
            runner.withPropertyValues(props)
                    .run(
                            context -> assertThat(context)
                                    .hasFailed()
                                    .getFailure()
                                    .hasStackTraceContaining(
                                            "'processedDirectory' must not be the watched 'directory' or a directory above it"));
        }
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(WebdavPlugin.class));
    }

    @Test
    void thePluginServesARealEngineThatItIsRegisteredWith() {
        runner.withPropertyValues(server()).run(context -> {
            StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("webdav-starter-test");
            configuration.setJdbcUrl("jdbc:h2:mem:webdav-starter-test;DB_CLOSE_DELAY=-1");
            configuration.setJobExecutorActivate(false);
            configuration.getProcessEnginePlugins().add(context.getBean(WebdavPlugin.class));
            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                ProcessEngineConfigurationImpl built = configuration;
                WebdavServerRegistry current =
                        built.getCommandExecutorTxRequired().execute(commandContext -> WebdavServerRegistry.current());
                assertThat(current).isSameAs(context.getBean(WebdavServerRegistry.class));
            } finally {
                engine.close();
            }
        });
    }
}
