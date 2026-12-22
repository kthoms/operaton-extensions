/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.kubernetesjob.internal.ClusterClients;
import io.github.kthoms.operaton.connector.kubernetesjob.internal.KubernetesJobWorker;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * The identity of an engine in the cluster: one per database, whatever the engines are named. Engines are built with
 * the plugin on the real cluster (the worker lists the Jobs when it starts).
 */
class KubernetesJobEngineIdentityTest {

    private static ProcessEngine build(String database, KubernetesJobConnectorPlugin plugin) {
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("default");
        configuration.setJdbcUrl("jdbc:h2:mem:identity-" + database + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setProcessEnginePlugins(List.of(plugin));
        return configuration.buildProcessEngine();
    }

    private static KubernetesJobConnectorPlugin plugin(String engineId) {
        KubernetesJobConfig config = ClusterSupport.config();
        config.setEngineId(engineId);
        return new KubernetesJobConnectorPlugin(config);
    }

    @Test
    void enginesOnSeparateDatabasesDifferEvenWhenBothAreNamedDefaultAndNodesOfOneDatabaseAgree() {
        String shared = UUID.randomUUID().toString();
        KubernetesJobConnectorPlugin a = plugin(null);
        KubernetesJobConnectorPlugin sameDatabaseAsA = plugin(null);
        KubernetesJobConnectorPlugin b = plugin(null);
        ProcessEngine engineA = build(shared, a);
        ProcessEngine nodeOfA = build(shared, sameDatabaseAsA);
        ProcessEngine engineB = build(UUID.randomUUID().toString(), b);
        try {
            assertThat(engineA.getName()).isEqualTo(engineB.getName()).isEqualTo("default");
            String idA = a.getWorker().engineId();

            assertThat(idA).isEqualTo(engineA.getProcessEngineConfiguration().getInstallationId());
            assertThat(sameDatabaseAsA.getWorker().engineId()).isEqualTo(idA);
            assertThat(b.getWorker().engineId()).isNotEqualTo(idA);
            // the same activity instance id of two engines is two Jobs
            assertThat(KubernetesJobNames.jobName("operaton", idA, "run:1"))
                    .isNotEqualTo(
                            KubernetesJobNames.jobName("operaton", b.getWorker().engineId(), "run:1"));
            assertThat(KubernetesJobNames.isLabelValue(idA)).isTrue();
        } finally {
            a.close();
            sameDatabaseAsA.close();
            b.close();
            engineA.close();
            nodeOfA.close();
            engineB.close();
        }
    }

    @Test
    void anExplicitEngineIdWins() {
        KubernetesJobConnectorPlugin plugin = plugin("billing-engine");
        ProcessEngine engine = build(UUID.randomUUID().toString(), plugin);
        try {
            assertThat(plugin.getWorker().engineId()).isEqualTo("billing-engine");
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void anInstallationIdThatIsNotTheOneInTheDatabaseStopsTheWorkerLoudly() {
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
        configuration.setJdbcUrl("jdbc:h2:mem:identity-mismatch-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        ProcessEngine engine = configuration.buildProcessEngine();
        KubernetesJobSettings settings = ClusterSupport.config().resolve();
        try (var client = ClusterClients.create(settings)) {
            // normal case: the stored id is the configured one
            new KubernetesJobWorker(engine, client, settings).close();

            // another id in the database than the one this node holds
            engine.getManagementService().setProperty("operaton.installation.id", "somebody-else");
            assertThatThrownBy(() -> new KubernetesJobWorker(engine, client, settings))
                    .isInstanceOf(KubernetesJobConnectorException.class)
                    .hasMessageContaining("is not the one stored in its database ('somebody-else')")
                    .hasMessageContaining("engine-id");

            // no id in the database
            engine.getManagementService().deleteProperty("operaton.installation.id");
            assertThatThrownBy(() -> new KubernetesJobWorker(engine, client, settings))
                    .isInstanceOf(KubernetesJobConnectorException.class)
                    .hasMessageContaining("(none)");

            // an explicit engine-id needs no stored id
            KubernetesJobConfig explicit = ClusterSupport.config();
            explicit.setEngineId("chosen");
            new KubernetesJobWorker(engine, client, explicit.resolve()).close();
        } finally {
            engine.close();
        }
    }
}
