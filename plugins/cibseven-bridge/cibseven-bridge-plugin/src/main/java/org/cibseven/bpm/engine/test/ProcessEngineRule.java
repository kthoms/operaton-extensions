// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.test;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.NotImplemented;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.TestSupport;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import org.cibseven.bpm.engine.AuthorizationService;
import org.cibseven.bpm.engine.CaseService;
import org.cibseven.bpm.engine.DecisionService;
import org.cibseven.bpm.engine.ExternalTaskService;
import org.cibseven.bpm.engine.FilterService;
import org.cibseven.bpm.engine.FormService;
import org.cibseven.bpm.engine.HistoryService;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ManagementService;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.ProcessEngineServices;
import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.TaskService;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.impl.util.ClockUtil;
import org.cibseven.bpm.engine.repository.Deployment;
import org.junit.rules.TestWatcher;
import org.junit.runner.Description;
import org.junit.runners.model.Statement;

/**
 * CIB seven's JUnit 4 rule for process tests, over an Operaton engine: it looks up or builds the engine (an Operaton
 * engine configuration in {@code camunda.cfg.xml}, or the engine it is given, the bridge plugin added when missing),
 * deploys the {@link org.cibseven.bpm.engine.test.Deployment} of the test, and deletes it, resets the clock and the id
 * generator after it. JUnit 4 is an optional dependency of the bridge: this class is only loaded by tests that use it.
 *
 * <p>Not backed: {@code RequiredHistoryLevel} and {@code RequiredDatabase} (the annotations do not exist in the
 * bridge), {@code setHistoricDataService} and the {@code protected} extension points of the original.
 */
public class ProcessEngineRule extends TestWatcher implements ProcessEngineServices {

    protected String configurationResource;
    protected String deploymentId;
    protected List<String> additionalDeployments = new ArrayList<>();
    protected boolean ensureCleanAfterTest;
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

    public ProcessEngineRule() {
        this(TestSupport.DEFAULT_CONFIGURATION_RESOURCE);
    }

    public ProcessEngineRule(boolean ensureCleanAfterTest) {
        this();
        this.ensureCleanAfterTest = ensureCleanAfterTest;
    }

    public ProcessEngineRule(String configurationResource) {
        this.configurationResource = Objects.requireNonNull(configurationResource, "configurationResource");
    }

    public ProcessEngineRule(String configurationResource, boolean ensureCleanAfterTest) {
        this(configurationResource);
        this.ensureCleanAfterTest = ensureCleanAfterTest;
    }

    public ProcessEngineRule(ProcessEngine processEngine) {
        this.processEngine = Objects.requireNonNull(processEngine, "processEngine");
    }

    public ProcessEngineRule(ProcessEngine processEngine, boolean ensureCleanAfterTest) {
        this(processEngine);
        this.ensureCleanAfterTest = ensureCleanAfterTest;
    }

    @Override
    public Statement apply(Statement base, Description description) {
        if (processEngine == null) {
            initializeProcessEngine();
        }
        initializeServices();
        return super.apply(base, description);
    }

    @Override
    public void starting(Description description) {
        String methodName = description.getMethodName();
        if (methodName != null) {
            // cut off the variant suffix "[variant name]" of a parameterized test
            int variant = methodName.indexOf('[');
            methodName = variant < 0 ? methodName : methodName.substring(0, variant);
        }
        deploymentId = TestSupport.deploy(
                operaton(),
                description.getTestClass(),
                methodName,
                description.getAnnotation(org.cibseven.bpm.engine.test.Deployment.class));
    }

    @Override
    public void finished(Description description) {
        org.operaton.bpm.engine.ProcessEngine engine = operaton();
        engine.getIdentityService().clearAuthentication();
        engine.getProcessEngineConfiguration().setTenantCheckEnabled(true);
        TestSupport.finish(engine, deploymentId, additionalDeployments, ensureCleanAfterTest);
        clearServiceReferences();
    }

    protected void initializeProcessEngine() {
        processEngine = Bridge.toForeign(TestSupport.engine(configurationResource), ProcessEngine.class);
    }

    protected void initializeServices() {
        processEngineConfiguration =
                ProcessEngineConfigurationImpl.of((org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)
                        operaton().getProcessEngineConfiguration());
        repositoryService = processEngine.getRepositoryService();
        runtimeService = processEngine.getRuntimeService();
        taskService = processEngine.getTaskService();
        historyService = processEngine.getHistoryService();
        identityService = processEngine.getIdentityService();
        managementService = processEngine.getManagementService();
        formService = processEngine.getFormService();
        authorizationService = processEngine.getAuthorizationService();
        caseService = processEngine.getCaseService();
        filterService = processEngine.getFilterService();
        externalTaskService = processEngine.getExternalTaskService();
        decisionService = processEngine.getDecisionService();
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

    private org.operaton.bpm.engine.ProcessEngine operaton() {
        return Bridge.toOperaton(processEngine, org.operaton.bpm.engine.ProcessEngine.class);
    }

    public void setCurrentTime(Date currentTime) {
        ClockUtil.setCurrentTime(currentTime);
    }

    public String getConfigurationResource() {
        return configurationResource;
    }

    public void setConfigurationResource(String configurationResource) {
        this.configurationResource = configurationResource;
    }

    public ProcessEngine getProcessEngine() {
        return processEngine;
    }

    public void setProcessEngine(ProcessEngine processEngine) {
        this.processEngine = processEngine;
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

    public void setHistoricDataService(HistoryService historicDataService) {
        throw NotImplemented.of(ProcessEngineRule.class, "setHistoricDataService");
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

    /** Deletes the deployment after the test, as the rule does its own. */
    public void manageDeployment(Deployment deployment) {
        additionalDeployments.add(deployment.getId());
    }
}
