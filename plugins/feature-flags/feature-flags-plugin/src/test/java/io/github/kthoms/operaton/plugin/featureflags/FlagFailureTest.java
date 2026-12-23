/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.openfeature.sdk.EvaluationContext;
import dev.openfeature.sdk.NoOpProvider;
import dev.openfeature.sdk.ProviderEvaluation;
import dev.openfeature.sdk.providers.memory.Flag;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.slf4j.LoggerFactory;

/** Rounds 2 and 3: bad configuration, provider errors, a missing plugin, engines side by side. */
class FlagFailureTest {

    private final Engines engines = new Engines();
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private final Logger hookLogger = (Logger) LoggerFactory.getLogger(FlagLogHook.class);

    @BeforeEach
    void attach() {
        log.start();
        hookLogger.addAppender(log);
        hookLogger.setLevel(Level.WARN);
    }

    @AfterEach
    void close() {
        hookLogger.detachAppender(log);
        engines.close();
    }

    /** A provider whose evaluations fail. */
    static final class BrokenProvider extends NoOpProvider {
        static final RuntimeException CAUSE = new IllegalStateException("flag service unreachable");

        @Override
        public ProviderEvaluation<Boolean> getBooleanEvaluation(String key, Boolean value, EvaluationContext ctx) {
            throw CAUSE;
        }
    }

    private static Flag<String> text(String value) {
        return Flag.<String>builder().variant("v", value).defaultVariant("v").build();
    }

    @Test
    void aProviderErrorYieldsTheDefaultAndAWarningWithTheCause() {
        ProcessEngine engine = engines.start(Engines.plugin(new BrokenProvider()));
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('k', true)}"));

        String id =
                engine.getRuntimeService().startProcessInstanceByKey("route").getId();

