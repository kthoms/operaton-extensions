/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.cibsevenbridge.CibsevenBridgePlugin;
import java.util.ArrayList;
import java.util.List;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.junit.jupiter.api.Test;

/**
 * The hosted CIB seven configuration ({@code StandaloneInMemProcessEngineConfiguration} over Operaton's): which
 * protected fields a subclass may write (the mirrored ones, the plugin list), that a write to any other fails loudly,
 * and how exceptions of a subclass's {@code init()} cross to each caller.
 */
class HostedConfigurationTest {

    private static final String UNBACKED_MAIL_SERVER_HOST =
            "not implemented in the CIB seven bridge: ProcessEngineConfiguration#mailServerHost";

    @Test
    void anUnbackedFieldWrittenBeforeSuperInitFails() {
        StandaloneInMemProcessEngineConfiguration configuration = named(
                new StandaloneInMemProcessEngineConfiguration() {
                    @Override
                    protected void init() {
                        mailServerHost = "smtp.example.org";
                        super.init();
                    }
                },
                "cb-hosted-unbacked-before");

        assertThatThrownBy(configuration::buildProcessEngine)
                .isExactlyInstanceOf(UnsupportedOperationException.class)
                .hasMessage(UNBACKED_MAIL_SERVER_HOST);
    }

    @Test
    void anUnbackedFieldWrittenAfterSuperInitFails() {
        StandaloneInMemProcessEngineConfiguration configuration = named(
                new StandaloneInMemProcessEngineConfiguration() {
                    @Override
                    protected void init() {
                        super.init();
                        mailServerHost = "smtp.example.org";
                    }
                },
                "cb-hosted-unbacked-after");

        assertThatThrownBy(configuration::buildProcessEngine)
                .isExactlyInstanceOf(UnsupportedOperationException.class)
                .hasMessage(UNBACKED_MAIL_SERVER_HOST);
    }

