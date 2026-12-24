/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.openfeature.sdk.EvaluationContext;
import dev.openfeature.sdk.FeatureProvider;
import dev.openfeature.sdk.NoOpProvider;
import dev.openfeature.sdk.OpenFeatureAPI;
import dev.openfeature.sdk.ProviderEvaluation;
import dev.openfeature.sdk.providers.memory.Flag;
import dev.openfeature.sdk.providers.memory.InMemoryProvider;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.slf4j.LoggerFactory;

/** Bad configuration, provider errors, a missing plugin, engines side by side. */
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
        assertThat(event.getFormattedMessage()).contains("'k'").contains("the default value is used");
        assertThat(event.getFormattedMessage())
                .contains("flag service unreachable")
                .contains("java.lang.IllegalStateException");
    }

    @Test
    void anUnknownFlagAndATypeMismatchWarnToo() {
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of("s", text("x")))));
        Engines.deploy(engine, "unknown", Engines.gateway("unknown", "${flag('absent', true)}"));
        Engines.deploy(engine, "mismatch", Engines.gateway("mismatch", "${flag('s', true)}"));

        String unknown =
                engine.getRuntimeService().startProcessInstanceByKey("unknown").getId();
        String mismatch =
                engine.getRuntimeService().startProcessInstanceByKey("mismatch").getId();

        assertThat(Engines.activeTask(engine, unknown)).isEqualTo("yes");
        assertThat(Engines.activeTask(engine, mismatch)).isEqualTo("yes");
        assertThat(log.list).hasSize(2);
        assertThat(log.list.get(0).getFormattedMessage()).contains("'absent'");
        assertThat(log.list.get(1).getFormattedMessage()).contains("'s'");
    }

    /**
     * Without the plugin, JUEL cannot resolve {@code flag}: the engine refuses the deployment while parsing the model
     * (the engine's own message), so a model that needs the plugin never runs on an engine without it.
     */
    @Test
    void anEngineWithoutThePluginRefusesTheDeploymentAsAnUnresolvedFunction() {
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
                    .hasMessageContaining("Error while parsing process")
                    .hasMessageContaining("Could not resolve function 'flag'")
                    .rootCause()
                    .hasMessage("Could not resolve function 'flag'");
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

        assertThatThrownBy(() -> engines.start(plugin))
                .hasStackTraceContaining("no OpenFeature provider for domain")
                .hasStackTraceContaining("and no global default provider");
    }

    /** An InMemoryProvider that cannot initialize, like a flag service client that cannot reach its service. */
    static final class FailingInitProvider extends InMemoryProvider {
        static final IllegalStateException CAUSE = new IllegalStateException("flag service down at start");

        FailingInitProvider() {
            super(Map.of());
        }

        @Override
        public void initialize(EvaluationContext evaluationContext) {
            throw CAUSE;
        }
    }

    /** A provider handed to the plugin must initialize: the engine refuses to start otherwise (fail loudly). */
    @Test
    void aProviderHandedToThePluginThatFailsToInitializeRefusesTheEngineStart() {
        FeatureFlagsPlugin plugin = Engines.plugin(new FailingInitProvider());

        assertThatThrownBy(() -> engines.start(plugin))
                .hasStackTraceContaining("feature-flags: the OpenFeature provider for domain '" + plugin.getDomain()
                        + "' failed to initialize")
                .hasStackTraceContaining("flag service down at start")
                .rootCause()
                .isSameAs(FailingInitProvider.CAUSE);
    }

    /** An InMemoryProvider whose initialize blocks until the latch is released, like a flag service still connecting. */
    static final class SlowInitProvider extends InMemoryProvider {
        final CountDownLatch release = new CountDownLatch(1);

        SlowInitProvider() {
            super(Map.of(
                    "k",
                    Flag.<Boolean>builder()
                            .variant("v", false)
                            .defaultVariant("v")
                            .build()));
        }

        @Override
        public void initialize(EvaluationContext evaluationContext) throws Exception {
            release.await();
            super.initialize(evaluationContext);
        }
    }

    /**
     * A provider the application binds itself with the non-awaiting {@code setProvider(domain, provider)} does not hold
     * the engine start: evaluations fall back with a WARN naming the not-yet-initialized state until it is ready.
     */
    @Test
    void aProviderBoundByTheApplicationThatIsNotReadyYetYieldsTheDefaultUntilItIsReady() {
        String domain = "late-" + java.util.UUID.randomUUID();
        SlowInitProvider slow = new SlowInitProvider();
        OpenFeatureAPI.getInstance().setProvider(domain, slow);
        try {
            FeatureFlagsPlugin plugin = new FeatureFlagsPlugin();
            plugin.setDomain(domain);
            ProcessEngine engine = engines.start(plugin);
            Engines.deploy(engine, "route", Engines.gateway("route", "${flag('k', true)}"));

            String id = engine.getRuntimeService()
                    .startProcessInstanceByKey("route")
                    .getId();

            assertThat(Engines.activeTask(engine, id)).isEqualTo("yes");
            assertThat(log.list).hasSize(1);
            ILoggingEvent event = log.list.get(0);
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("'k'").contains("the default value is used");
            assertThat(event.getFormattedMessage()).containsIgnoringCase("not yet initialized");

            slow.release.countDown();
            await().atMost(java.time.Duration.ofSeconds(10)).untilAsserted(() -> {
                String next = engine.getRuntimeService()
                        .startProcessInstanceByKey("route")
                        .getId();
                assertThat(Engines.activeTask(engine, next)).isEqualTo("no");
            });
        } finally {
            slow.release.countDown();
        }
    }

    /** The same binding with a provider whose initialize throws: the engine starts, evaluations fall back with a WARN. */
    @Test
    void aProviderBoundByTheApplicationThatFailsToInitializeYieldsTheDefaultAndAWarning() {
        String domain = "broken-init-" + java.util.UUID.randomUUID();
        OpenFeatureAPI.getInstance().setProvider(domain, new FailingInitProvider());
        FeatureFlagsPlugin plugin = new FeatureFlagsPlugin();
        plugin.setDomain(domain);
        ProcessEngine engine = engines.start(plugin);
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('k', true)}"));

        await().atMost(java.time.Duration.ofSeconds(10)).untilAsserted(() -> {
            log.list.clear();
            String id = engine.getRuntimeService()
                    .startProcessInstanceByKey("route")
                    .getId();
            assertThat(Engines.activeTask(engine, id)).isEqualTo("yes");
            assertThat(log.list).hasSize(1);
            assertThat(log.list.get(0).getLevel()).isEqualTo(Level.WARN);
            assertThat(log.list.get(0).getFormattedMessage()).contains("'k'").contains("the default value is used");
            assertThat(log.list.get(0).getFormattedMessage()).containsIgnoringCase("not yet initialized");
        });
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
        good.setProviderClass(GoldProvider.class.getName());
        ProcessEngine engine = engines.start(good);
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('tier', 'x') == 'gold'}"));
        String id =
                engine.getRuntimeService().startProcessInstanceByKey("route").getId();
        assertThat(Engines.activeTask(engine, id)).isEqualTo("yes");
        assertThat(log.list)
                .as("the flag came from the instantiated provider, not from the default")
                .isEmpty();
    }

    /** A provider with a public no-argument constructor, for {@code providerClass}: the flag tier is gold. */
    public static final class GoldProvider extends InMemoryProvider {
        public GoldProvider() {
            super(Map.of("tier", text("gold")));
        }
    }

    /** OpenFeature's global default provider serves a domain without a provider of its own; the engine starts. */
    @Test
    void aGlobalDefaultProviderServesTheDomainWhenNoneIsBound() {
        OpenFeatureAPI api = OpenFeatureAPI.getInstance();
        FeatureProvider previous = api.getProvider();
        api.setProviderAndWait(new GoldProvider());
        try {
            FeatureFlagsPlugin plugin = new FeatureFlagsPlugin();
            plugin.setDomain("global-" + java.util.UUID.randomUUID());
            ProcessEngine engine = engines.start(plugin);
            Engines.deploy(engine, "route", Engines.gateway("route", "${flag('tier', 'x') == 'gold'}"));

            String id = engine.getRuntimeService()
                    .startProcessInstanceByKey("route")
                    .getId();

            assertThat(Engines.activeTask(engine, id)).isEqualTo("yes");
            assertThat(log.list).isEmpty();
        } finally {
            engines.close();
            api.setProviderAndWait(previous instanceof NoOpProvider ? new NoOpProvider() : previous);
        }
        assertThat(api.getProvider()).isInstanceOf(NoOpProvider.class);
    }

    /**
     * The edge OpenFeature's public API cannot see: one provider instance bound to the domain and also as the global
     * default looks like "no provider of its own" ({@code getProvider(domain) == getProvider()}), so the plugin cannot
     * tell it from a domain that merely inherits the default. Documented behaviour (README, Limitations): the plugin
     * binds its provider to the domain; the global default is untouched.
     */
    @Test
    void aProviderBoundToTheDomainAndAsDefaultIsReplacedInTheDomainOnly() {
        OpenFeatureAPI api = OpenFeatureAPI.getInstance();
        FeatureProvider previous = api.getProvider();
        GoldProvider shared = new GoldProvider();
        String domain = "shared-" + java.util.UUID.randomUUID();
        api.setProviderAndWait(shared);
        try {
            api.setProviderAndWait(domain, shared);
            FeatureProvider other = Engines.provider(Map.of("tier", text("silver")));
            FeatureFlagsPlugin plugin = new FeatureFlagsPlugin();
            plugin.setDomain(domain);
            plugin.setProvider(other);

            engines.start(plugin);

            assertThat(api.getProvider(domain)).isSameAs(other);
            assertThat(api.getProvider()).isSameAs(shared);
        } finally {
            engines.close();
            api.setProviderAndWait(previous instanceof NoOpProvider ? new NoOpProvider() : previous);
        }
    }

    /**
     * The plugin does not unbind its provider when the engine closes (the application owns it): a new engine with a
     * new provider in the same domain fails and the message names the remedies; after OpenFeature's shutdown it
     * starts and evaluates through the new provider.
     */
    // calls the global OpenFeatureAPI.shutdown(): safe only while test classes run sequentially (surefire's default
    // here)
    @Test
    void aProviderOfAClosedEngineStaysBoundAndTheMessageNamesTheRemedy() {
        FeatureFlagsPlugin first = Engines.plugin(Engines.provider(Map.of("tier", text("silver"))));
        engines.start(first);
        engines.close();

        FeatureFlagsPlugin second = Engines.plugin(new GoldProvider());
        second.setDomain(first.getDomain());
        assertThatThrownBy(() -> engines.start(second))
                .hasStackTraceContaining("is already bound to another provider")
                .hasStackTraceContaining("give each engine with its own provider its own domain")
                .hasStackTraceContaining("A provider stays bound after its engine closes")
                .hasStackTraceContaining("OpenFeatureAPI.getInstance().shutdown()");

        OpenFeatureAPI.getInstance().shutdown();
        FeatureFlagsPlugin third = Engines.plugin(new GoldProvider());
        third.setDomain(first.getDomain());
        ProcessEngine engine = engines.start(third);
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('tier', 'x') == 'gold'}"));
        String id =
                engine.getRuntimeService().startProcessInstanceByKey("route").getId();
        assertThat(Engines.activeTask(engine, id)).isEqualTo("yes");
    }

    /** The remedy "reuse the bound provider instance" of the refusal message: the same instance binds again. */
    @Test
    void theSameProviderInstanceCanBeBoundAgainByANewEngineOfTheSameDomain() {
        InMemoryProvider shared = Engines.provider(Map.of("tier", text("gold")));
        FeatureFlagsPlugin first = Engines.plugin(shared);
        engines.start(first);
        engines.close();

        FeatureFlagsPlugin second = Engines.plugin(shared);
        second.setDomain(first.getDomain());
        ProcessEngine engine = engines.start(second);
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('tier', 'x') == 'gold'}"));
        String id =
                engine.getRuntimeService().startProcessInstanceByKey("route").getId();

        assertThat(Engines.activeTask(engine, id)).isEqualTo("yes");
        assertThat(log.list).isEmpty();
    }

    /** bpm-platform.xml passes text only: the engine applies the properties with PropertyHelper. */
    @Test
    void thePropertiesOfABpmPlatformXmlConfigureAWorkingPlugin() {
        FeatureFlagsPlugin plugin = new FeatureFlagsPlugin();
        Map<String, String> properties = new java.util.LinkedHashMap<>();
        properties.put("domain", "xml-" + java.util.UUID.randomUUID());
        properties.put("providerClass", GoldProvider.class.getName());
        properties.put("contextVariablesText", "country, tier");
        org.operaton.bpm.container.impl.metadata.PropertyHelper.applyProperties(plugin, properties);

        assertThat(plugin.getContextVariables()).containsExactly("country", "tier");
        ProcessEngine engine = engines.start(plugin);
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('tier', 'x') == 'gold'}"));
        String id =
                engine.getRuntimeService().startProcessInstanceByKey("route").getId();

        assertThat(Engines.activeTask(engine, id)).isEqualTo("yes");
        assertThat(log.list).isEmpty();
    }

    /** The function is only usable inside an engine command; 2.0/2.1 return null, 2.2 throws: one message. */
    @Test
    void flagOutsideAnEngineCommandFailsWithThePluginsOwnMessage() {
        assertThatThrownBy(() -> EngineBinding.flag("k", true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("feature-flags: flag('k', ...) was evaluated outside of an engine command");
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
