/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import io.github.kthoms.operaton.plugin.cibsevenbridge.CibsevenBridgePlugin;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import org.cibseven.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.test.TestHelper;
import org.operaton.bpm.engine.impl.util.ClockUtil;

/**
 * What CIB seven's test API ({@code ProcessEngineRule}, {@code ProcessEngineExtension}) does around a test, over an
 * Operaton engine: look up or build the engine with the bridge plugin, deploy the CIB seven {@code @Deployment} of the
 * test, and clean up after it. Operaton's own test helper does the work; only the CIB seven annotation, which it does
 * not know, is read here.
 */
public final class TestSupport {

    /** The configuration resource CIB seven's test API loads by default. */
    public static final String DEFAULT_CONFIGURATION_RESOURCE = "camunda.cfg.xml";

    private TestSupport() {}

    /**
     * The Operaton engine of a configuration resource (an Operaton engine configuration, as CIB seven's
     * {@code camunda.cfg.xml} would declare a CIB seven one), built once and then looked up by its name, with the
     * bridge plugin added to the configuration when it has none.
     *
     * @throws IllegalStateException when the engine of that name already exists without the bridge plugin
     */
    public static ProcessEngine engine(String configurationResource) {
        Objects.requireNonNull(configurationResource, "configurationResource");
        ProcessEngine engine = TestHelper.getProcessEngine(configurationResource, bridgePluginAdder());
        requireBridgePlugin(engine, configurationResource);
        return engine;
    }

    private static Consumer<ProcessEngineConfigurationImpl> bridgePluginAdder() {
        return configuration -> {
            if (!hasBridgePlugin(configuration)) {
                configuration.setProcessEnginePlugins(withBridgePlugin(configuration.getProcessEnginePlugins()));
            }
        };
    }

    private static List<ProcessEnginePlugin> withBridgePlugin(List<ProcessEnginePlugin> plugins) {
        List<ProcessEnginePlugin> all = new java.util.ArrayList<>(plugins);
        all.add(new CibsevenBridgePlugin());
        return all;
    }

    private static boolean hasBridgePlugin(ProcessEngineConfigurationImpl configuration) {
        return configuration.getProcessEnginePlugins().stream().anyMatch(CibsevenBridgePlugin.class::isInstance);
    }

    private static void requireBridgePlugin(ProcessEngine engine, String origin) {
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        if (!hasBridgePlugin(configuration)) {
            throw new IllegalStateException(
                    "the Operaton engine '" + engine.getName() + "' (configuration " + origin
                            + ") runs without the CibsevenBridgePlugin: it was built before the bridge test support looked it up");
        }
    }

    /**
     * Deploys what the CIB seven {@code @Deployment} of a test names.
     *
     * @param methodAnnotation the annotation of the test method, or {@code null} when it has none (the annotation of
     *     the test class or a superclass is used then)
     * @return the deployment id, or {@code null} when the test has no {@code @Deployment}
     */
    public static String deploy(
            ProcessEngine engine, Class<?> testClass, String methodName, Deployment methodAnnotation) {
        Objects.requireNonNull(engine, "engine");
        Objects.requireNonNull(testClass, "testClass");
        Deployment annotation = methodAnnotation;
        boolean onMethod = true;
        Class<?> annotatedClass = testClass;
        if (annotation == null) {
            onMethod = false;
            for (Class<?> type = testClass; type != null && type != Object.class; type = type.getSuperclass()) {
                annotation = type.getAnnotation(Deployment.class);
                if (annotation != null) {
                    annotatedClass = type;
                    break;
                }
            }
        }
        if (annotation == null) {
            return null;
        }
        return TestHelper.annotationDeploymentSetUp(
                engine, annotation.resources(), annotatedClass, onMethod, methodName);
    }

    /**
     * What CIB seven's rule and extension do after a test: delete the test's deployments, reset the id generator and
     * the clock, and (when asked) assert that the database and caches are clean.
     */
    public static void finish(
            ProcessEngine engine,
            String deploymentId,
            List<String> additionalDeployments,
            boolean ensureCleanAfterTest) {
        Objects.requireNonNull(engine, "engine");
        TestHelper.deleteDeployment(engine, deploymentId);
        for (String additional : additionalDeployments) {
            TestHelper.deleteDeployment(engine, additional);
        }
        if (ensureCleanAfterTest) {
            TestHelper.assertAndEnsureCleanDbAndCache(engine);
        }
        TestHelper.resetIdGenerator((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration());
        ClockUtil.reset();
    }
}