    @Test
    void twoFreshConfigurationsShowNoUnbackedWrite() {
        StandaloneInMemProcessEngineConfiguration configuration =
                named(new StandaloneInMemProcessEngineConfiguration(), "cb-hosted-fresh");

        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThat(engine.getName()).isEqualTo("cb-hosted-fresh");
        } finally {
            engine.close();
        }
    }

    @Test
    void authorizationEnabledWrittenInInitReachesTheEngine() {
        StandaloneInMemProcessEngineConfiguration configuration = named(
                new StandaloneInMemProcessEngineConfiguration() {
                    @Override
                    protected void init() {
                        authorizationEnabled = true;
                        super.init();
                    }
                },
                "cb-hosted-authorization");
        assertThat(configuration.isAuthorizationEnabled()).isFalse();

        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThat(ProcessEngineConfigurationImpl.operatonOf(configuration).isAuthorizationEnabled())
                    .isTrue();
            assertThat(configuration.isAuthorizationEnabled()).isTrue();
        } finally {
            engine.close();
        }
    }

    @Test
    void authorizationEnabledSetterWritesFieldAndHost() {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();

        configuration.setAuthorizationEnabled(true);

        assertThat(configuration.isAuthorizationEnabled()).isTrue();
        assertThat(ProcessEngineConfigurationImpl.operatonOf(configuration).isAuthorizationEnabled())
                .isTrue();
    }

    @Test
    void pluginsAddedToTheFieldRunOnTheEngine() {
        ForeignRecordingPlugin foreign = new ForeignRecordingPlugin();
        OperatonRecordingPlugin operaton = new OperatonRecordingPlugin();
        StandaloneInMemProcessEngineConfiguration configuration = named(
                new StandaloneInMemProcessEngineConfiguration() {
                    @Override
                    protected void init() {
                        processEnginePlugins.add(foreign);
                        processEnginePlugins.add(
                                Bridge.toForeign(operaton, org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin.class));
                        super.init();
                    }
                },
                "cb-hosted-field-plugins");
        assertThat(configuration.getProcessEnginePlugins()).isEmpty();

        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertPluginsRan(ProcessEngineConfigurationImpl.operatonOf(configuration), foreign, operaton);
        } finally {
            engine.close();
        }
    }

    @Test
    void settingTheSamePluginsTwiceOnALiveConfigurationLeavesEachPluginOnce() {
        ForeignRecordingPlugin first = new ForeignRecordingPlugin();
        ForeignRecordingPlugin second = new ForeignRecordingPlugin();
        StandaloneInMemProcessEngineConfiguration configuration =
                named(new StandaloneInMemProcessEngineConfiguration(), "cb-hosted-plugins-twice");
        configuration.setProcessEnginePlugins(List.of(first));

        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl host =
                    ProcessEngineConfigurationImpl.operatonOf(configuration);
            configuration.setProcessEnginePlugins(List.of(first, second));
            configuration.setProcessEnginePlugins(List.of(first, second));
            configuration.setProcessEnginePlugins(List.of(second));

            assertThat(bridgePlugin(host).getForeignPlugins()).containsExactly(first, second);
        } finally {
            engine.close();
        }
    }

    @Test
    void pluginsListedInCamundaCfgXmlRunOnTheEngine() {
        org.operaton.bpm.engine.ProcessEngine engine = TestSupport.engine("hosted/plugins.cfg.xml");
        try {
            org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl operatonConfiguration =
                    (org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)
                            engine.getProcessEngineConfiguration();
            ForeignRecordingPlugin foreign = bridgePlugin(operatonConfiguration).getForeignPlugins().stream()
                    .filter(ForeignRecordingPlugin.class::isInstance)
                    .map(ForeignRecordingPlugin.class::cast)
                    .findFirst()
                    .orElseThrow();
            OperatonRecordingPlugin operaton = operatonConfiguration.getProcessEnginePlugins().stream()
                    .filter(OperatonRecordingPlugin.class::isInstance)
                    .map(OperatonRecordingPlugin.class::cast)
                    .findFirst()
                    .orElseThrow();

            assertPluginsRan(operatonConfiguration, foreign, operaton);
            assertThat(operatonConfiguration.isAuthorizationEnabled()).isTrue();
        } finally {
            engine.close();
        }
    }

    @Test
    void aPluginListWithAForeignNonPluginFails() {
        StandaloneInMemProcessEngineConfiguration configuration = named(
                new StandaloneInMemProcessEngineConfiguration() {
                    @Override
                    @SuppressWarnings({"unchecked", "rawtypes"})
                    protected void init() {
                        ((List) processEnginePlugins).add("not a plugin");
                        super.init();
                    }
                },
                "cb-hosted-no-plugin");

        assertThatThrownBy(configuration::buildProcessEngine)
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("not a process engine plugin: not a plugin");
    }

    @Test
    void aForeignExceptionOfASubclassInitReachesEachCallerInItsOwnType() {
        SubclassFailure failure = new SubclassFailure("subclass init failed");

        assertThatThrownBy(failingWith(failure, "cb-hosted-failing-foreign")::buildProcessEngine)
                .isSameAs(failure);
        StandaloneInMemProcessEngineConfiguration operatonCaller = failingWith(failure, "cb-hosted-failing-operaton");
        assertThatThrownBy(() -> ProcessEngineConfigurationImpl.operatonOf(operatonCaller)
                        .buildProcessEngine())
                .isExactlyInstanceOf(org.operaton.bpm.engine.ProcessEngineException.class)
                .hasMessage("subclass init failed")
                .hasCauseReference(failure);
    }

    @Test
    void anExceptionOfARegisteredClassCrossesByCopyWithTheOriginalAsRootCause() {
        // an exception of exactly a registered class is copied on each crossing (Exceptions keeps no wrapper record for
        // it): the foreign caller gets a CIB seven ProcessEngineException of the same message over the original
        org.cibseven.bpm.engine.ProcessEngineException failure =
                new org.cibseven.bpm.engine.ProcessEngineException("subclass init failed");

        assertThatThrownBy(failingWith(failure, "cb-hosted-failing-registered")::buildProcessEngine)
                .isExactlyInstanceOf(org.cibseven.bpm.engine.ProcessEngineException.class)
                .hasMessage("subclass init failed")
                .hasRootCause(failure);
    }

    @Test
    void anUnmappedExceptionOfASubclassInitReachesBothCallersAsIs() {
        IllegalStateException failure = new IllegalStateException("subclass init failed");

        assertThatThrownBy(failingWith(failure, "cb-hosted-unmapped-foreign")::buildProcessEngine)
                .isSameAs(failure);
        StandaloneInMemProcessEngineConfiguration operatonCaller = failingWith(failure, "cb-hosted-unmapped-operaton");
        assertThatThrownBy(() -> ProcessEngineConfigurationImpl.operatonOf(operatonCaller)
                        .buildProcessEngine())
                .isSameAs(failure);
    }

    private static StandaloneInMemProcessEngineConfiguration failingWith(RuntimeException failure, String name) {
        return named(
                new StandaloneInMemProcessEngineConfiguration() {
                    @Override
                    protected void init() {
                        throw failure;
                    }
                },
                name);
    }

    /** A CIB seven engine exception of a class the bridge has no mapping of its own for. */
    static final class SubclassFailure extends org.cibseven.bpm.engine.ProcessEngineException {
        SubclassFailure(String message) {
            super(message);
        }
    }

    private static <C extends StandaloneInMemProcessEngineConfiguration> C named(C configuration, String name) {
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        return configuration;
    }

    private static CibsevenBridgePlugin bridgePlugin(
            org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration) {
        List<CibsevenBridgePlugin> bridges = configuration.getProcessEnginePlugins().stream()
                .filter(CibsevenBridgePlugin.class::isInstance)
                .map(CibsevenBridgePlugin.class::cast)
                .toList();
        assertThat(bridges).hasSize(1);
        return bridges.get(0);
    }

    private static void assertPluginsRan(
            org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration,
            ForeignRecordingPlugin foreign,
            OperatonRecordingPlugin operaton) {
        assertThat(bridgePlugin(configuration).getForeignPlugins()).containsExactly(foreign);
        assertThat(configuration.getProcessEnginePlugins().stream()
                        .filter(OperatonRecordingPlugin.class::isInstance)
                        .toList())
                .containsExactly(operaton);
        assertThat(foreign.calls).containsExactly("preInit", "postInit", "postProcessEngineBuild");
        assertThat(operaton.calls).containsExactly("preInit", "postInit", "postProcessEngineBuild");
    }

    /** A CIB seven plugin recording its calls; public for camunda.cfg.xml. */
    public static class ForeignRecordingPlugin extends AbstractProcessEnginePlugin {

        final List<String> calls = new ArrayList<>();

        @Override
        public void preInit(ProcessEngineConfigurationImpl configuration) {
            calls.add("preInit");
        }

        @Override
        public void postInit(ProcessEngineConfigurationImpl configuration) {
            calls.add("postInit");
        }

        @Override
        public void postProcessEngineBuild(ProcessEngine engine) {
            calls.add("postProcessEngineBuild");
        }
    }

    /** An Operaton plugin recording its calls; public for camunda.cfg.xml. */
    public static class OperatonRecordingPlugin extends org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin {

        final List<String> calls = new ArrayList<>();

        @Override
        public void preInit(org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration) {
            calls.add("preInit");
        }

        @Override
        public void postInit(org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration) {
            calls.add("postInit");
        }

        @Override
        public void postProcessEngineBuild(org.operaton.bpm.engine.ProcessEngine engine) {
            calls.add("postProcessEngineBuild");
        }
    }
}
