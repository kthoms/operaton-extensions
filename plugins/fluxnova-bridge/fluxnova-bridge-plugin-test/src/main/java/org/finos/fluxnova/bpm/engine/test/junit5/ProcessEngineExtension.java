// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.test.junit5;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.TestSupport;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.function.Supplier;
import org.finos.fluxnova.bpm.engine.AuthorizationService;
import org.finos.fluxnova.bpm.engine.CaseService;
import org.finos.fluxnova.bpm.engine.DecisionService;
import org.finos.fluxnova.bpm.engine.ExternalTaskService;
import org.finos.fluxnova.bpm.engine.FilterService;
import org.finos.fluxnova.bpm.engine.FormService;
import org.finos.fluxnova.bpm.engine.HistoryService;
import org.finos.fluxnova.bpm.engine.IdentityService;
import org.finos.fluxnova.bpm.engine.ManagementService;
import org.finos.fluxnova.bpm.engine.ProcessEngine;
import org.finos.fluxnova.bpm.engine.ProcessEngineServices;
import org.finos.fluxnova.bpm.engine.RepositoryService;
import org.finos.fluxnova.bpm.engine.RuntimeService;
import org.finos.fluxnova.bpm.engine.TaskService;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.finos.fluxnova.bpm.engine.impl.util.ClockUtil;
import org.finos.fluxnova.bpm.engine.repository.Deployment;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.BeforeTestExecutionCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolutionException;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.junit.jupiter.api.extension.TestInstancePostProcessor;
import org.junit.jupiter.api.extension.TestWatcher;

/**
 * Fluxnova 7's JUnit 5 extension for process tests, over an Operaton engine: it looks up or builds the engine (an
 * Operaton engine configuration in {@code fluxnova.cfg.xml}, or the engine given to {@link #useProcessEngine}, the bridge
 * plugin added when missing), injects it into {@code ProcessEngine} fields and parameters, deploys the
 * {@link org.finos.fluxnova.bpm.engine.test.Deployment} of the test, and deletes it and resets the clock after it. The
 * services are the Fluxnova 7 ones: facades over the Operaton engine's.
 *
 * <p>Not backed: {@code RequiredHistoryLevel} and {@code RequiredDatabase} (the annotations do not exist in the
 * bridge).
 */