        assertThat(Engines.activeTask(engine, id)).isEqualTo("yes");
        assertThat(log.list).hasSize(1);
        ILoggingEvent event = log.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage()).contains("'k'").contains("default value true");
        assertThat(event.getThrowableProxy().getMessage()).contains("flag service unreachable");
    }

    @Test
    void anUnknownFlagAndATypeMismatchWarnToo() {
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of("s", text("x")))));
        Engines.deploy(engine, "unknown", Engines.gateway("unknown", "${flag('absent', true)}"));
        Engines.deploy(engine, "mismatch", Engines.gateway("mismatch", "${flag('s', true)}"));

        engine.getRuntimeService().startProcessInstanceByKey("unknown");
        engine.getRuntimeService().startProcessInstanceByKey("mismatch");

        assertThat(log.list).hasSize(2);
        assertThat(log.list.get(0).getFormattedMessage()).contains("'absent'");
        assertThat(log.list.get(1).getFormattedMessage()).contains("'s'");
    }

    @Test
    void anEngineWithoutThePluginFailsTheDeploymentLoudly() {
        ProcessEngine engine = new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration() {
            {
                setProcessEngineName("plain-" + java.util.UUID.randomUUID());
                setJdbcUrl("jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
                setJobExecutorActivate(false);
            }
        }.buildProcessEngine();
        try {
            assertThatThrownBy(() -> Engines.deploy(engine, "route", Engines.gateway("route", "${flag('k', true)}")))
                    .isInstanceOf(ProcessEngineException.class)
                    .hasStackTraceContaining("flag");
        } finally {
            engine.close();
        }
    }

    @Test
    void twoEnginesWithDifferentProvidersStayIsolated() {
        ProcessEngine first = engines.start(Engines.plugin(Engines.provider(Map.of("tier", text("gold")))));
        ProcessEngine second = engines.start(Engines.plugin(Engines.provider(Map.of("tier", text("silver")))));
        Engines.deploy(first, "route", Engines.gateway("route", "${flag('tier', 'x') == 'gold'}"));
        Engines.deploy(second, "route", Engines.gateway("route", "${flag('tier', 'x') == 'gold'}"));

        String a = first.getRuntimeService().startProcessInstanceByKey("route").getId();
        String b = second.getRuntimeService().startProcessInstanceByKey("route").getId();

        assertThat(Engines.activeTask(first, a)).isEqualTo("yes");
        assertThat(Engines.activeTask(second, b)).isEqualTo("no");
    }

    @Test
    void noProviderAnywhereRefusesTheEngineStart() {
        FeatureFlagsPlugin plugin = new FeatureFlagsPlugin();
        plugin.setDomain("unbound-" + java.util.UUID.randomUUID());

        assertThatThrownBy(() -> engines.start(plugin)).hasStackTraceContaining("no OpenFeature provider for domain");
    }

    @Test
    void aDomainOfAnotherProviderIsRefused() {
        FeatureFlagsPlugin first = Engines.plugin(Engines.provider(Map.of()));
        engines.start(first);
        FeatureFlagsPlugin second = Engines.plugin(Engines.provider(Map.of()));
        second.setDomain(first.getDomain());

        assertThatThrownBy(() -> engines.start(second)).hasStackTraceContaining("already bound to another provider");
    }

    @Test
    void invalidConfigurationFailsTheEngineStart() {
        FeatureFlagsPlugin blank = Engines.plugin(Engines.provider(Map.of()));
        blank.setDomain(" ");
        assertThatThrownBy(() -> engines.start(blank)).hasStackTraceContaining("domain must not be blank");

        FeatureFlagsPlugin reserved = Engines.plugin(Engines.provider(Map.of()), "tenantId");
        assertThatThrownBy(() -> engines.start(reserved)).hasStackTraceContaining("must not contain 'tenantId'");

        FeatureFlagsPlugin emptyName = Engines.plugin(Engines.provider(Map.of()));
        emptyName.setContextVariables(List.of(" "));
        assertThatThrownBy(() -> engines.start(emptyName)).hasStackTraceContaining("blank name");

        FeatureFlagsPlugin both = Engines.plugin(Engines.provider(Map.of()));
        both.setProviderClass(NoOpProvider.class.getName());
        assertThatThrownBy(() -> engines.start(both)).hasStackTraceContaining("either provider or providerClass");
    }

    @Test
    void aProviderClassIsInstantiatedAndABadOneFails() {
        FeatureFlagsPlugin bad = new FeatureFlagsPlugin();
        bad.setDomain("pc-" + java.util.UUID.randomUUID());
        bad.setProviderClass("java.lang.String");
        assertThatThrownBy(() -> engines.start(bad))
                .hasStackTraceContaining("is not a dev.openfeature.sdk.FeatureProvider");

        FeatureFlagsPlugin missing = new FeatureFlagsPlugin();
        missing.setDomain("pc-" + java.util.UUID.randomUUID());
        missing.setProviderClass("does.not.Exist");
        assertThatThrownBy(() -> engines.start(missing)).hasStackTraceContaining("does.not.Exist");

        FeatureFlagsPlugin good = new FeatureFlagsPlugin();
        good.setDomain("pc-" + java.util.UUID.randomUUID());
        good.setProviderClass(BrokenProvider.class.getName());
        ProcessEngine engine = engines.start(good);
        assertThat(engine).isNotNull();
    }

    @Test
    void contextVariablesTextIsSplitAndTrimmed() {
        FeatureFlagsPlugin plugin = new FeatureFlagsPlugin();
        plugin.setContextVariablesText(" a, b ,c");
        assertThat(plugin.getContextVariables()).containsExactly("a", "b", "c");
        plugin.setContextVariablesText("");
        assertThat(plugin.getContextVariables()).isEmpty();
    }

    @Test
    void registeringThePluginTwiceInOneEngineFails() {
        FeatureFlagsPlugin plugin = Engines.plugin(Engines.provider(Map.of()));
        org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration =
                new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("twice-" + java.util.UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        configuration.getProcessEnginePlugins().add(plugin);

        assertThatThrownBy(configuration::buildProcessEngine).hasStackTraceContaining("registered 2 times");
    }

    @Test
    void aPluginInsideACompositePluginIsFound() {
        FeatureFlagsPlugin plugin = Engines.plugin(Engines.provider(Map.of("tier", text("gold"))));
        org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration =
                new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("composite-" + java.util.UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setJobExecutorActivate(false);
        configuration
                .getProcessEnginePlugins()
                .add(new org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin(
                        new org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin(plugin)));
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            Engines.deploy(engine, "route", Engines.gateway("route", "${flag('tier', 'x') == 'gold'}"));
            String id = engine.getRuntimeService()
                    .startProcessInstanceByKey("route")
                    .getId();
            assertThat(Engines.activeTask(engine, id)).isEqualTo("yes");
        } finally {
            engine.close();
        }
    }

    @Test
    void onePluginInstanceCannotServeTwoEngines() {
        FeatureFlagsPlugin plugin = Engines.plugin(Engines.provider(Map.of()));
        engines.start(plugin);

        assertThatThrownBy(() -> engines.start(plugin)).hasStackTraceContaining("serves one engine");
    }
}
