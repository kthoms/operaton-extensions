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
            throw new IllegalStateException("the Operaton engine '" + engine.getName() + "' (configuration " + origin
                    + ") runs without the CibsevenBridgePlugin: "
                    + "it was built before the bridge test support looked it up");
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
     * What CIB seven's rule and extension do after a test: delete the test's deployments, assert (when asked) that the
     * database and caches are clean, and always reset the id generator and the clock, also when one of the first steps
     * fails. A failure of the cleanup propagates; when the reset fails too, it is added to it as suppressed.
     */
    public static void finish(
            ProcessEngine engine,
            String deploymentId,
            List<String> additionalDeployments,
            boolean ensureCleanAfterTest) {
        Objects.requireNonNull(engine, "engine");
        try {
            TestHelper.deleteDeployment(engine, deploymentId);
            for (String additional : additionalDeployments) {
                TestHelper.deleteDeployment(engine, additional);
            }
            if (ensureCleanAfterTest) {
                TestHelper.assertAndEnsureCleanDbAndCache(engine);
            }
        } catch (RuntimeException | Error cleanupFailure) {
            try {
                reset(engine);
            } catch (RuntimeException | Error resetFailure) {
                cleanupFailure.addSuppressed(resetFailure);
            }
            throw cleanupFailure;
        }
        reset(engine);
    }

    private static void reset(ProcessEngine engine) {
        try {
            TestHelper.resetIdGenerator((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration());
        } finally {
            ClockUtil.reset();
        }
    }

    /** The CIB seven services and configuration of an engine, as the rule and the extension hold them. */
    public record Services(
            org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration,
            org.cibseven.bpm.engine.RepositoryService repository,
            org.cibseven.bpm.engine.RuntimeService runtime,
            org.cibseven.bpm.engine.TaskService task,
            org.cibseven.bpm.engine.HistoryService history,
            org.cibseven.bpm.engine.IdentityService identity,
            org.cibseven.bpm.engine.ManagementService management,
            org.cibseven.bpm.engine.FormService form,
            org.cibseven.bpm.engine.AuthorizationService authorization,
            org.cibseven.bpm.engine.CaseService caseService,
            org.cibseven.bpm.engine.FilterService filter,
            org.cibseven.bpm.engine.ExternalTaskService externalTask,
            org.cibseven.bpm.engine.DecisionService decision) {}

    /** The services of a CIB seven engine facade, with the configuration of the Operaton engine behind it. */
    public static Services services(org.cibseven.bpm.engine.ProcessEngine engine) {
        Objects.requireNonNull(engine, "engine");
        ProcessEngine operaton = Bridge.toOperaton(engine, ProcessEngine.class);
        return new Services(
                org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.of(
                        (ProcessEngineConfigurationImpl) operaton.getProcessEngineConfiguration()),
                engine.getRepositoryService(),
                engine.getRuntimeService(),
                engine.getTaskService(),
                engine.getHistoryService(),
                engine.getIdentityService(),
                engine.getManagementService(),
                engine.getFormService(),
                engine.getAuthorizationService(),
                engine.getCaseService(),
                engine.getFilterService(),
                engine.getExternalTaskService(),
                engine.getDecisionService());
    }
}
