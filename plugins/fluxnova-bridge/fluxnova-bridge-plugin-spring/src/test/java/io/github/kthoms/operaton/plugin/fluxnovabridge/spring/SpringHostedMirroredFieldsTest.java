/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import javax.sql.DataSource;
import org.finos.fluxnova.bpm.engine.ProcessEngine;
import org.finos.fluxnova.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.finos.fluxnova.bpm.engine.spring.SpringProcessEngineConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;

/**
 * The mirrored protected fields on the hosted Spring configuration ({@code new SpringProcessEngineConfiguration()}):
 * what an extension sets through a Fluxnova 7 setter is what the getter returns before {@code init()} and after the
 * build, as in Fluxnova 7. The Spring data source is the one exception to identity: Camunda 7.24's Spring configuration
 * wraps it in a {@link TransactionAwareDataSourceProxy} on the setter and returns the proxy, and so does the bridge.
 */
class SpringHostedMirroredFieldsTest {

    @Test
    void theDataSourceSetBeforeInitIsTheTransactionAwareProxyOverIt() {
        DataSource dataSource = h2("cb-spring-ds-get");
        SpringProcessEngineConfiguration configuration = runnable(new SpringProcessEngineConfiguration(), dataSource);

        DataSource beforeInit = configuration.getDataSource();

        assertThat(beforeInit).isInstanceOf(TransactionAwareDataSourceProxy.class);
        assertThat(((TransactionAwareDataSourceProxy) beforeInit).getTargetDataSource())
                .isSameAs(dataSource);
        assertThat(ProcessEngineConfigurationImpl.operatonOf(configuration).getDataSource())
                .isSameAs(beforeInit);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThat(configuration.getDataSource()).isSameAs(beforeInit);
            assertThat(ProcessEngineConfigurationImpl.operatonOf(configuration).getDataSource())
                    .isSameAs(beforeInit);
        } finally {
            engine.close();
        }
    }

    @Test
    void theSetterWinsOverADataSourceFieldASubclassWroteEarlier() {
        // a data source no engine can open: if init() copied this stale field over the setter's value, the build
        // would fail at its first connection
        DataSource stale = new org.springframework.jdbc.datasource.SimpleDriverDataSource(
                new org.h2.Driver(), "jdbc:h2:file:/nonexistent-cb-bridge/stale;IFEXISTS=TRUE", "sa", "");
        DataSource dataSource = h2("cb-spring-ds-field");
        SpringProcessEngineConfiguration configuration = new SpringProcessEngineConfiguration() {
            {
                this.dataSource = stale;
            }
        };
        runnable(configuration, dataSource);

        assertThat(((TransactionAwareDataSourceProxy) configuration.getDataSource()).getTargetDataSource())
                .isSameAs(dataSource);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            DataSource live =
                    ProcessEngineConfigurationImpl.operatonOf(configuration).getDataSource();
            assertThat(live).isInstanceOf(TransactionAwareDataSourceProxy.class);
            assertThat(((TransactionAwareDataSourceProxy) live).getTargetDataSource())
                    .isSameAs(dataSource);
            assertThat(configuration.getDataSource()).isSameAs(live);
        } finally {
            engine.close();
        }
    }

    /** One row per entry of {@code BRIDGE_MIRRORED_FIELDS}; {@link #everyMirroredFieldHasARow} keeps them complete. */
    private record Row(
            String field,
            String expectation,
            Consumer<SpringProcessEngineConfiguration> set,
            Function<SpringProcessEngineConfiguration, Object> getBeforeInit,
            Function<SpringProcessEngineConfiguration, Object> getAfterBuild,
            Predicate<Object> matches) {

        static Row same(
                String field,
                Object expected,
                Consumer<SpringProcessEngineConfiguration> set,
                Function<SpringProcessEngineConfiguration, Object> get) {
            return new Row(field, "the very object " + expected, set, get, get, actual -> actual == expected);
        }

        static Row equal(
                String field,
                Object expected,
                Consumer<SpringProcessEngineConfiguration> set,
                Function<SpringProcessEngineConfiguration, Object> get) {
            return new Row(field, "equal to " + expected, set, get, get, expected::equals);
        }
    }

    private static List<Row> rows(DataSource dataSource) {
        List<String> groups = new ArrayList<>(List.of("g"));
        List<String> users = new ArrayList<>(List.of("u"));
        List<org.finos.fluxnova.bpm.engine.impl.batch.BatchJobHandler<?>> batch =
                new ArrayList<>(List.of(handlerOfType("spring-identity-batch")));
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
        String jdbcUrl = new String("jdbc:h2:mem:cb-spring-identity-url");
        String name = new String("cb-spring-identity");
        String history = new String("full");
        org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel level =
                org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY;
        org.finos.fluxnova.bpm.engine.impl.el.ExpressionManager manager = Bridge.toForeign(
                new org.operaton.bpm.engine.impl.el.JuelExpressionManager(),
                org.finos.fluxnova.bpm.engine.impl.el.ExpressionManager.class);
        AbstractProcessEnginePlugin plugin = new AbstractProcessEnginePlugin() {};
        return List.of(
                Row.same("adminGroups", groups, c -> c.setAdminGroups(groups), c -> c.getAdminGroups()),
                Row.same("adminUsers", users, c -> c.setAdminUsers(users), c -> c.getAdminUsers()),
                Row.equal(
                        "authorizationEnabled",
                        true,
                        c -> c.setAuthorizationEnabled(true),
                        c -> c.isAuthorizationEnabled()),
                Row.equal("cmmnEnabled", false, c -> c.setCmmnEnabled(false), c -> c.isCmmnEnabled()),
                Row.same(
                        "customBatchJobHandlers",
                        batch,
                        c -> c.setCustomBatchJobHandlers(batch),
                        c -> c.getCustomBatchJobHandlers()),
                Row.same(
                        "customEventHandlers",
                        events,
                        c -> c.setCustomEventHandlers(events),
                        c -> c.getCustomEventHandlers()),
                Row.same(
                        "customPostCmmnTransformListeners",
                        cmmnPost,
                        c -> c.setCustomPostCmmnTransformListeners(cmmnPost),
                        c -> c.getCustomPostCmmnTransformListeners()),
                Row.same(
                        "customPreCmmnTransformListeners",
                        cmmnPre,
                        c -> c.setCustomPreCmmnTransformListeners(cmmnPre),
                        c -> c.getCustomPreCmmnTransformListeners()),
                Row.same(
                        "databaseSchemaUpdate",
                        schemaUpdate,
                        c -> c.setDatabaseSchemaUpdate(schemaUpdate),
                        c -> field(c, "databaseSchemaUpdate")),
                new Row(
                        "dataSource",
                        "a TransactionAwareDataSourceProxy over " + dataSource,
                        c -> c.setDataSource(dataSource),
                        c -> c.getDataSource(),
                        c -> c.getDataSource(),
                        actual -> actual instanceof TransactionAwareDataSourceProxy proxy
                                && proxy.getTargetDataSource() == dataSource),
                Row.equal(
                        "enforceHistoryTimeToLive",
                        false,
                        c -> c.setEnforceHistoryTimeToLive(false),
                        c -> field(c, "enforceHistoryTimeToLive")),
                Row.same(
                        "expressionManager",
                        manager,
                        c -> c.setExpressionManager(manager),
                        c -> c.getExpressionManager()),
                Row.same("history", history, c -> c.setHistory(history), c -> field(c, "history")),
                Row.same("historyLevel", level, c -> c.setHistoryLevel(level), c -> c.getHistoryLevel()),
                Row.equal("isMetricsEnabled", false, c -> c.setMetricsEnabled(false), c -> c.isMetricsEnabled()),
                Row.same("jdbcUrl", jdbcUrl, c -> c.setJdbcUrl(jdbcUrl), c -> field(c, "jdbcUrl")),
                Row.equal(
                        "jobExecutorActivate",
                        true,
                        c -> c.setJobExecutorActivate(true),
                        c -> field(c, "jobExecutorActivate")),
                Row.same(
                        "postParseListeners",
                        bpmnPost,
                        c -> c.setCustomPostBPMNParseListeners(bpmnPost),
                        c -> c.getCustomPostBPMNParseListeners()),
                Row.same(
                        "preParseListeners",
                        bpmnPre,
                        c -> c.setCustomPreBPMNParseListeners(bpmnPre),
                        c -> c.getCustomPreBPMNParseListeners()),
                Row.same("processEngineName", name, c -> c.setProcessEngineName(name), c -> c.getProcessEngineName()),
                new Row(
                        "processEnginePlugins",
                        "the very plugin " + plugin,
                        c -> c.getProcessEnginePlugins().add(plugin),
                        // before init the list is the configuration's own, as in Fluxnova 7
                        c -> c.getProcessEnginePlugins().stream()
                                .filter(p -> p == plugin)
                                .findFirst()
                                .orElse(null),
                        // after the build the Fluxnova 7 plugins run inside the bridge plugin, a composite of them
                        c -> c.getProcessEnginePlugins().stream()
                                .filter(
                                        org.finos.fluxnova.bpm.engine.impl.cfg.CompositeProcessEnginePlugin.class
                                                ::isInstance)
                                .map(org.finos.fluxnova.bpm.engine.impl.cfg.CompositeProcessEnginePlugin.class::cast)
                                .flatMap(composite -> composite.getPlugins().stream())
                                .filter(p -> p == plugin)
                                .findFirst()
                                .orElse(null),
                        actual -> actual == plugin));
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyMirroredFieldHasARow() throws Exception {
        java.lang.reflect.Field mirrored =
                ProcessEngineConfigurationImpl.class.getDeclaredField("BRIDGE_MIRRORED_FIELDS");
        mirrored.setAccessible(true);
        assertThat(rows(h2("cb-spring-rows")).stream().map(Row::field))
                .containsExactlyInAnyOrderElementsOf((java.util.Set<String>) mirrored.get(null));
    }

    @Test
    void aMirroredFieldSetBeforeInitIsWhatTheGetterReturnsBeforeInitAndAfterTheBuild() {
        // `history` (a name) and `historyLevel` (an object) name the same setting, and the engine derives the name
        // from the level: they are built apart
        DataSource first = h2("cb-spring-identity-1");
        assertBeforeAndAfter(
                first,
                rows(first).stream()
                        .filter(row -> !row.field().equals("historyLevel"))
                        .toList());
        DataSource second = h2("cb-spring-identity-2");
        assertBeforeAndAfter(
                second,
                rows(second).stream()
                        .filter(row -> row.field().equals("historyLevel"))
                        .toList());
    }

    private static void assertBeforeAndAfter(DataSource dataSource, List<Row> rows) {
        SpringProcessEngineConfiguration configuration = runnable(new SpringProcessEngineConfiguration(), dataSource);
        rows.forEach(row -> row.set().accept(configuration));

        org.assertj.core.api.SoftAssertions.assertSoftly(soft -> {
            for (Row row : rows) {
                soft.assertThat(row.getBeforeInit().apply(configuration))
                        .as(row.field() + " before init(), expected " + row.expectation())
                        .matches(row.matches());
            }
        });
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            org.assertj.core.api.SoftAssertions.assertSoftly(soft -> {
                for (Row row : rows) {
                    soft.assertThat(row.getAfterBuild().apply(configuration))
                            .as(row.field() + " after the build, expected " + row.expectation())
                            .matches(row.matches());
                }
            });
        } finally {
            engine.close();
        }
    }

    /** A field Fluxnova 7 subclasses read directly, whose getter the bridge does not back. */
    private static Object field(Object configuration, String name) {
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

    private static DataSource h2(String name) {
        return new org.springframework.jdbc.datasource.SimpleDriverDataSource(
                new org.h2.Driver(), "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000", "sa", "");
    }

    /** What Operaton's Spring init needs: a data source, a transaction manager, a context. */
    private static SpringProcessEngineConfiguration runnable(
            SpringProcessEngineConfiguration configuration, DataSource dataSource) {
        org.springframework.context.support.GenericApplicationContext context =
                new org.springframework.context.support.GenericApplicationContext();
        context.refresh();
        configuration.setDataSource(dataSource);
        configuration.setTransactionManager(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource));
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setApplicationContext(context);
        return configuration;
    }
}
