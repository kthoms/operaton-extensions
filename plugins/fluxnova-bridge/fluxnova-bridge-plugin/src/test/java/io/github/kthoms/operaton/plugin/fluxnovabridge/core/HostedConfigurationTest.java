/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import java.util.ArrayList;
import java.util.List;
import org.finos.fluxnova.bpm.engine.ProcessEngine;
import org.finos.fluxnova.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.finos.fluxnova.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.junit.jupiter.api.Test;

/**
 * The hosted Fluxnova 7 configuration ({@code StandaloneInMemProcessEngineConfiguration} over Operaton's): which
 * protected fields a subclass may write (the mirrored ones, the plugin list), that a write to any other fails loudly,
 * and how exceptions of a subclass's {@code init()} cross to each caller.
 */
class HostedConfigurationTest {

    private static final String UNBACKED_MAIL_SERVER_HOST =
            "not implemented in the Fluxnova 7 bridge: ProcessEngineConfiguration#mailServerHost";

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
        org.finos.fluxnova.bpm.engine.impl.batch.BatchJobHandler<?> handler = handlerOfType("hosted-init-batch");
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
        org.finos.fluxnova.bpm.engine.impl.batch.BatchJobHandler<?> handler = handlerOfType("hosted-setter-batch");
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

        configuration.setHistoryLevel(org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY);

