/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.github.kthoms.operaton.connector.kubernetesjob.internal.ClusterClients;
import io.github.kthoms.operaton.connector.kubernetesjob.internal.KubernetesJobWorker;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that runs the external tasks of one topic as Kubernetes Jobs. A service task with {@code
 * operaton:type="external"} and the configured {@code operaton:topic} (default {@code kubernetes-job}) starts a Job
 * from its input parameters, waits for it without holding an engine thread, and completes, fails or throws a BPMN
 * error when it has finished.
 *
 * <pre>{@code
 * KubernetesJobConfig config = new KubernetesJobConfig();
 * config.setKubeconfig("/etc/operaton/kubeconfig");
 * config.setAllowedNamespaces(List.of("batch"));
 * config.setAllowedImages(List.of("registry\\.example\\.com/batch/.*"));
 * configuration.getProcessEnginePlugins().add(new KubernetesJobConnectorPlugin(config));
 * }</pre>
 *
 * <p>The configuration is validated when the engine is configured: an invalid value stops the engine, with the
 * property in the message. So does a cluster that cannot be reached when the engine is built (the worker lists the
 * Jobs of every allowed namespace before it serves a task); a cluster that goes away later is waited for. One plugin
 * instance serves one engine. Thread-safe once the engine is built. Call {@link #close()} after closing the engine:
 * it stops the worker and releases the Kubernetes client; Jobs that run stay in the cluster and are picked up again
 * when an engine node starts.
 */
public class KubernetesJobConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private KubernetesJobConfig config;
    private KubernetesJobSettings settings;
    private KubernetesClient client;
    private KubernetesJobWorker worker;

    public KubernetesJobConnectorPlugin() {
        this(new KubernetesJobConfig());
    }

    public KubernetesJobConnectorPlugin(KubernetesJobConfig config) {
        this.config = config;
    }

    /** The configuration; set it before the engine is built. */
    public synchronized void setConfig(KubernetesJobConfig config) {
        this.config = config;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        settings = config.resolve();
    }

    @Override
    public synchronized void postProcessEngineBuild(ProcessEngine processEngine) {
        if (worker != null) {
            throw new IllegalStateException(
                    "This plugin serves one engine already; register a plugin instance per engine");
        }
        if (settings == null) {
            throw new IllegalStateException("The plugin was not configured by a process engine configuration");
        }
        client = ClusterClients.create(settings);
        KubernetesJobWorker starting = null;
        try {
            starting = new KubernetesJobWorker(processEngine, client, settings);
            starting.start();
            worker = starting;
        } catch (RuntimeException e) {
            if (starting != null) {
                starting.close();
            }
            client.close();
            client = null;
            throw e;
        }
    }

    /** The validated settings, available after the engine configuration was initialised. */
    public synchronized KubernetesJobSettings getSettings() {
        if (settings == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return settings;
    }

    /** The worker, available after the engine was built. */
    public synchronized KubernetesJobWorker getWorker() {
        if (worker == null) {
            throw new IllegalStateException("The plugin has not been started by a process engine yet");
        }
        return worker;
    }

    @Override
    public synchronized void close() {
        if (worker != null) {
            worker.close();
        }
        if (client != null) {
            client.close();
        }
    }
}
