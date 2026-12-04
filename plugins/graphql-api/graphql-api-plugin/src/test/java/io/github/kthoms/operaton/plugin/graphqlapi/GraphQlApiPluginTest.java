/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

class GraphQlApiPluginTest {

    @Test
    void theEngineIsNotAvailableBeforeTheEngineIsBuilt() {
        assertThatThrownBy(() -> new GraphQlApiPlugin().engine())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not part of a built engine");
    }

    @Test
    void refusesInvalidPageSizesBeforeTheEngineStarts() {
        GraphQlApiPlugin plugin = new GraphQlApiPlugin();
        plugin.setDefaultPageSize(0);
        assertThatThrownBy(() -> plugin.preInit(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("defaultPageSize must be at least 1");

        plugin.setDefaultPageSize(50);
        plugin.setMaxPageSize(10);
        assertThatThrownBy(() -> plugin.preInit(null))
                .hasMessageContaining("maxPageSize (10) must not be smaller than defaultPageSize (50)");
    }

    @Test
    void refusesToServeTwoEngines() {
        GraphQlApiPlugin plugin = new GraphQlApiPlugin();
        plugin.setAllowWithoutAuthorization(true);
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setJdbcUrl("jdbc:h2:mem:two-engines;DB_CLOSE_DELAY=1000");
        cfg.setProcessEngineName("first");
        cfg.setJobExecutorActivate(false);
        cfg.getProcessEnginePlugins().add(plugin);
        ProcessEngine first = cfg.buildProcessEngine();
        try {
            assertThat(plugin.engine()).isSameAs(first);
            assertThatThrownBy(() -> plugin.postProcessEngineBuild(first))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("more than one engine");
        } finally {
            first.close();
        }
    }

    @Test
    void usersNeedAUserId() {
        assertThatThrownBy(() -> new AuthenticatedUser(" ", java.util.List.of(), java.util.List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesInvalidQueryLimitsBeforeTheEngineStarts() {
        GraphQlApiPlugin plugin = new GraphQlApiPlugin();
        plugin.setMaxQueryDepth(0);
        assertThatThrownBy(() -> plugin.preInit(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxQueryDepth must be at least 1 but is 0");

        plugin.setMaxQueryDepth(5);
        plugin.setMaxQueryComplexity(0);
        assertThatThrownBy(() -> plugin.preInit(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxQueryComplexity must be at least 1 but is 0");
    }

    @Test
    void theSettingsCarryTheConfiguredLimitsAndSafeDefaults() {
        GraphQlApiSettings defaults = new GraphQlApiPlugin().settings();
        assertThat(defaults.maxQueryDepth()).isEqualTo(15);
        assertThat(defaults.maxQueryComplexity()).isEqualTo(5000);
        assertThat(defaults.allowedObjectTypes()).isEmpty();

        GraphQlApiPlugin plugin = new GraphQlApiPlugin();
        plugin.setMaxQueryDepth(3);
        plugin.setMaxQueryComplexity(7);
        plugin.setAllowedObjectTypes(java.util.Set.of("a.B"));
        assertThat(plugin.settings()).isEqualTo(new GraphQlApiSettings(100, 1000, 3, 7, java.util.Set.of("a.B")));
    }

    private static StandaloneInMemProcessEngineConfiguration engineConfiguration(String name, boolean authorization) {
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setProcessEngineName(name);
        cfg.setJobExecutorActivate(false);
        cfg.setAuthorizationEnabled(authorization);
        return cfg;
    }

    @Test
    void refusesToStartOnAnEngineWithoutAuthorization() {
        GraphQlApiPlugin plugin = new GraphQlApiPlugin();
        StandaloneInMemProcessEngineConfiguration cfg = engineConfiguration("no-authorization", false);
        cfg.getProcessEnginePlugins().add(plugin);

        assertThatThrownBy(cfg::buildProcessEngine)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Engine 'no-authorization' has authorization disabled")
                .hasMessageContaining("allowWithoutAuthorization=true");
    }

    @Test
    void theAfterBuildCheckAlsoRefusesAnEngineWithoutAuthorization() {
        GraphQlApiPlugin opener = new GraphQlApiPlugin();
        opener.setAllowWithoutAuthorization(true);
        StandaloneInMemProcessEngineConfiguration cfg = engineConfiguration("no-authorization-after", false);
        cfg.getProcessEnginePlugins().add(opener);
        ProcessEngine built = cfg.buildProcessEngine();
        try {
            assertThatThrownBy(() -> new GraphQlApiPlugin().postProcessEngineBuild(built))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("authorization disabled");
        } finally {
            built.close();
        }
    }

    @Test
    void startsWithoutAuthorizationOnlyWithTheExplicitOptIn() {
        GraphQlApiPlugin plugin = new GraphQlApiPlugin();
        plugin.setAllowWithoutAuthorization(true);
        StandaloneInMemProcessEngineConfiguration cfg = engineConfiguration("opt-in", false);
        cfg.getProcessEnginePlugins().add(plugin);

        ProcessEngine built = cfg.buildProcessEngine();
        try {
            assertThat(plugin.engine()).isSameAs(built);
        } finally {
            built.close();
        }
    }

    @Test
    void startsWithAuthorizationEnabledWithoutAnyOptIn() {
        GraphQlApiPlugin plugin = new GraphQlApiPlugin();
        StandaloneInMemProcessEngineConfiguration cfg = engineConfiguration("authorized", true);
        cfg.getProcessEnginePlugins().add(plugin);

        ProcessEngine built = cfg.buildProcessEngine();
        try {
            assertThat(plugin.engine()).isSameAs(built);
        } finally {
            built.close();
        }
    }
}