        org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl operaton =
                ProcessEngineConfigurationImpl.operatonOf(configuration);
        assertThat(operaton.getHistoryLevel())
                .isSameAs(org.operaton.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY);
        assertThat(configuration.getHistoryLevel())
                .isSameAs(org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY);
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
                        historyLevel = org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_AUDIT;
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
        assertThat(org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_NONE.getName())
                .isEqualTo("none");
        assertThat(org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY.getName())
                .isEqualTo("activity");
        assertThat(org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_AUDIT.getName())
                .isEqualTo("audit");
        assertThat(org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_FULL.getName())
                .isEqualTo("full");
        assertThat(org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_FULL.getId())
                .isEqualTo(org.operaton.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_FULL.getId());
    }

    @Test
    void aHistoryLevelAnExtensionImplementsItselfIsRejectedNamingItsClass() {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel own =
                new org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel() {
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
        assertThatThrownBy(field::buildProcessEngine)
                .isExactlyInstanceOf(NullPointerException.class)
                .hasMessageContaining("\"connection\" is null")
                .hasStackTraceContaining("ProcessEngineConfigurationImpl.initDataSource");
        assertThat(ProcessEngineConfigurationImpl.operatonOf(field).getDataSource())
                .isSameAs(viaField);
    }

    @Test
    void expressionManagerSetterReachesOperatonsConfiguration() {
        org.operaton.bpm.engine.impl.el.JuelExpressionManager operatonManager =
                new org.operaton.bpm.engine.impl.el.JuelExpressionManager();
        org.finos.fluxnova.bpm.engine.impl.el.ExpressionManager facade =
                new org.finos.fluxnova.bpm.engine.impl.el.bridge.ExpressionManagerFacade(operatonManager);
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();

        configuration.setExpressionManager(facade);

        assertThat(ProcessEngineConfigurationImpl.operatonOf(configuration).getExpressionManager())
                .isSameAs(operatonManager);
        assertThat(configuration.getExpressionManager()).isSameAs(facade);
    }

    @Test
    void anExpressionManagerAnExtensionImplementsItselfIsRejectedNamingItsClass() {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        org.finos.fluxnova.bpm.engine.impl.el.ExpressionManager own = (name, function) -> {};

        assertThatThrownBy(() -> configuration.setExpressionManager(own))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("an expression manager implemented by an extension")
                .hasMessageContaining(own.getClass().getName());
    }

    @Test
    void theExpressionManagerFacadeRegistersFunctionsWithOperatonsManager() throws Exception {
        org.operaton.bpm.engine.impl.el.JuelExpressionManager operatonManager =
                new org.operaton.bpm.engine.impl.el.JuelExpressionManager();
        org.finos.fluxnova.bpm.engine.impl.el.ExpressionManager facade =
                new org.finos.fluxnova.bpm.engine.impl.el.bridge.ExpressionManagerFacade(operatonManager);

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

    /**
     * Class guard for the identity of a mirrored field: what an extension sets before the build is what the getter
     * returns before {@code init()} and after the build (Fluxnova 7 stores the object it is given). One row per entry of
     * {@code BRIDGE_MIRRORED_FIELDS}; a fresh mirrored field without a row fails
     * {@link #everyMirroredFieldHasAnIdentityRow}. The hosted Spring configuration has the same table in the Spring
     * module ({@code SpringHostedMirroredFieldsTest}), for the setters it overrides.
     */
    private static final class IdentityRow {
        final String field;
        final java.util.function.Consumer<StandaloneInMemProcessEngineConfiguration> set;
        final java.util.function.Function<StandaloneInMemProcessEngineConfiguration, Object> get;
        final java.util.function.Function<StandaloneInMemProcessEngineConfiguration, Object> getBeforeInit;
        final Object expected;

        IdentityRow(
                String field,
                Object expected,
                java.util.function.Consumer<StandaloneInMemProcessEngineConfiguration> set,
                java.util.function.Function<StandaloneInMemProcessEngineConfiguration, Object> get) {
            this(field, expected, set, get, get);
        }

        IdentityRow(
                String field,
                Object expected,
                java.util.function.Consumer<StandaloneInMemProcessEngineConfiguration> set,
                java.util.function.Function<StandaloneInMemProcessEngineConfiguration, Object> get,
                java.util.function.Function<StandaloneInMemProcessEngineConfiguration, Object> getBeforeInit) {
            this.field = field;
            this.expected = expected;
            this.set = set;
            this.get = get;
            this.getBeforeInit = getBeforeInit;
        }
    }

    private static List<IdentityRow> identityRows() {
        List<String> groups = new ArrayList<>(List.of("g"));
        List<String> users = new ArrayList<>(List.of("u"));
        List<org.finos.fluxnova.bpm.engine.impl.batch.BatchJobHandler<?>> batch =
                new ArrayList<>(List.of(handlerOfType("identity-batch")));
        List<org.finos.fluxnova.bpm.engine.impl.event.EventHandler> events = new ArrayList<>(
                List.of(org.mockito.Mockito.mock(org.finos.fluxnova.bpm.engine.impl.event.EventHandler.class)));
        List<org.finos.fluxnova.bpm.engine.impl.cmmn.transformer.CmmnTransformListener> cmmnPost =
                new ArrayList<>(List.of(org.mockito.Mockito.mock(
                        org.finos.fluxnova.bpm.engine.impl.cmmn.transformer.CmmnTransformListener.class)));
        List<org.finos.fluxnova.bpm.engine.impl.cmmn.transformer.CmmnTransformListener> cmmnPre =
                new ArrayList<>(List.of(org.mockito.Mockito.mock(
                        org.finos.fluxnova.bpm.engine.impl.cmmn.transformer.CmmnTransformListener.class)));
        List<org.finos.fluxnova.bpm.engine.impl.bpmn.parser.BpmnParseListener> bpmnPost = new ArrayList<>(List.of(
                org.mockito.Mockito.mock(org.finos.fluxnova.bpm.engine.impl.bpmn.parser.BpmnParseListener.class)));
        List<org.finos.fluxnova.bpm.engine.impl.bpmn.parser.BpmnParseListener> bpmnPre = new ArrayList<>(List.of(
                org.mockito.Mockito.mock(org.finos.fluxnova.bpm.engine.impl.bpmn.parser.BpmnParseListener.class)));
        String schemaUpdate = new String("true");
        String jdbcUrl = "jdbc:h2:mem:cb-identity;DB_CLOSE_DELAY=1000";
        String name = new String("cb-identity");
        String history = new String("full");
        javax.sql.DataSource dataSource = new org.h2.jdbcx.JdbcDataSource();
        ((org.h2.jdbcx.JdbcDataSource) dataSource).setURL(jdbcUrl);
        org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel level =
                org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY;
        org.finos.fluxnova.bpm.engine.impl.el.ExpressionManager manager =
                io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge.toForeign(
                        new org.operaton.bpm.engine.impl.el.JuelExpressionManager(),
                        org.finos.fluxnova.bpm.engine.impl.el.ExpressionManager.class);
        AbstractProcessEnginePlugin plugin = new AbstractProcessEnginePlugin() {};
        return List.of(
                new IdentityRow("adminGroups", groups, c -> c.setAdminGroups(groups), c -> c.getAdminGroups()),
                new IdentityRow("adminUsers", users, c -> c.setAdminUsers(users), c -> c.getAdminUsers()),
                new IdentityRow(
                        "authorizationEnabled",
                        true,
                        c -> c.setAuthorizationEnabled(true),
                        c -> c.isAuthorizationEnabled()),
                new IdentityRow("cmmnEnabled", false, c -> c.setCmmnEnabled(false), c -> c.isCmmnEnabled()),
                new IdentityRow(
                        "customBatchJobHandlers",
                        batch,
                        c -> c.setCustomBatchJobHandlers(batch),
                        c -> c.getCustomBatchJobHandlers()),
                new IdentityRow(
                        "customEventHandlers",
                        events,
                        c -> c.setCustomEventHandlers(events),
                        c -> c.getCustomEventHandlers()),
                new IdentityRow(
                        "customPostCmmnTransformListeners",
                        cmmnPost,
                        c -> c.setCustomPostCmmnTransformListeners(cmmnPost),
                        c -> c.getCustomPostCmmnTransformListeners()),
                new IdentityRow(
                        "customPreCmmnTransformListeners",
                        cmmnPre,
                        c -> c.setCustomPreCmmnTransformListeners(cmmnPre),
                        c -> c.getCustomPreCmmnTransformListeners()),
                new IdentityRow(
                        "databaseSchemaUpdate",
                        schemaUpdate,
                        c -> c.setDatabaseSchemaUpdate(schemaUpdate),
                        c -> c.getDatabaseSchemaUpdate()),
                new IdentityRow("dataSource", dataSource, c -> c.setDataSource(dataSource), c -> c.getDataSource()),
                new IdentityRow(
                        "enforceHistoryTimeToLive",
                        false,
                        c -> c.setEnforceHistoryTimeToLive(false),
                        c -> c.isEnforceHistoryTimeToLive()),
                new IdentityRow(
                        "expressionManager",
                        manager,
                        c -> c.setExpressionManager(manager),
                        c -> c.getExpressionManager()),
                new IdentityRow("history", history, c -> c.setHistory(history), c -> c.getHistory()),
                new IdentityRow("historyLevel", level, c -> c.setHistoryLevel(level), c -> c.getHistoryLevel()),
                new IdentityRow("isMetricsEnabled", false, c -> c.setMetricsEnabled(false), c -> c.isMetricsEnabled()),
                new IdentityRow("jdbcUrl", jdbcUrl, c -> c.setJdbcUrl(jdbcUrl), c -> c.getJdbcUrl()),
                new IdentityRow(
                        "jobExecutorActivate",
                        true,
                        c -> c.setJobExecutorActivate(true),
                        c -> c.isJobExecutorActivate()),
                new IdentityRow(
                        "postParseListeners",
                        bpmnPost,
                        c -> c.setCustomPostBPMNParseListeners(bpmnPost),
                        c -> c.getCustomPostBPMNParseListeners()),
                new IdentityRow(
                        "preParseListeners",
                        bpmnPre,
                        c -> c.setCustomPreBPMNParseListeners(bpmnPre),
                        c -> c.getCustomPreBPMNParseListeners()),
                new IdentityRow(
                        "processEngineName", name, c -> c.setProcessEngineName(name), c -> c.getProcessEngineName()),
                new IdentityRow(
                        "processEnginePlugins",
                        plugin,
                        c -> c.getProcessEnginePlugins().add(plugin),
                        // the Fluxnova 7 plugins run inside the bridge plugin, which Fluxnova 7 code sees as a
                        // composite
                        // of them: the plugin is reached through it, as the very object that was added
                        c -> c.getProcessEnginePlugins().stream()
                                .filter(
                                        org.finos.fluxnova.bpm.engine.impl.cfg.CompositeProcessEnginePlugin.class
                                                ::isInstance)
                                .map(org.finos.fluxnova.bpm.engine.impl.cfg.CompositeProcessEnginePlugin.class::cast)
                                .flatMap(composite -> composite.getPlugins().stream())
                                .filter(p -> p == plugin)
                                .findFirst()
                                .orElse(null),
                        // before init the list is the configuration's own, holding the plugin itself, as in Fluxnova 7
                        c -> c.getProcessEnginePlugins().stream()
                                .filter(p -> p == plugin)
                                .findFirst()
                                .orElse(null)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyMirroredFieldHasAnIdentityRow() throws Exception {
        java.lang.reflect.Field mirrored =
                ProcessEngineConfigurationImpl.class.getDeclaredField("BRIDGE_MIRRORED_FIELDS");
        mirrored.setAccessible(true);
        assertThat(identityRows().stream().map(row -> row.field))
                .containsExactlyInAnyOrderElementsOf((java.util.Set<String>) mirrored.get(null));
    }

    @Test
    void aMirroredFieldSetBeforeTheBuildIsTheObjectTheGetterReturnsBeforeInitAndAfterTheBuild() {
        // `history` (a name) and `historyLevel` (an object) name the same setting, and the engine derives the name
        // from the level: they are built apart
        assertIdentityAfterBuild(identityRows().stream()
                .filter(row -> !row.field.equals("historyLevel"))
                .toList());
        assertIdentityAfterBuild(identityRows().stream()
                .filter(row -> row.field.equals("historyLevel"))
                .toList());
    }

    private static void assertIdentityAfterBuild(List<IdentityRow> rows) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setJdbcUrl("jdbc:h2:mem:cb-identity-" + rows.size() + ";DB_CLOSE_DELAY=1000");
        rows.forEach(row -> row.set.accept(configuration));

        // before init() the getters read the protected fields, as in Fluxnova 7
        assertIdentity(configuration, rows, row -> row.getBeforeInit, "before init()");
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertIdentity(configuration, rows, row -> row.get, "after the build");
        } finally {
            engine.close();
        }
    }

    private static void assertIdentity(
            StandaloneInMemProcessEngineConfiguration configuration,
            List<IdentityRow> rows,
            java.util.function.Function<
                            IdentityRow, java.util.function.Function<StandaloneInMemProcessEngineConfiguration, Object>>
                    getter,
            String when) {
        org.assertj.core.api.SoftAssertions.assertSoftly(soft -> {
            for (IdentityRow row : rows) {
                Object actual;
                try {
                    actual = getter.apply(row).apply(configuration);
                } catch (UnsupportedOperationException unbackedGetter) {
                    // a field Fluxnova 7 subclasses read directly: the protected field is the member
                    actual = protectedField(configuration, row.field);
                }
                if (row.expected instanceof Boolean) {
                    soft.assertThat(actual).as(row.field + " " + when).isEqualTo(row.expected);
                } else {
                    soft.assertThat(actual).as(row.field + " " + when).isSameAs(row.expected);
                }
            }
        });
    }

    private static Object protectedField(Object configuration, String name) {
        for (Class<?> c = configuration.getClass(); c != null; c = c.getSuperclass()) {
            try {
                java.lang.reflect.Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(configuration);
            } catch (NoSuchFieldException notHere) {
                continue;
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("no field " + name);
    }

    private static org.finos.fluxnova.bpm.engine.impl.batch.BatchJobHandler<?> handlerOfType(String type) {
        org.finos.fluxnova.bpm.engine.impl.batch.BatchJobHandler<?> handler =
                org.mockito.Mockito.mock(org.finos.fluxnova.bpm.engine.impl.batch.BatchJobHandler.class);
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
                        processEnginePlugins.add(Bridge.toForeign(
                                operaton, org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin.class));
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
    void pluginsListedInFluxnovaCfgXmlRunOnTheEngine() {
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
        // it): the foreign caller gets a Fluxnova 7 ProcessEngineException of the same message over the original
        org.finos.fluxnova.bpm.engine.ProcessEngineException failure =
                new org.finos.fluxnova.bpm.engine.ProcessEngineException("subclass init failed");

        assertThatThrownBy(failingWith(failure, "cb-hosted-failing-registered")::buildProcessEngine)
                .isExactlyInstanceOf(org.finos.fluxnova.bpm.engine.ProcessEngineException.class)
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

    /** A Fluxnova 7 engine exception of a class the bridge has no mapping of its own for. */
    static final class SubclassFailure extends org.finos.fluxnova.bpm.engine.ProcessEngineException {
        SubclassFailure(String message) {
            super(message);
        }
    }

    private static <C extends StandaloneInMemProcessEngineConfiguration> C named(C configuration, String name) {
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        return configuration;
    }

    private static FluxnovaBridgePlugin bridgePlugin(
            org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration) {
        List<FluxnovaBridgePlugin> bridges = configuration.getProcessEnginePlugins().stream()
                .filter(FluxnovaBridgePlugin.class::isInstance)
                .map(FluxnovaBridgePlugin.class::cast)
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

    /** A Fluxnova 7 plugin recording its calls; public for fluxnova.cfg.xml. */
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

    /** An Operaton plugin recording its calls; public for fluxnova.cfg.xml. */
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
