/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** Registration through the engine configuration, invalid settings, and what {@code bpm-platform.xml} can configure. */
class HealthProbesPluginTest {

    private static final Set<Class<?>> CONVERTIBLE =
            Set.of(String.class, int.class, long.class, float.class, boolean.class);

    final HealthProbesPlugin plugin = new HealthProbesPlugin();

    @RegisterExtension
    final ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurator(configuration -> {
                plugin.setRequiredProcessDefinitionKeys(List.of("wait-process"));
                configuration.getProcessEnginePlugins().add(plugin);
            })
            .closeEngineAfterEachTest()
            .build();

    @Test
    void theRegisteredPluginServesTheEngineOfTheExtension() {
        assertThat(plugin.isEngineStarted()).isTrue();

        CheckResult before = plugin.getHealthChecks().check("deployments");

        assertThat(before.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(before.detail()).contains("[wait-process]");
    }

    @Test
    @Deployment(resources = "processes/wait-process.bpmn20.xml")
    void aDeployedRequiredDefinitionMakesTheDeploymentsCheckUp() {
        assertThat(plugin.getHealthChecks().check("deployments").status()).isEqualTo(HealthStatus.UP);
    }

    @Test
    void healthChecksBeforeTheEngineIsBuiltAreRefused() {
        HealthProbesPlugin unregistered = new HealthProbesPlugin();

        assertThat(unregistered.isEngineStarted()).isFalse();
        assertThatThrownBy(unregistered::getHealthChecks)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("has not been built yet");
    }

    @Test
    void aSecondEngineWithTheSameInstanceIsRefused() {
        HealthProbesPlugin shared = new HealthProbesPlugin();
        var first = TestEngines.build(shared, false);
        try {
            assertThatThrownBy(() -> TestEngines.build(shared, false))
                    .hasStackTraceContaining("serves one process engine");
        } finally {
            first.close();
            shared.close();
        }
    }

    @Test
    void invalidSettingsStopTheEngineNamingTheSetting() {
        assertInvalid(p -> p.setDatabaseTimeoutMillis(0), "databaseTimeoutMillis must be between 1 and 60000");
        assertInvalid(p -> p.setDatabaseTimeoutMillis(60_001), "databaseTimeoutMillis must be between 1 and 60000");
        assertInvalid(p -> p.setCheckTimeoutMillis(-5), "checkTimeoutMillis must be between 1 and 60000");
        assertInvalid(p -> p.setFailedJobThreshold(-1), "failedJobThreshold must be between 0 and 100000");
        assertInvalid(p -> p.setFailedJobThreshold(100_001), "failedJobThreshold must be between 0 and 100000");
        assertInvalid(p -> p.setCacheTtlMillis(-1), "cacheTtlMillis must be between 0 and 60000");
        assertInvalid(p -> p.setCacheTtlMillis(60_001), "cacheTtlMillis must be between 0 and 60000");
        assertInvalid(p -> p.setMinimumDeployments(-1), "minimumDeployments must be >= 0");
        assertInvalid(p -> p.setRequiredProcessDefinitionKeys(List.of("ok", " ")), "requiredProcessDefinitionKeys");
    }

    @Test
    void theTimeoutBoundsAreAccepted() {
        for (long millis : new long[] {1, HealthProbesPlugin.MAX_TIMEOUT_MILLIS}) {
            HealthProbesPlugin p = new HealthProbesPlugin();
            p.setDatabaseTimeoutMillis(millis);
            p.setCheckTimeoutMillis(millis);
            p.setCacheTtlMillis(millis == 1 ? 0 : millis);
            p.setFailedJobThreshold(millis == 1 ? 0 : HealthProbesPlugin.MAX_FAILED_JOB_THRESHOLD);
            TestEngines.build(p, false).close();
            p.close();
        }
    }

    private static void assertInvalid(java.util.function.Consumer<HealthProbesPlugin> setting, String message) {
        HealthProbesPlugin p = new HealthProbesPlugin();
        setting.accept(p);
        Throwable failure = catchThrowable(() -> TestEngines.build(p, false));
        assertThat(failure).isNotNull();
        StringBuilder all = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            all.append(t.getMessage()).append('\n');
        }
        assertThat(all.toString()).contains(message);
    }

    @Test
    void everyDocumentedSettingCanBeAppliedLikeBpmPlatformXmlDoes() throws Exception {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("databaseTimeoutMillis", "1500");
        properties.put("checkTimeoutMillis", "700");
        properties.put("jobExecutorRequired", "false");
        properties.put("cacheTtlMillis", "1200");
        properties.put("failedJobThreshold", "7");
        properties.put("minimumDeployments", "2");
        properties.put("requiredProcessDefinitionKeysCsv", "order, invoice");
        HealthProbesPlugin applied = new HealthProbesPlugin();

        PropertyHelper.applyProperties(applied, properties);

        assertThat(applied.getRequiredProcessDefinitionKeys()).containsExactly("order", "invoice");
        assertThat(field(applied, "databaseTimeoutMillis")).isEqualTo(1500L);
        assertThat(field(applied, "checkTimeoutMillis")).isEqualTo(700L);
        assertThat(field(applied, "jobExecutorRequired")).isEqualTo(false);
        assertThat(field(applied, "cacheTtlMillis")).isEqualTo(1200L);
        assertThat(field(applied, "failedJobThreshold")).isEqualTo(7L);
        assertThat(field(applied, "minimumDeployments")).isEqualTo(2);
    }

    private static Object field(HealthProbesPlugin target, String name) throws Exception {
        java.lang.reflect.Field field = HealthProbesPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    @Test
    void malformedTextIsRefusedWithoutEchoingTheValue() {
        Throwable failure = catchThrowable(() -> PropertyHelper.applyProperties(
                new HealthProbesPlugin(), Map.of("requiredProcessDefinitionKeysCsv", "order,,s3cr3t")));

        assertThat(failure).isNotNull();
        StringBuilder all = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            all.append(t.getMessage()).append('\n');
        }
        assertThat(all.toString()).doesNotContain("s3cr3t").contains("requiredProcessDefinitionKeysCsv");
    }

    /** Class guard: a setting of a type the engine cannot convert needs a text setter. */
    @Test
    void everySettingOfAnUnconvertibleTypeHasATextSetter() {
        List<String> missing = new ArrayList<>();
        for (Method setter : HealthProbesPlugin.class.getMethods()) {
            if (!setter.getName().startsWith("set")
                    || setter.getParameterCount() != 1
                    || CONVERTIBLE.contains(setter.getParameterTypes()[0])
                    || setter.getName().endsWith("Csv")
                    || setter.getDeclaringClass() != HealthProbesPlugin.class) {
                continue;
            }
            boolean hasTextSetter = false;
            for (Method other : HealthProbesPlugin.class.getMethods()) {
                if (other.getName().equals(setter.getName() + "Csv")
                        && other.getParameterTypes().length == 1
                        && other.getParameterTypes()[0] == String.class) {
                    hasTextSetter = true;
                }
            }
            if (!hasTextSetter) {
                missing.add(setter.getName());
            }
        }
        assertThat(missing)
                .as("settings that bpm-platform.xml cannot carry and have no text setter")
                .isEmpty();
    }
}
