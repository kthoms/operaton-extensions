/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingConfig;
import io.github.kthoms.operaton.connector.openbanking.OpenBankingPlugin;
import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import io.github.kthoms.operaton.connector.openbanking.delegate.AccountsListDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.BalancesReadDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.ConsentCreateDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.ConsentExpiryDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.ConsentRenewDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.ConsentStatusDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.InstitutionsListDelegate;
import io.github.kthoms.operaton.connector.openbanking.delegate.TransactionsReadDelegate;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Property binding (one assertion per property), the switch, the conditional beans and the plugin in a real engine
 * (TEST-11).
 */
class OpenBankingAutoConfigurationTest {

    private static final String PREFIX = OpenBankingProperties.PREFIX + ".";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(OpenBankingAutoConfiguration.class));

    private static final String[] GC = {
        PREFIX + "connections.bank.provider=gocardless",
        PREFIX + "connections.bank.secret-id=test-secret-id",
        PREFIX + "connections.bank.secret-key=test-secret-key"
    };

    @Test
    void bindsEveryPropertyOfBothProvidersAndRegistersThePluginAndEveryDelegate() {
        runner.withPropertyValues(
                        PREFIX + "default-connection=bank",
                        PREFIX + "string-variable-limit=4000",
                        PREFIX + "connections.bank.provider=gocardless",
                        PREFIX + "connections.bank.secret-id=test-secret-id",
                        PREFIX + "connections.bank.secret-key=test-secret-key",
                        PREFIX + "connections.bank.test-base-url=http://localhost:9999",
                        PREFIX + "connections.bank.connect-timeout=PT3S",
                        PREFIX + "connections.bank.request-timeout=PT10S",
                        PREFIX + "connections.bank.max-retries=4",
                        PREFIX + "connections.bank.retry-delay=PT1S",
                        PREFIX + "connections.bank.max-retry-wait=PT7S",
                        PREFIX + "connections.bank.max-call-duration=PT90S",
                        PREFIX + "connections.bank.max-operation-duration=PT4M",
                        PREFIX + "connections.bank.max-response-bytes=2048",
                        PREFIX + "connections.bank.max-transactions=50",
                        PREFIX + "connections.bank.max-list-pages=3",
                        PREFIX + "connections.bank.allowed-redirect-urls[0]=https://app.example.com/consent/",
                        PREFIX + "connections.bank.allowed-redirect-urls[1]=http://localhost:8080/consent/",
                        PREFIX + "connections.tink.provider=tink",
                        PREFIX + "connections.tink.client-id=test-client-id",
                        PREFIX + "connections.tink.client-secret=test-client-secret",
                        PREFIX + "connections.tink.market=SE",
                        PREFIX + "connections.tink.locale=sv_SE")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(OpenBankingPlugin.class)
                            .hasBean("openBankingPlugin")
                            .hasSingleBean(InstitutionsListDelegate.class)
                            .hasSingleBean(ConsentCreateDelegate.class)
                            .hasSingleBean(ConsentStatusDelegate.class)
                            .hasSingleBean(AccountsListDelegate.class)
                            .hasSingleBean(BalancesReadDelegate.class)
                            .hasSingleBean(TransactionsReadDelegate.class)
                            .hasSingleBean(ConsentExpiryDelegate.class)
                            .hasSingleBean(ConsentRenewDelegate.class);
                    assertThat(context.getBean(OpenBankingProperties.class).isEnabled())
                            .isTrue();
                    OpenBankingRegistry registry = context.getBean(OpenBankingRegistry.class);
                    assertThat(registry.stringVariableLimit()).isEqualTo(4000);
                    assertThat(registry.connection(null).name()).isEqualTo("bank");
                    OpenBankingConfig bank = registry.connection("bank").config();
                    assertThat(bank.getProvider()).isEqualTo(OpenBankingConfig.Provider.GOCARDLESS);
                    assertThat(bank.getSecretId()).isEqualTo("test-secret-id");
                    assertThat(bank.getSecretKey()).isEqualTo("test-secret-key");
                    assertThat(bank.getTestBaseUrl()).isEqualTo("http://localhost:9999");
                    assertThat(bank.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(bank.getRequestTimeout()).isEqualTo(Duration.ofSeconds(10));
                    assertThat(bank.getMaxRetries()).isEqualTo(4);
                    assertThat(bank.getRetryDelay()).isEqualTo(Duration.ofSeconds(1));
                    assertThat(bank.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(7));
                    assertThat(bank.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(90));
                    assertThat(bank.getMaxOperationDuration()).isEqualTo(Duration.ofMinutes(4));
                    assertThat(bank.getMaxResponseBytes()).isEqualTo(2048);
                    assertThat(bank.getMaxTransactions()).isEqualTo(50);
                    assertThat(bank.getMaxListPages()).isEqualTo(3);
                    assertThat(bank.getAllowedRedirectUrls())
                            .containsExactly("https://app.example.com/consent/", "http://localhost:8080/consent/");
                    OpenBankingConfig tink = registry.connection("tink").config();
                    assertThat(tink.getProvider()).isEqualTo(OpenBankingConfig.Provider.TINK);
                    assertThat(tink.getClientId()).isEqualTo("test-client-id");
                    assertThat(tink.getClientSecret()).isEqualTo("test-client-secret");
                    assertThat(tink.getMarket()).isEqualTo("SE");
                    assertThat(tink.getLocale()).isEqualTo("sv_SE");
                    // the provider hosts are fixed unless a loopback test URL is set
                    assertThat(tink.baseUri("test").toString()).isEqualTo("https://api.tink.com");
                });
    }

    @Test
    void theDefaultsAreTheDocumentedOnes() {
        runner.withPropertyValues(GC).run(context -> {
            assertThat(context).hasNotFailed();
            OpenBankingRegistry registry = context.getBean(OpenBankingRegistry.class);
            assertThat(registry.stringVariableLimit()).isEqualTo(2000);
            OpenBankingConfig config = registry.connection("bank").config();
            assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(5));
            assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(30));
            assertThat(config.getMaxRetries()).isEqualTo(2);
            assertThat(config.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(5));
            assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofMinutes(2));
            assertThat(config.getMaxOperationDuration()).isEqualTo(Duration.ofMinutes(5));
            assertThat(config.getMaxTransactions()).isEqualTo(1000);
            assertThat(config.getMaxListPages()).isEqualTo(20);
            // empty: the data operations work, every consent creation and renewal fails until it is set
            assertThat(config.getAllowedRedirectUrls()).isEmpty();
            assertThat(config.baseUri("test").toString()).isEqualTo("https://bankaccountdata.gocardless.com");
        });
    }

    @Test
    void refusesToStartWithoutAConnection() {
        runner.run(context -> assertThat(context)
                .hasFailed()
                .getFailure()
                .hasStackTraceContaining("No Open Banking connection configured"));
    }

    @Test
    void refusesToStartWithAnInvalidConnectionWithoutQuotingTheSecret() {
        runner.withPropertyValues(GC)
                .withPropertyValues(PREFIX + "connections.bank.max-retries=99")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("connection 'bank': max-retries must be between 0 and 10");
                    assertThat(context.getStartupFailure().toString()).doesNotContain("test-secret-key");
                });
        runner.withPropertyValues(GC)
                .withPropertyValues(PREFIX + "connections.bank.test-base-url=https://evil.example.com")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("loopback"));
    }

    /** The example's {@code ${GOCARDLESS_BASE_URL:...}} set to an empty value means the real provider host. */
    @Test
    void anEmptyTestBaseUrlFromAPlaceholderMeansTheProvidersOwnHost() {
        runner.withPropertyValues(GC)
                .withPropertyValues(
                        "GOCARDLESS_BASE_URL=",
                        PREFIX + "connections.bank.test-base-url=${GOCARDLESS_BASE_URL:http://localhost:8089}")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    OpenBankingConfig bank = context.getBean(OpenBankingRegistry.class)
                            .connection("bank")
                            .config();
                    assertThat(bank.baseUri("connection 'bank': ")).hasToString(OpenBankingConfig.GOCARDLESS_HOST);
                });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void refusesToStartWithAStringVariableLimitOutsideOneTo4000(int limit) {
        runner.withPropertyValues(GC)
                .withPropertyValues(PREFIX + "string-variable-limit=" + limit)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit));
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(OpenBankingPlugin.class).doesNotHaveBean(OpenBankingRegistry.class);
        });
    }

    @Test
    void aValueThatIsNoBooleanFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "enabled=maybe").run(context -> {
            assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "enabled");
        });
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        runner.withPropertyValues(GC)
                .withUserConfiguration(UserPluginConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(OpenBankingPlugin.class);
                    assertThat(context.getBean(OpenBankingPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
                });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.withPropertyValues(GC).run(context -> {
            OpenBankingPlugin plugin = context.getBean(OpenBankingPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("open-banking-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(plugin);
            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                assertThat(((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                                .getProcessEnginePlugins())
                        .containsExactly(plugin);
                BpmnModelInstance model = Bpmn.createExecutableProcess("pluginSmoke")
                        .startEvent()
                        .endEvent()
                        .done();
                engine.getRepositoryService()
                        .createDeployment()
                        .addModelInstance("pluginSmoke.bpmn", model)
                        .deploy();
                String instanceId = engine.getRuntimeService()
                        .startProcessInstanceByKey("pluginSmoke")
                        .getId();
                assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceId(instanceId)
                                .count())
                        .isZero();
                assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instanceId)
                                .finished()
                                .count())
                        .isEqualTo(1);
            } finally {
                engine.close();
            }
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final OpenBankingPlugin PLUGIN = new OpenBankingPlugin();

        @Bean
        OpenBankingPlugin openBankingPlugin() {
            return PLUGIN;
        }
    }
}
