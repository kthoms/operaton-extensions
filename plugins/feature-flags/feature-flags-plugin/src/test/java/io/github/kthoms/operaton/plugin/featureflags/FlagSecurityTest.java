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
import dev.openfeature.sdk.ImmutableStructure;
import dev.openfeature.sdk.NoOpProvider;
import dev.openfeature.sdk.ProviderEvaluation;
import dev.openfeature.sdk.Value;
import dev.openfeature.sdk.providers.memory.Flag;
import dev.openfeature.sdk.providers.memory.InMemoryProvider;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.LoggerFactory;

/** Data protection of the evaluation context, log hygiene, depth limit, concurrent binding, class loading. */
class FlagSecurityTest {

    private final Engines engines = new Engines();
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private final Logger hookLogger = (Logger) LoggerFactory.getLogger(FlagLogHook.class);
    private final Logger evaluatorLogger = (Logger) LoggerFactory.getLogger(FlagEvaluator.class);

    @BeforeEach
    void attach() {
        log.start();
        hookLogger.addAppender(log);
        hookLogger.setLevel(Level.DEBUG);
        evaluatorLogger.addAppender(log);
    }

    @AfterEach
    void close() {
        hookLogger.detachAppender(log);
        hookLogger.setLevel(null);
        evaluatorLogger.detachAppender(log);
        engines.close();
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    /** Records the context of the last evaluation. */
    private static InMemoryProvider capturing(AtomicReference<EvaluationContext> seen) {
        return Engines.provider(Map.of(
                "probe",
                Flag.<Boolean>builder()
                        .variant("on", true)
                        .variant("off", false)
                        .defaultVariant("off")
                        .contextEvaluator((flag, ctx) -> {
                            seen.set(ctx);
                            return true;
                        })
                        .build()));
    }

    private EvaluationContext run(ContextAttributes mode) {
        AtomicReference<EvaluationContext> seen = new AtomicReference<>();
        FeatureFlagsPlugin plugin = Engines.plugin(capturing(seen), "country");
        if (mode != null) {
            plugin.setContextAttributes(mode);
        }
        ProcessEngine engine = engines.start(plugin);
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('probe', false)}"));
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "route", "order-4711", Variables.createVariables().putValue("country", "DE"));
        assertThat(seen.get()).isNotNull();
        return seen.get();
    }

    @Test
    void allIsTheDefaultAndSendsTheClearTextAttributes() {
        EvaluationContext context = run(null);

        assertThat(new FeatureFlagsPlugin().getContextAttributes()).isEqualTo(ContextAttributes.ALL);
        assertThat(context.getTargetingKey()).isEqualTo("order-4711");
        assertThat(context.getValue("businessKey").asString()).isEqualTo("order-4711");
        assertThat(context.getValue("processDefinitionKey").asString()).isEqualTo("route");
        assertThat(context.getValue("processInstanceId")).isNotNull();
        assertThat(context.getValue("country").asString()).isEqualTo("DE");
    }

    @Test
    void hashedSendsTheSha256OfTheTargetingKeyAndTheBuiltInAttributes() throws Exception {
        EvaluationContext context = run(ContextAttributes.HASHED);

        assertThat(context.getTargetingKey()).isEqualTo(sha256("order-4711"));
        assertThat(context.getValue("businessKey").asString()).isEqualTo(sha256("order-4711"));
        assertThat(context.getValue("processDefinitionKey").asString()).isEqualTo(sha256("route"));
        assertThat(context.getValue("processInstanceId").asString()).matches("[0-9a-f]{64}");
        assertThat(context.getValue("processDefinitionId").asString()).matches("[0-9a-f]{64}");
        assertThat(context.getValue("tenantId"))
                .as("no tenant, nothing to hash")
                .isNull();
        assertThat(context.getValue("country").asString())
                .as("configured variables are the application's choice, sent as they are")
                .isEqualTo("DE");
    }

    @Test
    void noneSendsNoTargetingKeyAndNoBuiltInAttribute() {
        EvaluationContext context = run(ContextAttributes.NONE);

        assertThat(context.getTargetingKey()).isNull();
        for (String name : FlagEvaluator.RESERVED_ATTRIBUTES) {
            assertThat(context.getValue(name)).as(name).isNull();
        }
        assertThat(context.keySet()).containsExactly("country");
    }

    @Test
    void theTextSetterParsesAnyCaseAndRefusesOtherText() {
        FeatureFlagsPlugin plugin = new FeatureFlagsPlugin();
        plugin.setContextAttributesText(" Hashed ");
        assertThat(plugin.getContextAttributes()).isEqualTo(ContextAttributes.HASHED);

        assertThatThrownBy(() -> plugin.setContextAttributesText("md5"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must be one of all, hashed, none, got 'md5'");
        assertThatThrownBy(() -> plugin.setContextAttributesText(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    // S1

    /** A provider whose string evaluations fail. */
    static final class BrokenStringProvider extends NoOpProvider {
        static final RuntimeException CAUSE = new IllegalStateException("flag service unreachable");

        @Override
        public ProviderEvaluation<String> getStringEvaluation(String key, String value, EvaluationContext ctx) {
            throw CAUSE;
        }
    }

    @Test
    void theWarningCarriesNeitherTheDefaultNorTheStackTraceButDebugHasTheTrace() {
        ProcessEngine engine = engines.start(Engines.plugin(new BrokenStringProvider()));
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('k', 'sensitive-default-value') == 'x'}"));

        engine.getRuntimeService().startProcessInstanceByKey("route");

        // the gateway evaluates its condition and the negated one, so there are two failed evaluations
        List<ILoggingEvent> warns =
                log.list.stream().filter(e -> e.getLevel() == Level.WARN).toList();
        assertThat(warns).hasSize(2).allSatisfy(warn -> {
            assertThat(warn.getFormattedMessage())
                    .contains("'k'")
                    .contains("java.lang.IllegalStateException")
                    .contains("flag service unreachable")
                    .contains("error code")
                    .doesNotContain("sensitive-default-value");
            assertThat(warn.getThrowableProxy()).as("no stack trace at WARN").isNull();
        });
        List<ILoggingEvent> debugs =
                log.list.stream().filter(e -> e.getLevel() == Level.DEBUG).toList();
        assertThat(debugs)
                .hasSize(2)
                .allSatisfy(debug ->
                        assertThat(debug.getThrowableProxy().getMessage()).contains("flag service unreachable"));
    }

    // S2

    private static Map<String, Object> nestedMaps(int levels) {
        Map<String, Object> inner = new HashMap<>(Map.of("leaf", "x"));
        for (int i = 1; i < levels; i++) {
            inner = new HashMap<>(Map.of("n", inner));
        }
        return inner;
    }

    @Test
    void aValueNested64LevelsDeepIsCarriedAndOneNested65IsRefused() {
        assertThat(FlagEvaluator.toValue("v", nestedMaps(FlagEvaluator.MAX_DEPTH)))
                .isNotNull();
        assertThatThrownBy(() -> FlagEvaluator.toValue("v", nestedMaps(FlagEvaluator.MAX_DEPTH + 1)))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("nested more than 64 levels deep");

        List<Object> list = new ArrayList<>();
        List<Object> cursor = list;
        for (int i = 1; i < 65; i++) {
            List<Object> next = new ArrayList<>();
            cursor.add(next);
            cursor = next;
        }
        assertThatThrownBy(() -> FlagEvaluator.toValue("v", list)).isInstanceOf(ProcessEngineException.class);
    }

    @Test
    void aSelfContainingMapFailsTheCommandWithAClearExceptionNotAStackOverflow() {
        Map<String, Object> self = new HashMap<>();
        self.put("me", self);
        List<Object> selfList = new ArrayList<>();
        selfList.add(selfList);

        assertThatThrownBy(() -> FlagEvaluator.toValue("process variable 'v'", self))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("process variable 'v'")
                .hasMessageContaining("contains itself");
        assertThatThrownBy(() -> FlagEvaluator.toValue("v", selfList)).isInstanceOf(ProcessEngineException.class);

        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of()), "v"));
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('probe', false)}"));
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "route",
                                Variables.createVariables().putValueTyped("v", Variables.untypedValue(self, true))))
                .isInstanceOf(ProcessEngineException.class)
                .hasStackTraceContaining("contains itself");
    }

    private static Value nestedValue(int levels) {
        Value value = new Value("leaf");
        for (int i = 0; i < levels; i++) {
            value = new Value(new ImmutableStructure(Map.of("n", value)));
        }
        return value;
    }

    @Test
    void aProviderValueBeyondTheDepthLimitFailsToConvertAndAtTheLimitConverts() {
        assertThat(FlagEvaluator.toJava(nestedValue(FlagEvaluator.MAX_DEPTH))).isInstanceOf(Map.class);
        assertThatThrownBy(() -> FlagEvaluator.toJava(nestedValue(FlagEvaluator.MAX_DEPTH + 1)))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("nested more than 64 levels deep");
    }

    /** Provider whose object flag is nested 65 levels deep. */
    static final class DeepProvider extends NoOpProvider {
        @Override
        public ProviderEvaluation<Value> getObjectEvaluation(String key, Value value, EvaluationContext ctx) {
            return ProviderEvaluation.<Value>builder().value(nestedValue(65)).build();
        }
    }

    /** A provider value that cannot be converted is a provider error: the default and a WARN without values. */
    @Test
    void aTooDeepProviderValueYieldsTheDefaultAndAWarning() {
        ProcessEngine engine = engines.start(Engines.plugin(new DeepProvider()));
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('obj', defaults).size() == 1}"));

        String id = engine.getRuntimeService()
                .startProcessInstanceByKey("route", Variables.createVariables().putValue("defaults", Map.of("d", "1")))
                .getId();

        assertThat(Engines.activeTask(engine, id)).isEqualTo("yes");
        assertThat(log.list)
                .filteredOn(e -> e.getLevel() == Level.WARN)
                .singleElement()
                .satisfies(e -> assertThat(e.getFormattedMessage())
                        .contains("'obj'")
                        .contains("nested more than 64 levels deep"));
    }

    // S3

    /** Initializing slowly keeps the window between the domain check and the bind open for the other engine. */
    static final class SlowBindProvider extends InMemoryProvider {
        SlowBindProvider() {
            super(Map.of());
        }

        @Override
        public void initialize(EvaluationContext evaluationContext) throws Exception {
            Thread.sleep(500);
            super.initialize(evaluationContext);
        }
    }

    @Test
    void twoEnginesBindingTheSameDomainConcurrentlyExactlyOneWins() throws Exception {
        String domain = "race-" + UUID.randomUUID();
        FeatureFlagsPlugin first = Engines.plugin(new SlowBindProvider());
        first.setDomain(domain);
        FeatureFlagsPlugin second = Engines.plugin(new SlowBindProvider());
        second.setDomain(domain);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<ProcessEngine>> results = new ArrayList<>();
            for (FeatureFlagsPlugin plugin : List.of(first, second)) {
                Callable<ProcessEngine> start = () -> {
                    go.await();
                    return engines.start(plugin);
                };
                results.add(pool.submit(start));
            }
            go.countDown();

            int started = 0;
            int refused = 0;
            for (Future<ProcessEngine> result : results) {
                try {
                    result.get();
                    started++;
                } catch (java.util.concurrent.ExecutionException e) {
                    refused++;
                    assertThat(e).hasStackTraceContaining("already bound to another provider");
                }
            }
            assertThat(started).as("engines that started").isEqualTo(1);
            assertThat(refused).as("engines that failed loudly").isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * The window between the check and the bind is tiny, so the engine test above rarely hits it: this one hammers
     * {@code bindProvider} of two plugins on one fresh domain per round, released together by a barrier. Without the
     * lock both bind in some round.
     */
    @Test
    void concurrentBindsOfOneDomainNeverBothSucceed() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 500; round++) {
                String domain = "hammer-" + UUID.randomUUID();
                java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(2);
                List<Future<Boolean>> results = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    FeatureFlagsPlugin plugin = Engines.plugin(Engines.provider(Map.of()));
                    plugin.setDomain(domain);
                    results.add(pool.submit(() -> {
                        barrier.await();
                        try {
                            plugin.bindProvider();
                            return true;
                        } catch (IllegalStateException e) {
                            assertThat(e).hasMessageContaining("already bound to another provider");
                            return false;
                        }
                    }));
                }
                int wins = 0;
                for (Future<Boolean> result : results) {
                    if (result.get()) {
                        wins++;
                    }
                }
                assertThat(wins).as("binds that won in round %d", round).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // S4

    /** Set by the static initializer of {@link Marker}. */
    static final AtomicBoolean INITIALIZED = new AtomicBoolean();

    /** Not a FeatureProvider; its static initializer must not run when the plugin refuses it. */
    public static final class Marker {
        static {
            INITIALIZED.set(true);
        }
    }

    @Test
    void aProviderClassOfTheWrongTypeIsRefusedBeforeItsStaticInitializerRuns() {
        FeatureFlagsPlugin plugin = new FeatureFlagsPlugin();
        plugin.setDomain("marker-" + UUID.randomUUID());
        plugin.setProviderClass(Marker.class.getName());

        assertThatThrownBy(() -> engines.start(plugin))
                .hasStackTraceContaining("is not a dev.openfeature.sdk.FeatureProvider");
        assertThat(INITIALIZED).as("static initializer ran").isFalse();
    }
}
