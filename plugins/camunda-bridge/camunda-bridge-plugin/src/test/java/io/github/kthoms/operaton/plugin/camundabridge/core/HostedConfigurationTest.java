/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.camundabridge.CamundaBridgePlugin;
import java.util.ArrayList;
import java.util.List;
import org.camunda.bpm.engine.ProcessEngine;
import org.camunda.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.camunda.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.camunda.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.junit.jupiter.api.Test;

/**
 * The hosted Camunda 7 configuration ({@code StandaloneInMemProcessEngineConfiguration} over Operaton's): which
 * protected fields a subclass may write (the mirrored ones, the plugin list), that a write to any other fails loudly,
 * and how exceptions of a subclass's {@code init()} cross to each caller.
 */
class HostedConfigurationTest {

    private static final String UNBACKED_MAIL_SERVER_HOST =
            "not implemented in the Camunda 7 bridge: ProcessEngineConfiguration#mailServerHost";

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
    void customBatchJobHandlersWrittenInInitReachOperatonsBatchHandlers() {
        org.camunda.bpm.engine.impl.batch.BatchJobHandler<?> handler = handlerOfType("hosted-init-batch");
        StandaloneInMemProcessEngineConfiguration configuration = named(
                new StandaloneInMemProcessEngineConfiguration() {
                    @Override
                    protected void init() {
                        customBatchJobHandlers = new ArrayList<>(List.of(handler));
                        super.init();
                    }
                },
                "cb-hosted-batch-field");

        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl operaton =
                    ProcessEngineConfigurationImpl.operatonOf(configuration);
            assertThat(operaton.getBatchHandlers()).containsKey("hosted-init-batch");
            assertThat(operaton.getJobHandlers()).containsKey("hosted-init-batch");
            assertThat(configuration.getCustomBatchJobHandlers()).containsExactly(handler);
        } finally {
            engine.close();
        }
    }

    @Test
    void customBatchJobHandlersSetterReachesOperatonsBatchHandlers() {
        org.camunda.bpm.engine.impl.batch.BatchJobHandler<?> handler = handlerOfType("hosted-setter-batch");
        StandaloneInMemProcessEngineConfiguration configuration =
                named(new StandaloneInMemProcessEngineConfiguration(), "cb-hosted-batch-setter");

        configuration.setCustomBatchJobHandlers(new ArrayList<>(List.of(handler)));

        assertThat(ProcessEngineConfigurationImpl.operatonOf(configuration).getCustomBatchJobHandlers())
                .singleElement()
                .satisfies(
                        operatonHandler -> assertThat(operatonHandler.getType()).isEqualTo("hosted-setter-batch"));
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThat(ProcessEngineConfigurationImpl.operatonOf(configuration).getBatchHandlers())
                    .containsKey("hosted-setter-batch");
        } finally {
            engine.close();
        }
    }

    @Test
    void historyLevelSetterReachesOperatonsConfigurationAndTheEngine() {
        StandaloneInMemProcessEngineConfiguration configuration =
                named(new StandaloneInMemProcessEngineConfiguration(), "cb-hosted-history-setter");

        configuration.setHistoryLevel(org.camunda.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY);

        org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl operaton =
                ProcessEngineConfigurationImpl.operatonOf(configuration);
        assertThat(operaton.getHistoryLevel())
                .isSameAs(org.operaton.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY);
        assertThat(configuration.getHistoryLevel())
                .isSameAs(org.camunda.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThat(operaton.getHistoryLevel())
                    .isSameAs(org.operaton.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY);
            assertThat(configuration.getHistoryLevel().getName()).isEqualTo("activity");
        } finally {
            engine.close();
        }
    }

    @Test
    void historyLevelWrittenInInitReachesTheEngine() {
        StandaloneInMemProcessEngineConfiguration configuration = named(
                new StandaloneInMemProcessEngineConfiguration() {
                    @Override
                    protected void init() {
                        historyLevel = org.camunda.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_AUDIT;
                        super.init();
                    }
                },
                "cb-hosted-history-field");

        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThat(ProcessEngineConfigurationImpl.operatonOf(configuration).getHistoryLevel())
                    .isSameAs(org.operaton.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_AUDIT);
            assertThat(configuration.getHistoryLevel().getId()).isEqualTo(2);
        } finally {
            engine.close();
        }
    }

    @Test
    void theFourBuiltInHistoryLevelsAreOperatonsLevels() {
        assertThat(org.camunda.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_NONE.getName())
                .isEqualTo("none");
        assertThat(org.camunda.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY.getName())
                .isEqualTo("activity");
        assertThat(org.camunda.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_AUDIT.getName())
                .isEqualTo("audit");
        assertThat(org.camunda.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_FULL.getName())
                .isEqualTo("full");
        assertThat(org.camunda.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_FULL.getId())
                .isEqualTo(org.operaton.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_FULL.getId());
    }

    @Test
    void aHistoryLevelAnExtensionImplementsItselfIsRejectedNamingItsClass() {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        org.camunda.bpm.engine.impl.history.HistoryLevel own = new org.camunda.bpm.engine.impl.history.HistoryLevel() {
            @Override
            public int getId() {
                return 42;
            }

            @Override
            public String getName() {
                return "own";
            }
        };

        assertThatThrownBy(() -> configuration.setHistoryLevel(own))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("a history level implemented by an extension")
                .hasMessageContaining(own.getClass().getName());
    }

    @Test
    void cmmnAndMetricsFlagsReachOperatonsConfiguration() {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl operaton =
                ProcessEngineConfigurationImpl.operatonOf(configuration);

        configuration.setCmmnEnabled(false);
        configuration.setMetricsEnabled(false);

        assertThat(operaton.isCmmnEnabled()).isFalse();
        assertThat(operaton.isMetricsEnabled()).isFalse();
        assertThat(configuration.isCmmnEnabled()).isFalse();
        assertThat(configuration.isMetricsEnabled()).isFalse();
        configuration.setCmmnEnabled(true);
        configuration.setMetricsEnabled(true);
        assertThat(operaton.isCmmnEnabled()).isTrue();
        assertThat(operaton.isMetricsEnabled()).isTrue();
    }

    @Test
    void cmmnAndMetricsFlagsWrittenInInitReachTheEngine() {
        StandaloneInMemProcessEngineConfiguration configuration = named(
                new StandaloneInMemProcessEngineConfiguration() {
                    @Override
                    protected void init() {
                        cmmnEnabled = false;
                        isMetricsEnabled = false;
                        super.init();
                    }
                },
                "cb-hosted-flags-field");

        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl operaton =
                    ProcessEngineConfigurationImpl.operatonOf(configuration);
            assertThat(operaton.isCmmnEnabled()).isFalse();
            assertThat(operaton.isMetricsEnabled()).isFalse();
            assertThat(configuration.isCmmnEnabled()).isFalse();
        } finally {
            engine.close();
        }
    }

    @Test
    void dataSourceSetterAndFieldReachOperatonsConfiguration() {
        javax.sql.DataSource viaSetter = org.mockito.Mockito.mock(javax.sql.DataSource.class);
        javax.sql.DataSource viaField = org.mockito.Mockito.mock(javax.sql.DataSource.class);
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setDataSource(viaSetter);
        assertThat(ProcessEngineConfigurationImpl.operatonOf(configuration).getDataSource())
                .isSameAs(viaSetter);
        assertThat(configuration.getDataSource()).isSameAs(viaSetter);

        // a subclass writing the field before init(): copied onto the host by init, which then fails at the
        // mocked data source's connection (the proof the engine received it)
        StandaloneInMemProcessEngineConfiguration field = named(
                new StandaloneInMemProcessEngineConfiguration() {
                    @Override
                    protected void init() {
                        dataSource = viaField;
                        super.init();
                    }
                },
                "cb-hosted-datasource-field");
        assertThatThrownBy(field::buildProcessEngine).isInstanceOf(RuntimeException.class);
        assertThat(ProcessEngineConfigurationImpl.operatonOf(field).getDataSource())
                .isSameAs(viaField);
    }

    @Test
    void expressionManagerSetterReachesOperatonsConfiguration() {
        org.operaton.bpm.engine.impl.el.JuelExpressionManager operatonManager =
                new org.operaton.bpm.engine.impl.el.JuelExpressionManager();
        org.camunda.bpm.engine.impl.el.ExpressionManager facade =
                new org.camunda.bpm.engine.impl.el.bridge.ExpressionManagerFacade(operatonManager);
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();

        configuration.setExpressionManager(facade);

        assertThat(ProcessEngineConfigurationImpl.operatonOf(configuration).getExpressionManager())
                .isSameAs(operatonManager);
        assertThat(configuration.getExpressionManager()).isSameAs(facade);
    }

    @Test
    void anExpressionManagerAnExtensionImplementsItselfIsRejectedNamingItsClass() {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        org.camunda.bpm.engine.impl.el.ExpressionManager own = (name, function) -> {};

        assertThatThrownBy(() -> configuration.setExpressionManager(own))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("an expression manager implemented by an extension")
                .hasMessageContaining(own.getClass().getName());
    }

    @Test
    void theExpressionManagerFacadeRegistersFunctionsWithOperatonsManager() throws Exception {
        org.operaton.bpm.engine.impl.el.JuelExpressionManager operatonManager =
                new org.operaton.bpm.engine.impl.el.JuelExpressionManager();
        org.camunda.bpm.engine.impl.el.ExpressionManager facade =
                new org.camunda.bpm.engine.impl.el.bridge.ExpressionManagerFacade(operatonManager);

        facade.addFunction("twice", Functions.class.getDeclaredMethod("twice", int.class));

        jakarta.el.ValueExpression expression = operatonManager.createValueExpression("${twice(21)}");
        Object value = expression.getValue(
                operatonManager.getElContext((org.operaton.bpm.engine.delegate.VariableScope) null));
        assertThat(value).isEqualTo(42);
    }

    /** A public holder: the expression language invokes the function reflectively from another package. */
    public static final class Functions {
        public static int twice(int value) {
            return 2 * value;
        }
    }

    /** Every name the bridge mirrors into Operaton is a field of the configuration, and the batch handlers are one. */
    @Test
    @SuppressWarnings("unchecked")
    void everyMirroredFieldNameIsADeclaredField() throws Exception {
        java.lang.reflect.Field mirrored =
                ProcessEngineConfigurationImpl.class.getDeclaredField("BRIDGE_MIRRORED_FIELDS");
        mirrored.setAccessible(true);
        java.util.Set<String> names = (java.util.Set<String>) mirrored.get(null);
        assertThat(names)
                .contains(
                        "customBatchJobHandlers",
                        "historyLevel",
                        "expressionManager",
                        "cmmnEnabled",
                        "isMetricsEnabled",
                        "dataSource");
        for (String name : names) {
            Class<?> type = ProcessEngineConfigurationImpl.class;
            boolean found = false;
            for (Class<?> c = type; c != null && !found; c = c.getSuperclass()) {
                for (java.lang.reflect.Field field : c.getDeclaredFields()) {
                    found |= field.getName().equals(name);
                }
            }
            assertThat(found).as("mirrored field " + name).isTrue();
        }
    }

    private static org.camunda.bpm.engine.impl.batch.BatchJobHandler<?> handlerOfType(String type) {
        org.camunda.bpm.engine.impl.batch.BatchJobHandler<?> handler =
                org.mockito.Mockito.mock(org.camunda.bpm.engine.impl.batch.BatchJobHandler.class);
        org.mockito.Mockito.when(handler.getType()).thenReturn(type);
        return handler;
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
                                Bridge.toForeign(operaton, org.camunda.bpm.engine.impl.cfg.ProcessEnginePlugin.class));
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
        // it): the foreign caller gets a Camunda 7 ProcessEngineException of the same message over the original
        org.camunda.bpm.engine.ProcessEngineException failure =
                new org.camunda.bpm.engine.ProcessEngineException("subclass init failed");

        assertThatThrownBy(failingWith(failure, "cb-hosted-failing-registered")::buildProcessEngine)
                .isExactlyInstanceOf(org.camunda.bpm.engine.ProcessEngineException.class)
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

    /** A Camunda 7 engine exception of a class the bridge has no mapping of its own for. */
    static final class SubclassFailure extends org.camunda.bpm.engine.ProcessEngineException {
        SubclassFailure(String message) {
            super(message);
        }
    }

    private static <C extends StandaloneInMemProcessEngineConfiguration> C named(C configuration, String name) {
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        return configuration;
    }

    private static CamundaBridgePlugin bridgePlugin(
            org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration) {
        List<CamundaBridgePlugin> bridges = configuration.getProcessEnginePlugins().stream()
                .filter(CamundaBridgePlugin.class::isInstance)
                .map(CamundaBridgePlugin.class::cast)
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

    /** A Camunda 7 plugin recording its calls; public for camunda.cfg.xml. */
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
