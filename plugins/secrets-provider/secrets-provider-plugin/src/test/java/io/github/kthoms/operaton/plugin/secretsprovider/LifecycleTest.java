/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import static io.github.kthoms.operaton.plugin.secretsprovider.SecretFunctionEngineTest.assertLeak;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.variable.serializer.StringValueSerializer;
import org.operaton.bpm.engine.impl.variable.serializer.TypedValueSerializer;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The leak check is in place when the engine object is created (before its job executor can run a job), and a
 * serializer that a later plugin registers is checked too.
 */
@Deployment(resources = "processes/crm-sync.bpmn")
class LifecycleTest {

    /** Records the serializer classes at its postInit (it runs after the secrets provider's) and adds one. */
    static final class LaterPlugin extends AbstractProcessEnginePlugin {
        final List<String> seenAtPostInit = new ArrayList<>();

        @Override
        public void postInit(ProcessEngineConfigurationImpl configuration) {
            for (TypedValueSerializer<?> serializer :
                    configuration.getVariableSerializers().getSerializers()) {
                seenAtPostInit.add(serializer.getClass().getSimpleName() + ":" + serializer.getName());
            }
            // a serializer of its own that takes over every string
            configuration
                    .getVariableSerializers()
                    .addSerializer(
                            new StringValueSerializer() {
                                @Override
                                public String getName() {
                                    return "audited-string";
                                }
                            },
                            0);
        }
    }

    final LaterPlugin later = new LaterPlugin();

    @RegisterExtension
    final ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurator(cfg -> {
                cfg.setBeans(Map.of("crmClient", new CrmClient()));
                cfg.getProcessEnginePlugins().add(new SecretsProviderPlugin());
                cfg.getProcessEnginePlugins().add(later);
            })
            .closeEngineAfterEachTest()
            .build();

    @Test
    void theCheckIsInstalledInPostInit() {
        assertThat(later.seenAtPostInit)
                .isNotEmpty()
                .allMatch(
                        entry -> entry.startsWith("LeakGuardSerializer:") || entry.startsWith("NullValueSerializer:"));
        assertThat(later.seenAtPostInit).contains("LeakGuardSerializer:string");
    }

    @Test
    void aSerializerRegisteredByALaterPluginIsCheckedToo() {
        TypedValueSerializer<?> first = ((ProcessEngineConfigurationImpl)
                        engine.getProcessEngine().getProcessEngineConfiguration())
                .getVariableSerializers()
                .getSerializers()
                .get(0);
        assertThat(first.getName()).isEqualTo("audited-string");
        assertThat(first.getClass().getSimpleName()).isEqualTo("LeakGuardSerializer");

        assertLeak(
                catchThrowable(() -> engine.getRuntimeService().startProcessInstanceByKey("leak-result-variable")),
                "'token'");
    }
}
