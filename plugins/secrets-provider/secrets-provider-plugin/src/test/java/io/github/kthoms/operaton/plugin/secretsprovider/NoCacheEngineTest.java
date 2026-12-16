/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import static io.github.kthoms.operaton.plugin.secretsprovider.SecretFunctionEngineTest.assertLeak;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** With the cache switched off the leak check still knows the secrets resolved in the running command. */
@Deployment(resources = "processes/crm-sync.bpmn")
class NoCacheEngineTest {

    final CrmClient crm = new CrmClient();

    @RegisterExtension
    final ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurator(cfg -> {
                cfg.setBeans(Map.of("crmClient", crm));
                SecretsProviderPlugin plugin = new SecretsProviderPlugin();
                plugin.setCacheTtl(Duration.ZERO);
                cfg.getProcessEnginePlugins().add(plugin);
            })
            .closeEngineAfterEachTest()
            .build();

    @Test
    void aLeakIsDetectedWithoutTheCache() {
        assertLeak(
                catchThrowable(() -> engine.getRuntimeService().startProcessInstanceByKey("leak-result-variable")),
                "'token'");
    }

    @Test
    void theProcessStillRuns() {
        assertThat(engine.getRuntimeService()
                        .startProcessInstanceByKey("crm-sync", Map.of("customerId", "C-1"))
                        .isEnded())
                .isTrue();
        assertThat(crm.sendCalls).containsExactly(SecretFunctionEngineTest.TOKEN + "|C-1");
    }
}
