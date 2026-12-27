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

    /** The bean a configuration resource declares the engine configuration as, as in CIB seven and Operaton. */
    static final String CONFIGURATION_BEAN_NAME = "processEngineConfiguration";

    /**
     * The Operaton engine of a configuration resource, built once and then looked up by its name, with the bridge
     * plugin added to the configuration when it has none. The {@code processEngineConfiguration} bean of the resource
     * is an Operaton engine configuration, or a CIB seven one the bridge hosts ({@code
     * org.cibseven.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration} or a subclass, as an extension's
     * {@code camunda.cfg.xml} names it): the engine is built from the Operaton configuration behind it, so an
     * {@code init()} the subclass overrides runs.
     *
     * @throws IllegalStateException when the engine of that name already exists without the bridge plugin, or the
     *     bean is neither an Operaton nor a hosted CIB seven configuration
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
     * expressions), without its cast to an Operaton configuration: a CIB seven configuration bean converts to the
     * Operaton configuration behind it.
     */
    private static ProcessEngineConfigurationImpl parseConfiguration(String configurationResource) {
        org.springframework.beans.factory.support.DefaultListableBeanFactory beanFactory =
                new org.springframework.beans.factory.support.DefaultListableBeanFactory();
        // an Operaton plugin listed in a CIB seven configuration's processEnginePlugins (typed as CIB seven plugins)
        // converts to its bridge facade, which the configuration hands to Operaton's plugin list; nothing else converts
        org.springframework.core.convert.support.GenericConversionService conversions =
                new org.springframework.core.convert.support.GenericConversionService();
        conversions.addConverter(
                org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin.class,
                org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin.class,
                plugin -> Bridge.toForeign(plugin, org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin.class));
        beanFactory.setConversionService(conversions);
        org.springframework.beans.factory.xml.XmlBeanDefinitionReader reader =
                new org.springframework.beans.factory.xml.XmlBeanDefinitionReader(beanFactory);
        reader.setValidationMode(org.springframework.beans.factory.xml.XmlBeanDefinitionReader.VALIDATION_XSD);
        reader.loadBeanDefinitions(new org.springframework.core.io.ClassPathResource(configurationResource));
        Object bean = beanFactory.getBean(CONFIGURATION_BEAN_NAME);
        ProcessEngineConfigurationImpl configuration;
        if (bean instanceof ProcessEngineConfigurationImpl operaton) {
            configuration = operaton;
        } else if (bean instanceof org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl foreign) {
            configuration = org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.operatonOf(foreign);
        } else {
            throw new IllegalStateException("the bean '" + CONFIGURATION_BEAN_NAME + "' of " + configurationResource
                    + " is a " + bean.getClass().getName()
                    + ", neither an Operaton nor a CIB seven ProcessEngineConfigurationImpl");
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