public class ProcessEngineExtension
        implements TestWatcher,
                TestInstancePostProcessor,
                BeforeTestExecutionCallback,
                AfterTestExecutionCallback,
                AfterAllCallback,
                ParameterResolver,
                ProcessEngineServices {

    protected ProcessEngine processEngine;
    protected ProcessEngineConfigurationImpl processEngineConfiguration;
    protected RepositoryService repositoryService;
    protected RuntimeService runtimeService;
    protected TaskService taskService;
    protected HistoryService historyService;
    protected IdentityService identityService;
    protected ManagementService managementService;
    protected FormService formService;
    protected FilterService filterService;
    protected AuthorizationService authorizationService;
    protected CaseService caseService;
    protected ExternalTaskService externalTaskService;
    protected DecisionService decisionService;
    protected String configurationResource = TestSupport.DEFAULT_CONFIGURATION_RESOURCE;
    protected String deploymentId;
    protected boolean ensureCleanAfterTest;
    protected List<String> additionalDeployments = new ArrayList<>();

    public ProcessEngineExtension() {
        super();
    }

    public static ProcessEngineExtension builder() {
        return new ProcessEngineExtension();
    }

    public ProcessEngineExtension configurationResource(String configurationResource) {
        this.configurationResource = configurationResource;
        return this;
    }

    public ProcessEngineExtension useProcessEngine(ProcessEngine processEngine) {
        setProcessEngine(processEngine);
        return this;
    }

    public ProcessEngineExtension ensureCleanAfterTest(boolean ensureCleanAfterTest) {
        this.ensureCleanAfterTest = ensureCleanAfterTest;
        return this;
    }

    public ProcessEngineExtension manageDeployment(Deployment deployment) {
        additionalDeployments.add(deployment.getId());
        return this;
    }

    /** Looks up or builds the engine now, when none was given. */
    public ProcessEngineExtension build() {
        if (processEngine == null) {
            initializeProcessEngine();
        }
        initializeServices();
        return this;
    }

    protected void initializeProcessEngine() {
        processEngine = Bridge.toForeign(TestSupport.engine(configurationResource), ProcessEngine.class);
    }

    protected void initializeServices() {
        TestSupport.Services services = TestSupport.services(processEngine);
        processEngineConfiguration = services.configuration();
        repositoryService = services.repository();
        runtimeService = services.runtime();
        taskService = services.task();
        historyService = services.history();
        identityService = services.identity();
        managementService = services.management();
        formService = services.form();
        authorizationService = services.authorization();
        caseService = services.caseService();
        filterService = services.filter();
        externalTaskService = services.externalTask();
        decisionService = services.decision();
    }

    protected void clearServiceReferences() {
        processEngineConfiguration = null;
        repositoryService = null;
        runtimeService = null;
        taskService = null;
        formService = null;
        historyService = null;
        identityService = null;
        managementService = null;
        authorizationService = null;
        caseService = null;
        filterService = null;
        externalTaskService = null;
        decisionService = null;
    }

    @Override
    public boolean supportsParameter(ParameterContext parameterContext, ExtensionContext extensionContext)
            throws ParameterResolutionException {
        return ProcessEngine.class.equals(parameterContext.getParameter().getType());
    }

    @Override
    public Object resolveParameter(ParameterContext parameterContext, ExtensionContext extensionContext)
            throws ParameterResolutionException {
        if (ProcessEngine.class.equals(parameterContext.getParameter().getType())) {
            return getProcessEngine();
        }
        throw new ParameterResolutionException(
                "the process engine extension resolves ProcessEngine parameters only, not "
                        + parameterContext.getParameter().getType().getName());
    }

    @Override
    public void postProcessTestInstance(Object testInstance, ExtensionContext context) {
        if (processEngine == null) {
            initializeProcessEngine();
        }
        Arrays.stream(testInstance.getClass().getDeclaredFields())
                .filter(field -> ProcessEngine.class.equals(field.getType()))
                .forEach(field -> inject(testInstance, field));
    }

    @Override
    public void beforeTestExecution(ExtensionContext context) {
        Method testMethod = context.getTestMethod().orElseThrow(illegalStateException("testMethod not set"));
        Class<?> testClass = context.getTestClass().orElseThrow(illegalStateException("testClass not set"));
        if (processEngine == null) {
            initializeProcessEngine();
        }
        initializeServices();
        deploymentId = TestSupport.deploy(
                operaton(),
                testClass,
                testMethod.getName(),
                testMethod.getAnnotation(org.finos.fluxnova.bpm.engine.test.Deployment.class));
    }

    @Override
    public void afterTestExecution(ExtensionContext context) {
        try {
            TestSupport.finish(operaton(), deploymentId, additionalDeployments, ensureCleanAfterTest);
        } finally {
            deploymentId = null;
            additionalDeployments.clear();
        }
    }

    @Override
    public void afterAll(ExtensionContext context) throws Exception {
        clearServiceReferences();
    }

    protected Supplier<IllegalStateException> illegalStateException(String message) {
        return () -> new IllegalStateException(message);
    }

    protected void inject(Object testInstance, Field field) {
        try {
            field.setAccessible(true);
            field.set(testInstance, processEngine);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("cannot inject the process engine into " + field, e);
        }
    }

    private org.operaton.bpm.engine.ProcessEngine operaton() {
        return Bridge.toOperaton(processEngine, org.operaton.bpm.engine.ProcessEngine.class);
    }

    public void setCurrentTime(Date currentTime) {
        ClockUtil.setCurrentTime(currentTime);
    }

    public ProcessEngine getProcessEngine() {
        return processEngine;
    }

    public void setProcessEngine(ProcessEngine processEngine) {
        this.processEngine = processEngine;
        initializeServices();
    }

    public String getConfigurationResource() {
        return configurationResource;
    }

    public void setConfigurationResource(String configurationResource) {
        this.configurationResource = configurationResource;
    }

    public ProcessEngineConfigurationImpl getProcessEngineConfiguration() {
        return processEngineConfiguration;
    }

    public void setProcessEngineConfiguration(ProcessEngineConfigurationImpl processEngineConfiguration) {
        this.processEngineConfiguration = processEngineConfiguration;
    }

    @Override
    public RepositoryService getRepositoryService() {
        return repositoryService;
    }

    public void setRepositoryService(RepositoryService repositoryService) {
        this.repositoryService = repositoryService;
    }

    @Override
    public RuntimeService getRuntimeService() {
        return runtimeService;
    }

    public void setRuntimeService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    @Override
    public TaskService getTaskService() {
        return taskService;
    }

    public void setTaskService(TaskService taskService) {
        this.taskService = taskService;
    }

    @Override
    public HistoryService getHistoryService() {
        return historyService;
    }

    public void setHistoryService(HistoryService historyService) {
        this.historyService = historyService;
    }

    @Override
    public IdentityService getIdentityService() {
        return identityService;
    }

    public void setIdentityService(IdentityService identityService) {
        this.identityService = identityService;
    }

    @Override
    public ManagementService getManagementService() {
        return managementService;
    }

    public void setManagementService(ManagementService managementService) {
        this.managementService = managementService;
    }

    @Override
    public FormService getFormService() {
        return formService;
    }

    public void setFormService(FormService formService) {
        this.formService = formService;
    }

    @Override
    public FilterService getFilterService() {
        return filterService;
    }

    public void setFilterService(FilterService filterService) {
        this.filterService = filterService;
    }

    @Override
    public AuthorizationService getAuthorizationService() {
        return authorizationService;
    }

    public void setAuthorizationService(AuthorizationService authorizationService) {
        this.authorizationService = authorizationService;
    }

    @Override
    public CaseService getCaseService() {
        return caseService;
    }

    public void setCaseService(CaseService caseService) {
        this.caseService = caseService;
    }

    @Override
    public ExternalTaskService getExternalTaskService() {
        return externalTaskService;
    }

    public void setExternalTaskService(ExternalTaskService externalTaskService) {
        this.externalTaskService = externalTaskService;
    }

    @Override
    public DecisionService getDecisionService() {
        return decisionService;
    }

    public void setDecisionService(DecisionService decisionService) {
        this.decisionService = decisionService;
    }

    public String getDeploymentId() {
        return deploymentId;
    }

    public boolean isEnsureCleanAfterTest() {
        return ensureCleanAfterTest;
    }

    public void setEnsureCleanAfterTest(boolean ensureCleanAfterTest) {
        this.ensureCleanAfterTest = ensureCleanAfterTest;
    }
}
