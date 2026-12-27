/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import org.finos.fluxnova.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.test.TestHelper;
import org.operaton.bpm.engine.impl.util.ClockUtil;

/**
 * What Fluxnova 7's test API ({@code ProcessEngineExtension}; Fluxnova dropped the JUnit4 {@code ProcessEngineRule})
 * does around a test, over an Operaton engine: look up or build the engine with the bridge plugin, deploy the
 * Fluxnova 7 {@code @Deployment} of the test, and clean up after it. Operaton's own test helper does the work; only
 * the Fluxnova 7 annotation, which it does not know, is read here.
 */
public final class TestSupport {

    /** The configuration resource Fluxnova 7's test API loads by default. */
    public static final String DEFAULT_CONFIGURATION_RESOURCE = "fluxnova.cfg.xml";

    private TestSupport() {}

    /** The bean a configuration resource declares the engine configuration as, as in Fluxnova 7 and Operaton. */
    static final String CONFIGURATION_BEAN_NAME = "processEngineConfiguration";

    /**
     * The Operaton engine of a configuration resource, built once and then looked up by its name, with the bridge
     * plugin added to the configuration when it has none. The {@code processEngineConfiguration} bean of the resource
     * is an Operaton engine configuration, or a Fluxnova 7 one the bridge hosts ({@code
     * org.finos.fluxnova.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration} or a subclass, as an extension's
     * {@code fluxnova.cfg.xml} names it): the engine is built from the Operaton configuration behind it, so an
     * {@code init()} the subclass overrides runs.
     *
     * @throws IllegalStateException when the engine of that name already exists without the bridge plugin, or the
     *     bean is neither an Operaton nor a hosted Fluxnova 7 configuration
     */
    public static ProcessEngine engine(String configurationResource) {
        Objects.requireNonNull(configurationResource, "configurationResource");
        ProcessEngineConfigurationImpl configuration = parseConfiguration(configurationResource);
        ProcessEngine engine = TestHelper.getProcessEngine(configuration, bridgePluginAdder());
        requireBridgePlugin(engine, configurationResource);
        return engine;
    }

    /**
     * What Operaton's {@code BeansConfigurationHelper} does (an XSD-validated Spring bean file, the beans available to
     * expressions), without its cast to an Operaton configuration: a Fluxnova 7 configuration bean converts to the
     * Operaton configuration behind it.
     */
    private static ProcessEngineConfigurationImpl parseConfiguration(String configurationResource) {
        org.springframework.beans.factory.support.DefaultListableBeanFactory beanFactory =
                new org.springframework.beans.factory.support.DefaultListableBeanFactory();
        // an Operaton plugin listed in a Fluxnova 7 configuration's processEnginePlugins (typed as Fluxnova 7 plugins)
        // converts to its bridge facade, which the configuration hands to Operaton's plugin list; nothing else converts
        org.springframework.core.convert.support.GenericConversionService conversions =
                new org.springframework.core.convert.support.GenericConversionService();
        conversions.addConverter(
                org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin.class,
                org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin.class,
                plugin -> Bridge.toForeign(plugin, org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin.class));
        beanFactory.setConversionService(conversions);
        org.springframework.beans.factory.xml.XmlBeanDefinitionReader reader =
                new org.springframework.beans.factory.xml.XmlBeanDefinitionReader(beanFactory);
        reader.setValidationMode(org.springframework.beans.factory.xml.XmlBeanDefinitionReader.VALIDATION_XSD);
        reader.loadBeanDefinitions(new org.springframework.core.io.ClassPathResource(configurationResource));
        Object bean = beanFactory.getBean(CONFIGURATION_BEAN_NAME);
        ProcessEngineConfigurationImpl configuration;
        if (bean instanceof ProcessEngineConfigurationImpl operaton) {
            configuration = operaton;
        } else if (bean instanceof org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl foreign) {
            configuration = org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.operatonOf(foreign);
        } else {
            throw new IllegalStateException("the bean '" + CONFIGURATION_BEAN_NAME + "' of " + configurationResource
                    + " is a " + bean.getClass().getName()
                    + ", neither an Operaton nor a Fluxnova 7 ProcessEngineConfigurationImpl");
        }
        if (configuration.getBeans() == null) {
            configuration.setBeans(new org.operaton.bpm.engine.impl.cfg.SpringBeanFactoryProxyMap(beanFactory));
        }
        return configuration;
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
        all.add(new FluxnovaBridgePlugin());
        return all;
    }

    private static boolean hasBridgePlugin(ProcessEngineConfigurationImpl configuration) {
        return configuration.getProcessEnginePlugins().stream().anyMatch(FluxnovaBridgePlugin.class::isInstance);
    }

    private static void requireBridgePlugin(ProcessEngine engine, String origin) {
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        if (!hasBridgePlugin(configuration)) {
            throw new IllegalStateException("the Operaton engine '" + engine.getName() + "' (configuration " + origin
                    + ") runs without the FluxnovaBridgePlugin: "
                    + "it was built before the bridge test support looked it up");
        }
    }

    /**
     * Deploys what the Fluxnova 7 {@code @Deployment} of a test names.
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
     * What Fluxnova 7's rule and extension do after a test: delete the test's deployments, assert (when asked) that the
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

    /** The Fluxnova 7 services and configuration of an engine, as the rule and the extension hold them. */
    public record Services(
            org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration,
            org.finos.fluxnova.bpm.engine.RepositoryService repository,
            org.finos.fluxnova.bpm.engine.RuntimeService runtime,
            org.finos.fluxnova.bpm.engine.TaskService task,
            org.finos.fluxnova.bpm.engine.HistoryService history,
            org.finos.fluxnova.bpm.engine.IdentityService identity,
            org.finos.fluxnova.bpm.engine.ManagementService management,
            org.finos.fluxnova.bpm.engine.FormService form,
            org.finos.fluxnova.bpm.engine.AuthorizationService authorization,
            org.finos.fluxnova.bpm.engine.CaseService caseService,
            org.finos.fluxnova.bpm.engine.FilterService filter,
            org.finos.fluxnova.bpm.engine.ExternalTaskService externalTask,
            org.finos.fluxnova.bpm.engine.DecisionService decision) {}

    /** The services of a Fluxnova 7 engine facade, with the configuration of the Operaton engine behind it. */
    public static Services services(org.finos.fluxnova.bpm.engine.ProcessEngine engine) {
        Objects.requireNonNull(engine, "engine");
        ProcessEngine operaton = Bridge.toOperaton(engine, ProcessEngine.class);
        return new Services(
                org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.of(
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
